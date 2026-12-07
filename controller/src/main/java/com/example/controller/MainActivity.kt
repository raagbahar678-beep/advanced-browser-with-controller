package com.example.controller

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.util.Locale
import java.util.TreeMap

class MainActivity : Activity() {

    companion object {
        const val REQ_ASSIGN = 1
        const val REQ_FOLDER = 2
        const val REQ_TXT = 3
        const val REQ_EXPORT_IN = 4
        const val REQ_EXPORT_OUT = 5
        const val REQ_SAVE_TREE = 6
        const val MATCH = -1
        const val WRAP = -2
    }

    private lateinit var prefs: SharedPreferences
    private lateinit var info: TextView
    private lateinit var gapBox: EditText
    private lateinit var pasteBox: EditText
    private lateinit var onlyBox: EditText
    private lateinit var sendChk: CheckBox
    private lateinit var onlyReplyChk: CheckBox
    private lateinit var fileNameBox: EditText
    private lateinit var appendChk: CheckBox
    private lateinit var modeBtn: Button
    private lateinit var qBrowsersBox: EditText
    private lateinit var qGapBox: EditText
    private lateinit var qTextBox: EditText
    private lateinit var hostBox: EditText
    private lateinit var pinBox: EditText
    private lateinit var remoteChk: CheckBox
    @Volatile private var sendingRemote = false
    @Volatile private var saving = false
    @Volatile private var exporting = false
    private var pendingExportIn: Uri? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("controller", MODE_PRIVATE)
        buildUi()
        refresh()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onPause() {
        super.onPause()
        saveInputs()
    }

    private fun dp(v: Int): Int {
        return (v * resources.displayMetrics.density + 0.5f).toInt()
    }

