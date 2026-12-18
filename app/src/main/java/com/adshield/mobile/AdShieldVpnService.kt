package com.adshield.mobile

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.Locale
import kotlin.concurrent.thread

class AdShieldVpnService : VpnService() {
    companion object {
        const val ACTION_START = "com.adshield.mobile.START"
        const val ACTION_STOP = "com.adshield.mobile.STOP"
        private const val CHANNEL = "adshield_vpn"
        private const val NOTIFICATION_ID = 41
        private const val UPSTREAM_DNS = "1.1.1.1"
    }

    @Volatile private var running = false
    private var tun: ParcelFileDescriptor? = null

    // Conservative starter list. Do not block a platform's media/content hostnames.
    private val blockedDomains = setOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com",
        "adservice.google.com", "adnxs.com", "adform.net", "advertising.com",
        "amazon-adsystem.com", "scorecardresearch.com", "taboola.com",
        "outbrain.com", "criteo.com", "adsrvr.org", "pubmatic.com",
        "openx.net", "moatads.com", "serving-sys.com", "casalemedia.com",
        "rubiconproject.com", "smartadserver.com", " lijit.com".trim()
    )

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopFiltering()
            ACTION_START, null -> startFiltering()
        }
        return START_STICKY
    }

    private fun startFiltering() {
        if (running) return
        createChannel()
        startForeground(NOTIFICATION_ID, buildNotification())

        val selected = getSharedPreferences("adshield", MODE_PRIVATE)
            .getStringSet("selected_apps", emptySet()) ?: emptySet()

        val builder = Builder()
            .setSession("AdShield DNS Filter")
            .setMtu(1500)
            .addAddress("10.0.0.2", 32)
            .addDnsServer("10.0.0.1")
            .addRoute("10.0.0.1", 32)

        try {
            selected.forEach { builder.addAllowedApplication(it) }
        } catch (_: Exception) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        val descriptor = builder.establish()
        if (descriptor == null) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        tun = descriptor
        running = true
        getSharedPreferences("adshield", MODE_PRIVATE).edit().putBoolean("active", true).apply()
        thread(name = "AdShield-DNS") { packetLoop(descriptor) }
    }

    private fun packetLoop(descriptor: ParcelFileDescriptor) {
        val input = FileInputStream(descriptor.fileDescriptor)
        val output = FileOutputStream(descriptor.fileDescriptor)
        val buffer = ByteArray(32767)
        while (running) {
            try {
                val length = input.read(buffer)
                if (length > 0) handlePacket(buffer.copyOf(length), output)
            } catch (_: Exception) {
                if (!running) break
            }
        }
        try { input.close() } catch (_: Exception) {}
        try { output.close() } catch (_: Exception) {}
    }

    private fun handlePacket(packet: ByteArray, output: FileOutputStream) {
        if (packet.size < 28 || ((packet[0].toInt() ushr 4) and 0xF) != 4) return
        val ihl = (packet[0].toInt() and 0xF) * 4
        if (ihl < 20 || packet.size < ihl + 8 || (packet[9].toInt() and 255) != 17) return
        if (u16(packet, ihl + 2) != 53) return
        val udpLen = u16(packet, ihl + 4)
        val dnsStart = ihl + 8
        if (udpLen < 8 || dnsStart + udpLen - 8 > packet.size) return
        val dns = packet.copyOfRange(dnsStart, dnsStart + udpLen - 8)
        val domain = readQueryName(dns) ?: return
        val blocked = blockedDomains.any { domain == it || domain.endsWith(".$it") }

        if (blocked) {
            val response = dns.copyOf()
            if (response.size < 12) return
            response[2] = 0x81.toByte()
            response[3] = 0x83.toByte()
            for (i in 6..11) response[i] = 0
            writePacket(packet, response, output)
            increment("blocked")
        } else {
            try {
                DatagramSocket().use { socket ->
                    if (!protect(socket)) return
                    socket.soTimeout = 4000
                    socket.send(DatagramPacket(dns, dns.size, InetAddress.getByName(UPSTREAM_DNS), 53))
                    val bytes = ByteArray(4096)
                    val reply = DatagramPacket(bytes, bytes.size)
                    socket.receive(reply)
                    writePacket(packet, bytes.copyOf(reply.length), output)
                    increment("passed")
                }
            } catch (_: Exception) {
                // DNS failure is not converted into a fake successful response.
            }
        }
    }

    private fun readQueryName(dns: ByteArray): String? {
        if (dns.size < 17) return null
        var pos = 12
        val labels = mutableListOf<String>()
        while (pos < dns.size) {
            val n = dns[pos++].toInt() and 255
            if (n == 0) break
            if (n > 63 || pos + n > dns.size) return null
            labels.add(String(dns, pos, n, Charsets.US_ASCII))
            pos += n
        }
        return if (labels.isEmpty()) null else labels.joinToString(".").lowercase(Locale.ROOT)
    }

    private fun writePacket(original: ByteArray, dns: ByteArray, output: FileOutputStream) {
        val ihl = (original[0].toInt() and 15) * 4
        val src = original.copyOfRange(12, 16)
        val dst = original.copyOfRange(16, 20)
        val srcPort = original.copyOfRange(ihl, ihl + 2)
        val dstPort = original.copyOfRange(ihl + 2, ihl + 4)
        val udpLength = 8 + dns.size
        val out = ByteArray(20 + udpLength)
        out[0] = 0x45
        put16(out, 2, out.size)
        put16(out, 6, 0x4000)
        out[8] = 64
        out[9] = 17
        System.arraycopy(dst, 0, out, 12, 4)
        System.arraycopy(src, 0, out, 16, 4)
        put16(out, 10, checksum(out, 0, 20))
        System.arraycopy(dstPort, 0, out, 20, 2)
        System.arraycopy(srcPort, 0, out, 22, 2)
        put16(out, 24, udpLength)
        System.arraycopy(dns, 0, out, 28, dns.size)
        output.write(out)
    }

    private fun increment(key: String) {
        val p = getSharedPreferences("adshield", MODE_PRIVATE)
        p.edit().putLong(key, p.getLong(key, 0) + 1).apply()
    }

    private fun u16(b: ByteArray, i: Int) = ((b[i].toInt() and 255) shl 8) or (b[i + 1].toInt() and 255)
    private fun put16(b: ByteArray, i: Int, value: Int) {
        b[i] = (value ushr 8).toByte()
        b[i + 1] = value.toByte()
    }
    private fun checksum(b: ByteArray, start: Int, len: Int): Int {
        var sum = 0L
        var i = start
        while (i < start + len) {
            val word = ((b[i].toInt() and 255) shl 8) + if (i + 1 < start + len) (b[i + 1].toInt() and 255) else 0
            sum += word
            i += 2
        }
        while ((sum ushr 16) != 0L) sum = (sum and 0xffff) + (sum ushr 16)
        return sum.inv().toInt() and 0xffff
    }

    private fun stopFiltering() {
        running = false
        try { tun?.close() } catch (_: Exception) {}
        tun = null
        getSharedPreferences("adshield", MODE_PRIVATE).edit().putBoolean("active", false).apply()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL, "AdShield protection", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val pending = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL)
                .setContentTitle("AdShield is active")
                .setContentText("Filtering DNS for your selected apps")
                .setSmallIcon(android.R.drawable.ic_lock_lock)
                .setContentIntent(pending).setOngoing(true).build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setContentTitle("AdShield is active")
                .setContentText("Filtering DNS for selected apps")
                .setSmallIcon(android.R.drawable.ic_lock_lock)
                .setOngoing(true).build()
        }
    }

    override fun onDestroy() {
        running = false
        try { tun?.close() } catch (_: Exception) {}
        getSharedPreferences("adshield", MODE_PRIVATE).edit().putBoolean("active", false).apply()
        super.onDestroy()
    }
}
