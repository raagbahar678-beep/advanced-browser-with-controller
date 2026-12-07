package com.example.controller

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale

// Runs on the phone that controls. Sends the images + txt + settings to the other phone's
// receiver, which then opens its own browsers.
object RemoteSender {

    private class Item(val name: String, val uri: Uri, var size: Long)

    private class Prog(val total: Long, val totalFiles: Int) {
        var sent = 0L
        var files = 0
        var last = 0L
    }

    class Conn(val s: Socket, val i: DataInputStream, val o: DataOutputStream) {
        fun close() {
            try {
                s.close()
            } catch (e: Exception) {
            }
        }
    }

    private fun fmt(b: Long): String {
        return if (b < 1024L) {
            "" + b + " B"
        } else if (b < 1048576L) {
            String.format(Locale.US, "%.1f KB", b / 1024.0)
        } else {
            String.format(Locale.US, "%.1f MB", b / 1048576.0)
        }
    }

    private fun parseNums(s: String): List<Int> {
        val out = ArrayList<Int>()
        for (tok in s.split(Regex("[\\s,;]+"))) {
            if (tok.isEmpty()) continue
            val d = tok.indexOf('-')
            if (d > 0) {
                val a = tok.substring(0, d).toIntOrNull()
                val b = tok.substring(d + 1).toIntOrNull()
                if (a != null && b != null && a <= b && b - a < 1000) {
                    for (k in a..b) {
                        if (!out.contains(k)) out.add(k)
                    }
                }
            } else {
                val k = tok.toIntOrNull()
                if (k != null && !out.contains(k)) out.add(k)
            }
        }
        return out
    }

    private fun connect(addr: String, pin: String, cmd: String): Conn {
        var host = addr.trim()
        var port = ReceiverService.PORT
        val c = host.lastIndexOf(':')
        if (c > 0) {
            port = host.substring(c + 1).toIntOrNull() ?: ReceiverService.PORT
            host = host.substring(0, c)
        }
        val s = Socket()
        s.connect(InetSocketAddress(host, port), 8000)
        s.soTimeout = 120000
        s.tcpNoDelay = true
        val o = DataOutputStream(BufferedOutputStream(s.getOutputStream(), 65536))
        val i = DataInputStream(BufferedInputStream(s.getInputStream(), 8192))
        o.writeUTF("BCR1")
        o.writeUTF(pin)
        o.writeUTF(cmd)
        o.flush()
        return Conn(s, i, o)
    }

    private fun simple(addr: String, pin: String, cmd: String): String {
        val c = connect(addr, pin, cmd)
        try {
            return c.i.readUTF()
        } finally {
            c.close()
        }
    }

    // Answers like "OK Pixel is ready" or "ERR wrong PIN" -> text for the screen
    fun friendly(m: String): String {
        if (m.startsWith("OK ")) return m.substring(3)
        if (m.startsWith("ERR ")) return "The other phone says: " + m.substring(4)
        return m
    }

    fun test(addr: String, pin: String): String {
        return friendly(simple(addr, pin, "PING"))
    }

    fun stop(addr: String, pin: String): String {
        return friendly(simple(addr, pin, "STOP"))
    }