    private fun toast(s: String) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    }

    private fun btn(label: String, onClick: () -> Unit): Button {
        val b = Button(this)
        b.text = label
        b.setAllCaps(false)
        b.minHeight = dp(48)
        b.setOnClickListener { onClick() }
        return b
    }

    private fun label(s: String): TextView {
        val t = TextView(this)
        t.text = s
        t.textSize = 12f
        t.setPadding(0, dp(10), 0, 0)
        return t
    }

    private fun buildUi() {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(16), dp(16), dp(16), dp(16))
        val sv = ScrollView(this)
        sv.addView(box)
        setContentView(sv)

        val title = TextView(this)
        title.text = "Browser Controller"
        title.textSize = 22f
        box.addView(title, LinearLayout.LayoutParams(MATCH, WRAP))

        info = TextView(this)
        info.textSize = 13f
        info.setPadding(0, dp(8), 0, dp(8))
        box.addView(info, LinearLayout.LayoutParams(MATCH, WRAP))

        box.addView(btn("1. Load assignments.txt") {
            saveInputs()
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
            i.addCategory(Intent.CATEGORY_OPENABLE)
            i.type = "*/*"
            startActivityForResult(i, REQ_ASSIGN)
        }, LinearLayout.LayoutParams(MATCH, WRAP))

        box.addView(btn("2. Choose image folder") {
            saveInputs()
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            startActivityForResult(i, REQ_FOLDER)
        }, LinearLayout.LayoutParams(MATCH, WRAP))

        box.addView(btn("3. Choose txt file (optional, any size)") {
            saveInputs()
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
            i.addCategory(Intent.CATEGORY_OPENABLE)
            i.type = "*/*"
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            startActivityForResult(i, REQ_TXT)
        }, LinearLayout.LayoutParams(MATCH, WRAP))

        box.addView(btn("3b. Paste text from clipboard") {
            pasteFromClipboard()
        }, LinearLayout.LayoutParams(MATCH, WRAP))

        box.addView(btn("Remove txt / pasted text") {
            prefs.edit().remove("txt").apply()
            try {
                TextProvider.file(this).delete()
            } catch (e: Exception) {
            }
            refresh()
        }, LinearLayout.LayoutParams(MATCH, WRAP))

        box.addView(label("Seconds between opening one browser and the next:"), LinearLayout.LayoutParams(MATCH, WRAP))
        gapBox = EditText(this)
        gapBox.setText(prefs.getInt("gap", 10).toString())
        gapBox.inputType = InputType.TYPE_CLASS_NUMBER
        box.addView(gapBox, LinearLayout.LayoutParams(MATCH, WRAP))

        box.addView(label("Seconds between each paste inside a browser:"), LinearLayout.LayoutParams(MATCH, WRAP))
        pasteBox = EditText(this)
        pasteBox.setText(prefs.getInt("pgap", 5).toString())
        pasteBox.inputType = InputType.TYPE_CLASS_NUMBER
        box.addView(pasteBox, LinearLayout.LayoutParams(MATCH, WRAP))

        box.addView(label("Only these browsers (e.g. 1-3 or 1 5 7). Empty = every browser in assignments.txt:"), LinearLayout.LayoutParams(MATCH, WRAP))
        onlyBox = EditText(this)
        onlyBox.setText(prefs.getString("only", "") ?: "")
        onlyBox.inputType = InputType.TYPE_CLASS_TEXT
        box.addView(onlyBox, LinearLayout.LayoutParams(MATCH, WRAP))

        sendChk = CheckBox(this)
        sendChk.text = "Press Send automatically after pasting"
        sendChk.isChecked = prefs.getBoolean("autosend", true)
        box.addView(sendChk, LinearLayout.LayoutParams(MATCH, WRAP))

        box.addView(label("OTHER PHONE (optional) - run the browsers on ANOTHER phone. On that phone open Controller and turn the RECEIVER on (button at the very bottom), then type the address and PIN it shows:"), LinearLayout.LayoutParams(MATCH, WRAP))
        hostBox = EditText(this)
        hostBox.hint = "Address of the other phone, e.g. 192.168.1.20"
        hostBox.setText(prefs.getString("rx_host", "") ?: "")
        hostBox.inputType = InputType.TYPE_CLASS_TEXT
        box.addView(hostBox, LinearLayout.LayoutParams(MATCH, WRAP))
        pinBox = EditText(this)
        pinBox.hint = "PIN shown on the other phone"
        pinBox.setText(prefs.getString("rx_pin_remote", "") ?: "")
        pinBox.inputType = InputType.TYPE_CLASS_NUMBER
        box.addView(pinBox, LinearLayout.LayoutParams(MATCH, WRAP))
        remoteChk = CheckBox(this)
        remoteChk.text = "Run on the OTHER phone (untick = run on this phone)"
        remoteChk.isChecked = prefs.getBoolean("remote_on", false)
        box.addView(remoteChk, LinearLayout.LayoutParams(MATCH, WRAP))
        box.addView(btn("Test connection to the other phone") { testRemote() }, LinearLayout.LayoutParams(MATCH, WRAP))

        box.addView(btn("START - open all browsers") { start() }, LinearLayout.LayoutParams(MATCH, WRAP))
        box.addView(btn("STOP") {
            stopService(Intent(this, RunService::class.java))
            if (remoteChk.isChecked) stopRemote()
            toast("Stopped")
        }, LinearLayout.LayoutParams(MATCH, WRAP))

        box.addView(label("QUICK ACTIONS - no images needed. Type the browser numbers, then just OPEN them, or WRITE a text in Claude and press Enter in each of them:"), LinearLayout.LayoutParams(MATCH, WRAP))
        qBrowsersBox = EditText(this)
        qBrowsersBox.hint = "Browsers, e.g. 1-5  or  1 3 7"
        qBrowsersBox.setText(prefs.getString("q_browsers", "") ?: "")
        qBrowsersBox.inputType = InputType.TYPE_CLASS_TEXT
        box.addView(qBrowsersBox, LinearLayout.LayoutParams(MATCH, WRAP))
        box.addView(label("Seconds between opening one browser and the next:"), LinearLayout.LayoutParams(MATCH, WRAP))
        qGapBox = EditText(this)
        qGapBox.setText(prefs.getInt("q_gap", 5).toString())
        qGapBox.inputType = InputType.TYPE_CLASS_NUMBER
        box.addView(qGapBox, LinearLayout.LayoutParams(MATCH, WRAP))
        box.addView(label("Text to write in Claude (up to 20,000 characters; for a bigger text use button 3b or 3):"), LinearLayout.LayoutParams(MATCH, WRAP))
        qTextBox = EditText(this)
        qTextBox.hint = "Type your text here"
        qTextBox.setText(prefs.getString("q_text", "") ?: "")
        qTextBox.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        qTextBox.minLines = 3
        qTextBox.maxLines = 8
        qTextBox.gravity = Gravity.TOP
        qTextBox.filters = arrayOf<InputFilter>(InputFilter.LengthFilter(20000))
        box.addView(qTextBox, LinearLayout.LayoutParams(MATCH, WRAP))
        box.addView(btn("OPEN these browsers only") { quickRun("open") }, LinearLayout.LayoutParams(MATCH, WRAP))
        box.addView(btn("WRITE the typed text + press Enter in these browsers") { quickRun("typed") }, LinearLayout.LayoutParams(MATCH, WRAP))
        box.addView(btn("WRITE the txt (from button 3 / 3b) + press Enter in these browsers") { quickRun("txt") }, LinearLayout.LayoutParams(MATCH, WRAP))

        box.addView(label("EXPORT CLAUDE CHATS TO A TXT FILE (uses the official claude.ai export file):"), LinearLayout.LayoutParams(MATCH, WRAP))
        onlyReplyChk = CheckBox(this)
        onlyReplyChk.text = "Save only Claude's replies (skip my messages)"
        onlyReplyChk.isChecked = prefs.getBoolean("onlyreply", false)
        box.addView(onlyReplyChk, LinearLayout.LayoutParams(MATCH, WRAP))
        box.addView(btn("4. Export Claude chats to txt") { startExport() }, LinearLayout.LayoutParams(MATCH, WRAP))

        box.addView(label("SAVE CLAUDE REPLIES FROM A BROWSER SCREEN (tap the floating SAVE button inside the browser):"), LinearLayout.LayoutParams(MATCH, WRAP))
        box.addView(btn("5. Turn on 'Controller screen reader' (Accessibility)") {
            toast("Find 'Controller screen reader' in the list and switch it ON")
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        box.addView(btn("6. Choose folder to save replies in") {
            saveInputs()
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            i.addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
            startActivityForResult(i, REQ_SAVE_TREE)
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        box.addView(label("Default txt file name (you can also type the name each time on the SAVE button):"), LinearLayout.LayoutParams(MATCH, WRAP))
        fileNameBox = EditText(this)
        fileNameBox.setText(prefs.getString("exp_name", "claude_replies.txt") ?: "claude_replies.txt")
        fileNameBox.inputType = InputType.TYPE_CLASS_TEXT
        box.addView(fileNameBox, LinearLayout.LayoutParams(MATCH, WRAP))
        appendChk = CheckBox(this)
        appendChk.text = "Add every reply to this same file (untick = new numbered file each time)"
        appendChk.isChecked = prefs.getBoolean("exp_append", true)
        box.addView(appendChk, LinearLayout.LayoutParams(MATCH, WRAP))
        modeBtn = btn("") {
            val nm = (prefs.getInt("exp_mode2", 0) + 1) % 4
            prefs.edit().putInt("exp_mode2", nm).apply()
            modeBtn.text = modeText()
        }
        modeBtn.text = modeText()
        box.addView(modeBtn, LinearLayout.LayoutParams(MATCH, WRAP))

        box.addView(label("RECEIVER - use this on the phone that HAS the browsers (the one the other phone controls). Both phones must be on the same Wi-Fi, or one on the other's hotspot:"), LinearLayout.LayoutParams(MATCH, WRAP))
        box.addView(btn("Turn RECEIVER on / off") { toggleReceiver() }, LinearLayout.LayoutParams(MATCH, WRAP))
        box.addView(btn("New PIN") {
            prefs.edit().putString("rx_pin", ReceiverService.newPin()).apply()
            toast("New PIN made. Turn the receiver off and on to show it in the notification.")
            refresh()
        }, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    private fun friendlyAddr(): String {
        return hostBox.text.toString().trim()
    }

    private fun testRemote() {
        saveInputs()
        val addr = friendlyAddr()
        val pin = pinBox.text.toString().trim()
        if (addr.isEmpty() || pin.isEmpty()) {
            toast("Type the other phone's address and PIN first")
            return
        }
        toast("Connecting...")
        Thread {
            val msg = try {
                "Connected - " + RemoteSender.test(addr, pin)
            } catch (e: Throwable) {
                "Cannot connect: " + (e.message ?: e.toString())
            }
            runOnUiThread { toast(msg) }
        }.start()
    }

    private fun stopRemote() {
        val addr = friendlyAddr()
        val pin = pinBox.text.toString().trim()
        if (addr.isEmpty() || pin.isEmpty()) return
        Thread {
            val msg = try {
                "Other phone: " + RemoteSender.stop(addr, pin)
            } catch (e: Throwable) {
                "Cannot reach the other phone: " + (e.message ?: e.toString())
            }
            runOnUiThread { toast(msg) }
        }.start()
    }

    // Sends the images + txt + settings to the other phone, which then opens its browsers.
    private fun startRemote(map: TreeMap<Int, String>, folder: String) {
        if (sendingRemote) {
            toast("Already sending, wait a moment")
            return
        }
        val addr = friendlyAddr()
        val pin = pinBox.text.toString().trim()
        if (addr.isEmpty() || pin.isEmpty()) {
            toast("Type the other phone's address and PIN first")
            return
        }
        val only = parseNums(onlyBox.text.toString())
        val ids = ArrayList<Int>()
        val nums = ArrayList<String>()
        for ((id, n) in map) {
            if (only.isEmpty() || only.contains(id)) {
                ids.add(id)
                nums.add(n)
            }
        }
        if (ids.isEmpty()) {
            toast("None of those browsers are in assignments.txt")
            return
        }
        sendingRemote = true
        info.text = "Connecting to the other phone..."
        val appCtx = applicationContext
        val gap = prefs.getInt("gap", 10)
        val pgap = prefs.getInt("pgap", 5)
        val send = prefs.getBoolean("autosend", true)
        val txtStr = prefs.getString("txt", null)
        val txtUri = if (txtStr != null) Uri.parse(txtStr) else null
        Thread {
            val msg: String = try {
                RemoteSender.run(appCtx, addr, pin, "run", ids, nums, gap, pgap, send, Uri.parse(folder), txtUri) { m ->
                    runOnUiThread { if (sendingRemote) info.text = m }
                }
            } catch (e: Throwable) {
                "Could not send to the other phone: " + (e.message ?: e.toString())
            }
            runOnUiThread {
                sendingRemote = false
                prefs.edit().putString("last_remote", msg).apply()
                toast(msg)
                refresh()
            }
        }.start()
    }

    // mode: "open" = only open the browsers, "typed" = write the typed text + Enter, "txt" = write the txt (3 / 3b) + Enter
    private fun quickRun(mode: String) {
        saveInputs()
        if (sendingRemote) {
            toast("Still sending to the other phone, wait a moment")
            return
        }
        val ids = parseNums(qBrowsersBox.text.toString())
        if (ids.isEmpty()) {
            toast("Type the browser numbers first, for example 1-5")
            return
        }
        val qgap = prefs.getInt("q_gap", 5)
        var txtUri: String? = null
        if (mode == "typed") {
            val s = qTextBox.text.toString()
            if (s.isBlank()) {
                toast("Type the text first")
                return
            }
            try {
                FileOutputStream(TextProvider.typedFile(this)).use { it.write(s.toByteArray(Charsets.UTF_8)) }
            } catch (e: Exception) {
                toast("Cannot save the text: " + (e.message ?: ""))
                return
            }
            txtUri = TextProvider.TYPED_URI
        } else if (mode == "txt") {
            if (saving) {
                toast("Still saving the pasted text, wait a moment")
                return
            }
            txtUri = prefs.getString("txt", null)
            if (txtUri == null) {
                toast("Choose a txt with button 3 or 3b first")
                return
            }
        }
        val rmode = if (mode == "open") "open" else "text"
        val nums = ArrayList<String>()
        for (k in ids.indices) nums.add("")
        if (remoteChk.isChecked) {
            quickRemote(rmode, ids, nums, qgap, txtUri)
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            toast("Turn on 'Display over other apps' for Controller, then tap again")
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + packageName)))
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 10)
        }
        val i = Intent(this, RunService::class.java)
        i.putExtra("ids", ids.toIntArray())
        i.putStringArrayListExtra("nums", nums)
        i.putExtra("gap", qgap)
        i.putExtra("pgap", prefs.getInt("pgap", 5))
        i.putExtra("autosend", true)
        i.putExtra("mode", rmode)
        i.putExtra("txt", txtUri)
        startForegroundService(i)
        toast((if (mode == "open") "Opening " else "Writing the text in ") + ids.size + " browsers, starting with browser " + ids[0])
    }

    private fun quickRemote(rmode: String, ids: List<Int>, nums: List<String>, qgap: Int, txtStr: String?) {
        val addr = friendlyAddr()
        val pin = pinBox.text.toString().trim()
        if (addr.isEmpty() || pin.isEmpty()) {
            toast("Type the other phone's address and PIN first")
            return
        }
        sendingRemote = true
        info.text = "Connecting to the other phone..."
        val appCtx = applicationContext
        val pgap = prefs.getInt("pgap", 5)
        val txtUri = if (txtStr != null) Uri.parse(txtStr) else null
        Thread {
            val msg: String = try {
                RemoteSender.run(appCtx, addr, pin, rmode, ids, nums, qgap, pgap, true, null, txtUri) { m ->
                    runOnUiThread { if (sendingRemote) info.text = m }
                }
            } catch (e: Throwable) {
                "Could not send to the other phone: " + (e.message ?: e.toString())
            }
            runOnUiThread {
                sendingRemote = false
                prefs.edit().putString("last_remote", msg).apply()
                toast(msg)
                refresh()
            }
        }.start()
    }

    private fun toggleReceiver() {
        if (ReceiverService.running) {
            stopService(Intent(this, ReceiverService::class.java))
            toast("Receiver turned off")
            window.decorView.postDelayed({ refresh() }, 600)
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            toast("Turn on 'Display over other apps' for Controller, then tap again")
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + packageName)))
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 11)
        }
        startForegroundService(Intent(this, ReceiverService::class.java))
        toast("Receiver turned on")
        window.decorView.postDelayed({ refresh() }, 800)
    }

    private fun modeText(): String {
        val m = prefs.getInt("exp_mode2", 0)
        val t = if (m == 0) "ALL replies, top to bottom (best guess)" else if (m == 1) "last reply only" else if (m == 2) "whole page text" else "debug dump (for fixing)"
        return "Capture mode (tap to change): " + t
    }

    private fun readerOn(): Boolean {
        val s = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return s.contains("ScreenReaderService")
    }

    private fun saveInputs() {
        val g = gapBox.text.toString().trim().toIntOrNull() ?: 10
        val p = pasteBox.text.toString().trim().toIntOrNull() ?: 5
        prefs.edit()
            .putInt("gap", if (g < 0) 0 else g)
            .putInt("pgap", if (p < 1) 1 else p)
            .putString("only", onlyBox.text.toString().trim())
            .putBoolean("autosend", sendChk.isChecked)
            .putBoolean("onlyreply", onlyReplyChk.isChecked)
            .putString("exp_name", fileNameBox.text.toString().trim())
            .putBoolean("exp_append", appendChk.isChecked)
            .putString("rx_host", hostBox.text.toString().trim())
            .putString("q_browsers", qBrowsersBox.text.toString().trim())
            .putInt("q_gap", maxOf(0, qGapBox.text.toString().trim().toIntOrNull() ?: 5))
            .putString("q_text", qTextBox.text.toString())
            .putString("rx_pin_remote", pinBox.text.toString().trim())
            .putBoolean("remote_on", remoteChk.isChecked)
            .apply()
    }

    // Takes the text from the clipboard and writes it to a file on a background thread.
    // The text is never put into an on-screen text box, so even a huge text cannot freeze the app.
    private fun pasteFromClipboard() {
        if (saving) {
            toast("Still saving, wait a moment")
            return
        }
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = try {
            cm.primaryClip
        } catch (e: Exception) {
            null
        }
        if (clip == null || clip.itemCount == 0) {
            toast("Clipboard is empty. Copy your text first, then tap this button.")
            return
        }
        saving = true
        info.text = "Saving pasted text, please wait..."
        val appCtx = applicationContext
        Thread {
            var chars = 0L
            var err: String? = null
            try {
                val text = clip.getItemAt(0).coerceToText(appCtx)
                if (text == null || text.isEmpty()) {
                    err = "the clipboard has no text"
                } else {
                    val s = text.toString()
                    val dest = TextProvider.file(appCtx)
                    val tmp = File(dest.parentFile, "pasted.tmp")
                    OutputStreamWriter(FileOutputStream(tmp), Charsets.UTF_8).use { w ->
                        var i = 0
                        while (i < s.length) {
                            val e = minOf(i + 65536, s.length)
                            w.write(s, i, e - i)
                            i = e
                        }
                    }
                    if (!tmp.renameTo(dest)) {
                        throw Exception("could not replace the old pasted file")
                    }
                    chars = s.length.toLong()
                }
            } catch (e: Throwable) {
                err = e.message ?: "unknown error"
            }
            runOnUiThread {
                saving = false
                if (err != null) {
                    toast("Could not save pasted text: " + err)
                } else {
                    prefs.edit().putString("txt", TextProvider.URI).apply()
                    toast("Saved " + chars + " characters")
                }
                refresh()
            }
        }.start()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val u = data?.data ?: return
        if (requestCode == REQ_ASSIGN) {
            try {
                val bytes = contentResolver.openInputStream(u)?.use { it.readBytes() }
                val text = if (bytes == null) "" else String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
                prefs.edit()
                    .putString("assign_text", text)
                    .putString("assign_name", queryName(u) ?: "file")
                    .apply()
            } catch (e: Exception) {
                toast("Cannot read that file")
            }
        } else if (requestCode == REQ_FOLDER) {
            try {
                contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: Exception) {
            }
            prefs.edit().putString("folder", u.toString()).apply()
        } else if (requestCode == REQ_TXT) {
            try {
                contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: Exception) {
            }
            prefs.edit().putString("txt", u.toString()).apply()
        } else if (requestCode == REQ_SAVE_TREE) {
            try {
                contentResolver.takePersistableUriPermission(
                    u, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (e: Exception) {
            }
            prefs.edit().putString("exp_tree", u.toString()).apply()
        } else if (requestCode == REQ_EXPORT_IN) {
            pendingExportIn = u
            prefs.edit().putString("export_in", u.toString()).apply()
            // Now ask where to save the txt and what to call it.
            val i = Intent(Intent.ACTION_CREATE_DOCUMENT)
            i.addCategory(Intent.CATEGORY_OPENABLE)
            i.type = "text/plain"
            i.putExtra(Intent.EXTRA_TITLE, "claude_chats.txt")
            startActivityForResult(i, REQ_EXPORT_OUT)
            return
        } else if (requestCode == REQ_EXPORT_OUT) {
            runExport(u)
            return
        }
        refresh()
    }

    private fun startExport() {
        if (exporting || saving) {
            toast("Busy, wait a moment")
            return
        }
        saveInputs()
        toast("Choose the claude.ai export file (the .zip or conversations.json)")
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
        i.addCategory(Intent.CATEGORY_OPENABLE)
        i.type = "*/*"
        startActivityForResult(i, REQ_EXPORT_IN)
    }

    // Runs on a background thread and streams the file, so a huge export cannot freeze the app.
    private fun runExport(out: Uri) {
        val saved = prefs.getString("export_in", null)
        val inUri = pendingExportIn ?: (if (saved != null) Uri.parse(saved) else null)
        if (inUri == null) {
            toast("Choose the export file first")
            return
        }
        if (exporting) return
        exporting = true
        val onlyReplies = onlyReplyChk.isChecked
        info.text = "Exporting... starting"
        val appCtx = applicationContext
        Thread {
            var result: ChatExporter.Result? = null
            var err: String? = null
            try {
                result = ChatExporter.export(appCtx, inUri, out, onlyReplies) { msg ->
                    runOnUiThread { if (exporting) info.text = msg }
                }
            } catch (e: Throwable) {
                err = e.message ?: e.toString()
            }
            val res = result
            val msgErr = err
            runOnUiThread {
                exporting = false
                if (msgErr != null) {
                    prefs.edit().putString("last_export", "FAILED - " + msgErr).apply()
                    toast("Export failed: " + msgErr)
                } else if (res != null) {
                    val s = "" + res.chats + " chats, " + res.messages + " messages saved"
                    prefs.edit().putString("last_export", s).apply()
                    toast("Done: " + s)
                }
                refresh()
            }
        }.start()
    }

    private fun queryName(u: Uri): String? {
        return try {
            contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun folderLabel(s: String): String {
        return try {
            Uri.decode(DocumentsContract.getTreeDocumentId(Uri.parse(s)))
        } catch (e: Exception) {
            "chosen"
        }
    }

    private fun niceSize(b: Long): String {
        return if (b < 1024L) {
            b.toString() + " bytes"
        } else if (b < 1048576L) {
            String.format(Locale.US, "%.1f KB", b / 1024.0)
        } else {
            String.format(Locale.US, "%.1f MB", b / 1048576.0)
        }
    }

    private fun preview(f: File): String {
        return try {
            f.reader(Charsets.UTF_8).use { r ->
                val b = CharArray(60)
                val n = r.read(b)
                if (n <= 0) "" else String(b, 0, n).replace('\n', ' ').replace('\r', ' ')
            }
        } catch (e: Exception) {
            ""
        }
    }

    // Lines look like:  1,1 2 3 4     (browser, image numbers)
    private fun parseAssign(text: String): TreeMap<Int, String> {
        val out = TreeMap<Int, String>()
        val re = Regex("^\\s*(\\d+)\\s*[,:=\\t]\\s*(.*)$")
        for (line in text.lines()) {
            val m = re.find(line) ?: continue
            val id = m.groupValues[1].toIntOrNull() ?: continue
            val nums = m.groupValues[2].trim()
            if (nums.isNotEmpty()) out[id] = nums
        }
        return out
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

    private fun refresh() {
        if (saving || exporting || sendingRemote) return
        val map = parseAssign(prefs.getString("assign_text", "") ?: "")
        val f = prefs.getString("folder", null)
        val t = prefs.getString("txt", null)
        val sb = StringBuilder()
        if (map.isEmpty()) {
            sb.append("Assignments: not loaded\n")
        } else {
            sb.append("Assignments: ").append(prefs.getString("assign_name", "file")).append(" - ")
                .append(map.size).append(" browsers (")
            var n = 0
            for (id in map.keys) {
                if (n >= 8) {
                    sb.append(" ...")
                    break
                }
                if (n > 0) sb.append(", ")
                sb.append(id)
                n++
            }
            sb.append(")\n")
        }
        sb.append("Image folder: ").append(if (f == null) "NOT CHOSEN" else folderLabel(f)).append("\n")
        var txtLine = "none"
        if (t != null) {
            if (t == TextProvider.URI) {
                val pf = TextProvider.file(this)
                if (pf.exists()) {
                    txtLine = "pasted text, " + niceSize(pf.length()) + "\n   starts: " + preview(pf)
                } else {
                    prefs.edit().remove("txt").apply()
                }
            } else {
                txtLine = queryName(Uri.parse(t)) ?: "chosen"
            }
        }
        sb.append("Txt: ").append(txtLine)
        sb.append("\nScreen reader: ").append(if (readerOn()) "ON" else "OFF (tap button 5)")
        val tr = prefs.getString("exp_tree", null)
        sb.append("\nReply save folder: ").append(if (tr == null) "NOT CHOSEN (tap button 6)" else folderLabel(tr))
        if (ReceiverService.running) {
            val ips = ReceiverService.ips()
            sb.append("\nRECEIVER ON - address ").append(if (ips.isEmpty()) "(no Wi-Fi yet)" else ips.joinToString(" / ")).append(":").append(ReceiverService.PORT)
            sb.append("  PIN ").append(ReceiverService.pin(this))
            val re = ReceiverService.error
            if (re != null) sb.append("\n   problem: ").append(re)
        } else {
            sb.append("\nReceiver: off (only needed on the phone that is controlled)")
        }
        val lr = prefs.getString("last_remote", null)
        if (lr != null) sb.append("\nLast send to the other phone: ").append(lr)
        val le = prefs.getString("last_export", null)
        if (le != null) sb.append("\nLast chat export: ").append(le)
        info.text = sb.toString()
    }

    private fun start() {
        saveInputs()
        if (saving) {
            toast("Still saving the pasted text, wait a moment")
            return
        }
        val map = parseAssign(prefs.getString("assign_text", "") ?: "")
        if (map.isEmpty()) {
            toast("Load assignments.txt first")
            return
        }
        val folder = prefs.getString("folder", null)
        if (folder == null) {
            toast("Choose the image folder first")
            return
        }
        if (remoteChk.isChecked) {
            startRemote(map, folder)
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            toast("Turn on 'Display over other apps' for Controller, then tap START again")
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + packageName)))
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 10)
        }
        val only = parseNums(onlyBox.text.toString())
        val ids = ArrayList<Int>()
        val nums = ArrayList<String>()
        for ((id, n) in map) {
            if (only.isEmpty() || only.contains(id)) {
                ids.add(id)
                nums.add(n)
            }
        }
        if (ids.isEmpty()) {
            toast("None of those browsers are in assignments.txt")
            return
        }
        val i = Intent(this, RunService::class.java)
        i.putExtra("ids", ids.toIntArray())
        i.putStringArrayListExtra("nums", nums)
        i.putExtra("gap", prefs.getInt("gap", 10))
        i.putExtra("pgap", prefs.getInt("pgap", 5))
        i.putExtra("autosend", prefs.getBoolean("autosend", true))
        i.putExtra("folder", folder)
        i.putExtra("txt", prefs.getString("txt", null))
        startForegroundService(i)
        toast("Opening " + ids.size + " browsers, starting with browser " + ids[0])
    }
}
