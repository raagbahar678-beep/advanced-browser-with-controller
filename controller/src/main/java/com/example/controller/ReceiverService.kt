package com.example.controller

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.Locale

// Runs on the phone that HAS the browsers. Waits for the other phone's Controller, receives the
// images and the txt, and then opens the browsers on this phone exactly like START does.
class ReceiverService : Service() {

    companion object {
        const val PORT = 8765
        @Volatile var running = false
        @Volatile var error: String? = null

        fun newPin(): String {
            return String.format(Locale.US, "%06d", SecureRandom().nextInt(1000000))
        }

        fun pin(ctx: Context): String {
            val p = ctx.getSharedPreferences("controller", Context.MODE_PRIVATE)
            var s = p.getString("rx_pin", null)
            if (s == null) {
                s = newPin()
                p.edit().putString("rx_pin", s).apply()
            }
            return s
        }

        // The Wi-Fi / hotspot addresses of this phone, for example 192.168.1.20
        fun ips(): List<String> {
            val out = ArrayList<String>()
            try {
                val en = NetworkInterface.getNetworkInterfaces()
                while (en != null && en.hasMoreElements()) {
                    val ni = en.nextElement()
                    if (!ni.isUp || ni.isLoopback) continue
                    val addrs = ni.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val a = addrs.nextElement()
                        if (a is Inet4Address && !a.isLoopbackAddress && !a.isLinkLocalAddress) {
                            val h = a.hostAddress
                            if (h != null) out.add(h)
                        }
                    }
                }
            } catch (e: Exception) {
            }
            return out
        }
    }

    private var server: ServerSocket? = null
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    private val lock = Any()

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent != null && intent.action == "STOP") {
            stopSelf()
            return START_NOT_STICKY
        }
        startFg()
        running = true
        acquireLocks()
        if (server == null) startServer()
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        try {
            server?.close()
        } catch (e: Exception) {
        }
        server = null
        releaseLocks()
        stopForeground(Service.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun startFg() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("ctl_rx", "Receiver", NotificationManager.IMPORTANCE_LOW))
        val stopIntent = Intent(this, ReceiverService::class.java)
        stopIntent.action = "STOP"
        val sp = PendingIntent.getService(this, 1, stopIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val open = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val list = ips()
        val where = if (list.isEmpty()) "no Wi-Fi address yet" else list.joinToString(" / ") + ":" + PORT
        val n = Notification.Builder(this, "ctl_rx")
            .setContentTitle("Receiver is ON")
            .setContentText(where + "   PIN " + pin(this))
            .setSmallIcon(android.R.drawable.ic_menu_share)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel), "Turn off", sp
                ).build()
            )
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(2, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(2, n)
            }
        } catch (e: Exception) {
        }
    }

    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        try {
            if (wake == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                val w = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "controller:receiver")
                w.setReferenceCounted(false)
                w.acquire()
                wake = w
            }
        } catch (e: Exception) {
        }
        try {
            if (wifi == null) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                val l = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "controller:receiver")
                l.setReferenceCounted(false)
                l.acquire()
                wifi = l
            }
        } catch (e: Exception) {
        }
    }

    private fun releaseLocks() {
        try {
            wake?.let { if (it.isHeld) it.release() }
        } catch (e: Exception) {
        }
        wake = null
        try {
            wifi?.let { if (it.isHeld) it.release() }
        } catch (e: Exception) {
        }
        wifi = null
    }

    private fun startServer() {
        error = null
        Thread {
            try {
                val ss = ServerSocket()
                ss.reuseAddress = true
                ss.bind(InetSocketAddress(PORT))
                server = ss
                while (!ss.isClosed) {
                    val s = ss.accept()
                    Thread { handle(s) }.start()
                }
            } catch (e: Exception) {
                if (running) error = "cannot listen on port " + PORT + ": " + (e.message ?: "")
            }
        }.start()
    }

    private fun reply(out: DataOutputStream, m: String) {
        out.writeUTF(m)
        out.flush()
    }

    private fun handle(s: Socket) {
        try {
            s.soTimeout = 60000
            val inp = DataInputStream(BufferedInputStream(s.getInputStream(), 65536))
            val out = DataOutputStream(BufferedOutputStream(s.getOutputStream(), 8192))
            if (inp.readUTF() != "BCR1") {
                reply(out, "ERR this is not a Controller")
                return
            }
            if (inp.readUTF() != pin(this)) {
                reply(out, "ERR wrong PIN")
                return
            }
            val cmd = inp.readUTF()
            if (cmd == "PING") {
                reply(out, "OK " + Build.MODEL + " is ready")
            } else if (cmd == "STOP") {
                stopService(Intent(this, RunService::class.java))
                reply(out, "OK stopped")
            } else if (cmd == "RUN") {
                handleRun(inp, out)
            } else {
                reply(out, "ERR unknown command")
            }
        } catch (e: Exception) {
        } finally {
            try {
                s.close()
            } catch (e: Exception) {
            }
        }
    }

    private fun copyN(inp: DataInputStream, f: File, n: Long) {
        FileOutputStream(f).use { o ->
            val buf = ByteArray(65536)
            var left = n
            while (left > 0L) {
                val want = if (left < buf.size.toLong()) left.toInt() else buf.size
                val r = inp.read(buf, 0, want)
                if (r < 0) throw EOFException()
                o.write(buf, 0, r)
                left -= r.toLong()
            }
        }
    }

    private fun handleRun(inp: DataInputStream, out: DataOutputStream) {
        try {
            val hlen = inp.readInt()
            if (hlen <= 0 || hlen > 16 * 1024 * 1024) {
                reply(out, "ERR bad request")
                return
            }
            val hb = ByteArray(hlen)
            inp.readFully(hb)
            val h = JSONObject(String(hb, Charsets.UTF_8))
            val idsA = h.getJSONArray("ids")
            val numsA = h.getJSONArray("nums")
            if (idsA.length() == 0 || idsA.length() != numsA.length()) {
                reply(out, "ERR bad request")
                return
            }
            if (!Settings.canDrawOverlays(this)) {
                reply(out, "ERR on this phone: turn on 'Display over other apps' for Controller")
                return
            }
            val files = h.getJSONArray("files")
            val txtSize = h.optLong("txtSize", 0L)
            val mode = h.optString("mode", "run")
            var total = txtSize
            val re = Regex("^[0-9]{1,6}\\.(png|jpg|jpeg|webp|gif)$", RegexOption.IGNORE_CASE)
            for (k in 0 until files.length()) {
                val o = files.getJSONObject(k)
                if (!re.matches(o.getString("name"))) {
                    reply(out, "ERR bad file name")
                    return
                }
                total += o.getLong("size")
            }
            if (total > filesDir.usableSpace - 50L * 1024L * 1024L) {
                reply(out, "ERR not enough free space on this phone")
                return
            }
            reply(out, "GO")

            synchronized(lock) {
                stopService(Intent(this, RunService::class.java))
                val dir = TextProvider.remoteDir(this)
                dir.deleteRecursively()
                dir.mkdirs()
                val txtFile = File(filesDir, "remote_txt.txt")
                txtFile.delete()
                if (txtSize > 0L) {
                    val tmp = File(filesDir, "remote_txt.tmp")
                    copyN(inp, tmp, txtSize)
                    if (!tmp.renameTo(txtFile)) throw Exception("cannot save the txt")
                }
                for (k in 0 until files.length()) {
                    val o = files.getJSONObject(k)
                    copyN(inp, File(dir, o.getString("name")), o.getLong("size"))
                }
            }

            val ids = IntArray(idsA.length()) { idsA.getInt(it) }
            val nums = ArrayList<String>()
            for (k in 0 until numsA.length()) nums.add(numsA.getString(k))
            val i = Intent(this, RunService::class.java)
            i.putExtra("ids", ids)
            i.putStringArrayListExtra("nums", nums)
            i.putExtra("gap", h.optInt("gap", 10))
            i.putExtra("pgap", h.optInt("pgap", 5))
            i.putExtra("autosend", h.optBoolean("autosend", true))
            i.putExtra("mode", mode)
            if (mode == "run") i.putExtra("folder", "remote")
            i.putExtra("txt", if (txtSize > 0L) TextProvider.REMOTE_TXT_URI else null)
            try {
                startService(i)
            } catch (e: Exception) {
                startForegroundService(i)
            }
            reply(out, "OK started " + ids.size + " browsers")
        } catch (e: Exception) {
            try {
                reply(out, "ERR " + (e.message ?: e.toString()))
            } catch (x: Exception) {
            }
        }
    }
}