    private fun sizeOf(ctx: Context, uri: Uri): Long {
        try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) {
                    val v = c.getLong(0)
                    if (v >= 0L) return v
                }
            }
        } catch (e: Exception) {
        }
        try {
            ctx.contentResolver.openAssetFileDescriptor(uri, "r")?.use { a ->
                val l = a.length
                if (l >= 0L) return l
            }
        } catch (e: Exception) {
        }
        return -1L
    }

    // Finds files named 1.png / 2.jpg ... in the chosen folder: number -> file
    private fun scan(ctx: Context, tree: Uri): HashMap<Int, Item> {
        val out = HashMap<Int, Item>()
        val docId = DocumentsContract.getTreeDocumentId(tree)
        val kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_SIZE
        )
        ctx.contentResolver.query(kids, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0)
                val name = c.getString(1) ?: continue
                val size = if (c.isNull(2)) -1L else c.getLong(2)
                val dot = name.lastIndexOf('.')
                if (dot <= 0) continue
                val base = name.substring(0, dot).trim()
                val ext = name.substring(dot + 1).trim().lowercase()
                if (ext != "png" && ext != "jpg" && ext != "jpeg" && ext != "webp" && ext != "gif") continue
                val num = base.toIntOrNull() ?: continue
                if (out.containsKey(num)) continue
                out[num] = Item(num.toString() + "." + ext, DocumentsContract.buildDocumentUriUsingTree(tree, id), size)
            }
        }
        return out
    }

    private fun sendStream(ins: InputStream, size: Long, o: DataOutputStream, p: Prog, progress: (String) -> Unit) {
        val buf = ByteArray(65536)
        var left = size
        while (left > 0L) {
            val want = if (left < buf.size.toLong()) left.toInt() else buf.size
            val r = ins.read(buf, 0, want)
            if (r < 0) throw Exception("a file is shorter than announced")
            o.write(buf, 0, r)
            left -= r.toLong()
            p.sent += r.toLong()
            val now = System.currentTimeMillis()
            if (now - p.last > 400L) {
                p.last = now
                progress("Sending to the other phone: " + fmt(p.sent) + " of " + fmt(p.total) + "  (" + p.files + "/" + p.totalFiles + " files)")
            }
        }
    }

    fun run(
        ctx: Context, addr: String, pin: String, mode: String,
        ids: List<Int>, nums: List<String>,
        gap: Int, pgap: Int, autosend: Boolean,
        tree: Uri?, txt: Uri?, progress: (String) -> Unit
    ): String {
        val found: HashMap<Int, Item>
        if (mode == "run" && tree != null) {
            progress("Reading the image folder...")
            found = scan(ctx, tree)
        } else {
            found = HashMap()
        }
        val need = LinkedHashSet<Int>()
        if (mode == "run") {
            for (n in nums) need.addAll(parseNums(n))
        }
        val items = ArrayList<Item>()
        val missing = ArrayList<Int>()
        for (n in need) {
            val im = found[n]
            if (im != null) items.add(im) else missing.add(n)
        }
        for (im in items) {
            if (im.size < 0L) {
                im.size = sizeOf(ctx, im.uri)
                if (im.size < 0L) throw Exception("cannot get the size of " + im.name)
            }
        }
        var txtSize = 0L
        var stage: File? = null
        if (txt != null) {
            txtSize = sizeOf(ctx, txt)
            if (txtSize < 0L) {
                val st = File(ctx.cacheDir, "txt_stage.tmp")
                progress("Preparing the txt...")
                ctx.contentResolver.openInputStream(txt)?.use { ins ->
                    FileOutputStream(st).use { fo -> ins.copyTo(fo, 65536) }
                }
                stage = st
                txtSize = st.length()
            }
        }
        var total = txtSize
        for (im in items) total += im.size
        val prog = Prog(total, items.size)

        val h = JSONObject()
        h.put("ids", JSONArray(ids))
        h.put("nums", JSONArray(nums))
        h.put("mode", mode)
        h.put("gap", gap)
        h.put("pgap", pgap)
        h.put("autosend", autosend)
        h.put("txtSize", txtSize)
        val fa = JSONArray()
        for (im in items) {
            val o = JSONObject()
            o.put("name", im.name)
            o.put("size", im.size)
            fa.put(o)
        }
        h.put("files", fa)

        progress("Connecting to the other phone...")
        val c = connect(addr, pin, "RUN")
        try {
            val hb = h.toString().toByteArray(Charsets.UTF_8)
            c.o.writeInt(hb.size)
            c.o.write(hb)
            c.o.flush()
            val ack = c.i.readUTF()
            if (ack != "GO") return friendly(ack)

            if (txtSize > 0L && txt != null) {
                val st = stage
                val ins: InputStream = if (st != null) FileInputStream(st) else (ctx.contentResolver.openInputStream(txt) ?: throw Exception("cannot read the txt"))
                ins.use { sendStream(it, txtSize, c.o, prog, progress) }
            }
            for (im in items) {
                val ins = ctx.contentResolver.openInputStream(im.uri) ?: throw Exception("cannot read " + im.name)
                ins.use { sendStream(it, im.size, c.o, prog, progress) }
                prog.files++
            }
            c.o.flush()
            progress("Sent. Waiting for the other phone...")
            val reply = c.i.readUTF()
            val msg = friendly(reply)
            return if (reply.startsWith("OK ")) {
                "Other phone: " + msg +
                    (if (mode == "open") "" else " (" + (if (items.isEmpty()) "" else items.size.toString() + " images, ") + fmt(total) + " sent)") +
                    (if (missing.isNotEmpty()) " - images not found here: " + missing.joinToString(" ") else "")
            } else {
                msg
            }
        } finally {
            c.close()
            try {
                stage?.delete()
            } catch (e: Exception) {
            }
        }
    }
}
