package com.example.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.OsConstants
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.data.DefaultProfiles
import com.example.data.VpnPreferencesRepository
import com.example.model.DnsAction
import com.example.model.TunnelProtocol
import com.example.model.VpnProfile
import com.example.model.VpnSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.TimeUnit

class LomaVpnService : VpnService() {

    companion object {
        const val ACTION_CONNECT = "com.example.vpn.ACTION_CONNECT"
        const val ACTION_DISCONNECT = "com.example.vpn.ACTION_DISCONNECT"
        const val ACTION_REFRESH = "com.example.vpn.ACTION_REFRESH"

        private const val CHANNEL_ID = "loma_vpn_channel"
        private const val NOTIFICATION_ID = 7001
        private val DOH_MEDIA_TYPE = "application/dns-message".toMediaType()

        fun startConnect(context: Context) {
            val intent = Intent(context, LomaVpnService::class.java).apply {
                action = ACTION_CONNECT
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun startDisconnect(context: Context) {
            val intent = Intent(context, LomaVpnService::class.java).apply {
                action = ACTION_DISCONNECT
            }
            context.startService(intent)
        }

        fun refreshConfig(context: Context) {
            val intent = Intent(context, LomaVpnService::class.java).apply {
                action = ACTION_REFRESH
            }
            context.startService(intent)
        }
    }

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var repository: VpnPreferencesRepository

    private var tunInterface: ParcelFileDescriptor? = null
    private var tunnelJob: Job? = null
    private val writeLock = Any()

    private val dohClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .writeTimeout(4, TimeUnit.SECONDS)
            .build()
    }

    override fun onCreate() {
        super.onCreate()
        repository = VpnPreferencesRepository(applicationContext)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_DISCONNECT -> {
                stopTunnel(null)
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_REFRESH -> {
                if (tunInterface != null) {
                    launchTunnel()
                }
            }

            ACTION_CONNECT, null -> {
                launchTunnel()
            }
        }
        return START_STICKY
    }

    private fun launchTunnel() {
        tunnelJob?.cancel()
        closeTunInterface()

        serviceScope.launch {
            val settings = repository.getCurrentSettings()
            val profile = repository.getProfileById(settings.selectedProfileId)

            VpnRuntimeBus.setConnecting(profile.id)
            startForegroundCompat(buildNotification(profile, settings.protocolMode))

            val pfd = establishTun(profile, settings)
            if (pfd == null) {
                VpnRuntimeBus.setDisconnected("ไม่สามารถสร้างอุโมงค์ TUN ได้ กรุณาอนุญาตสิทธิ์ VPN")
                stopSelf()
                return@launch
            }

            tunInterface = pfd
            VpnRuntimeBus.setConnected(profile.id)

            tunnelJob = serviceScope.launch(Dispatchers.IO) {
                runPacketLoop(pfd, profile, settings)
            }
        }
    }

    private fun establishTun(profile: VpnProfile, settings: VpnSettings): ParcelFileDescriptor? {
        return runCatching {
            val builder = Builder()
                .setSession(profile.name)
                .setMtu(settings.mtuOverride.coerceIn(1280, 1500))
                .addAddress("10.8.0.2", 32)
                .allowFamily(OsConstants.AF_INET)

            val primary = profile.primaryDns.trim()
            if (isValidIpv4(primary)) {
                builder.addDnsServer(primary)
                builder.addRoute(primary, 32)
            } else {
                builder.addDnsServer("1.1.1.1")
                builder.addRoute("1.1.1.1", 32)
            }

            val secondary = profile.secondaryDns.trim()
            if (secondary.isNotEmpty() && secondary != primary && isValidIpv4(secondary)) {
                builder.addDnsServer(secondary)
                builder.addRoute(secondary, 32)
            }

            // Always exclude self to prevent routing loop for DoH / protected UDP
            runCatching { builder.addDisallowedApplication(packageName) }

            // Apply user split-tunneling exclusions
            settings.excludedApps.forEach { pkg ->
                if (pkg != packageName) {
                    try {
                        builder.addDisallowedApplication(pkg)
                    } catch (_: PackageManager.NameNotFoundException) {
                        // Ignore uninstalled apps
                    }
                }
            }

            builder.establish()
        }.getOrNull()
    }

    private fun CoroutineScope.runPacketLoop(
        pfd: ParcelFileDescriptor,
        profile: VpnProfile,
        settings: VpnSettings
    ) {
        val input = FileInputStream(pfd.fileDescriptor)
        val output = FileOutputStream(pfd.fileDescriptor)
        val buffer = ByteArray(32768)

        try {
            while (isActive) {
                val length = input.read(buffer)
                if (length <= 0) {
                    if (length < 0) break
                    continue
                }

                val parsed = DnsPacketCodec.parseIpv4UdpPacket(buffer, length) ?: continue
                if (parsed.dstPort != 53) continue

                val packetCopyLen = length
                launch {
                    handleDnsPacket(
                        output = output,
                        requestPacket = parsed,
                        rawRequestLen = packetCopyLen,
                        profile = profile,
                        settings = settings
                    )
                }
            }
        } catch (_: Exception) {
            // Normal exit when TUN descriptor is closed on disconnect
        }
    }

    private fun handleDnsPacket(
        output: FileOutputStream,
        requestPacket: ParsedUdpPacket,
        rawRequestLen: Int,
        profile: VpnProfile,
        settings: VpnSettings
    ) {
        val domain = DnsPacketCodec.extractDnsDomain(requestPacket.payload) ?: "unknown"
        val startNs = System.nanoTime()

        val shouldBlock = (settings.adBlockEnabled || profile.blocksAds) &&
            DefaultProfiles.isDomainBlocked(domain, settings.customBlockedDomains)

        if (shouldBlock) {
            val blockedDns = DnsPacketCodec.buildBlockedDnsResponse(requestPacket.payload) ?: return
            val responseFrame = DnsPacketCodec.buildIpv4UdpResponsePacket(requestPacket, blockedDns)
            writeFrame(output, responseFrame)
            val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            VpnRuntimeBus.recordPacketEvent(
                domain = domain,
                action = DnsAction.BLOCKED_TRACKER,
                txDelta = rawRequestLen,
                rxDelta = responseFrame.size,
                latencyMs = latencyMs
            )
            return
        }

        val encryptedMode = settings.protocolMode == TunnelProtocol.DOH_ENCRYPTED
        val dnsResponse: ByteArray? = if (encryptedMode) {
            // Do not silently downgrade encrypted DNS to plain UDP on failure.
            profile.dohUrl?.takeIf { it.isNotBlank() }?.let { endpoint ->
                forwardViaDoh(endpoint, requestPacket.payload)
            }
        } else {
            forwardViaProtectedUdp(
                dnsPayload = requestPacket.payload,
                serverIp = profile.primaryDns,
                serverPort = profile.dnsPort
            )
        }
        val usedDoh = encryptedMode

        val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)

        if (dnsResponse != null) {
            val responseFrame = DnsPacketCodec.buildIpv4UdpResponsePacket(requestPacket, dnsResponse)
            writeFrame(output, responseFrame)
            VpnRuntimeBus.recordPacketEvent(
                domain = domain,
                action = if (usedDoh) DnsAction.ENCRYPTED_DOH else DnsAction.FORWARDED_UDP,
                txDelta = rawRequestLen,
                rxDelta = responseFrame.size,
                latencyMs = latencyMs
            )
        } else {
            VpnRuntimeBus.recordPacketEvent(
                domain = domain,
                action = DnsAction.FAILED,
                txDelta = rawRequestLen,
                rxDelta = 0,
                latencyMs = latencyMs
            )
        }
    }

    private fun forwardViaDoh(dohUrl: String, dnsQuery: ByteArray): ByteArray? {
        return runCatching {
            val request = Request.Builder()
                .url(dohUrl)
                .header("Accept", "application/dns-message")
                .post(dnsQuery.toRequestBody(DOH_MEDIA_TYPE))
                .build()
            dohClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                response.body?.bytes()?.takeIf { isValidDnsResponse(dnsQuery, it) }
            }
        }.getOrNull()
    }

    private fun forwardViaProtectedUdp(
        dnsPayload: ByteArray,
        serverIp: String,
        serverPort: Int
    ): ByteArray? {
        return runCatching {
            DatagramSocket().use { socket ->
                if (!protect(socket)) return null
                socket.soTimeout = 3500
                val addr = InetAddress.getByName(serverIp)
                socket.connect(addr, serverPort)
                val outPacket = DatagramPacket(dnsPayload, dnsPayload.size)
                socket.send(outPacket)

                val recvBuf = ByteArray(4096)
                val inPacket = DatagramPacket(recvBuf, recvBuf.size)
                socket.receive(inPacket)
                recvBuf.copyOf(inPacket.length).takeIf { isValidDnsResponse(dnsPayload, it) }
            }
        }.getOrNull()
    }

    private fun isValidDnsResponse(query: ByteArray, response: ByteArray): Boolean {
        if (query.size < 12 || response.size < 12 || response.size > 4096) return false

        // DNS transaction ID must match, and the packet must be a response.
        if (query[0] != response[0] || query[1] != response[1]) return false
        val queryFlags = ((query[2].toInt() and 0xFF) shl 8) or (query[3].toInt() and 0xFF)
        val responseFlags = ((response[2].toInt() and 0xFF) shl 8) or (response[3].toInt() and 0xFF)
        if ((responseFlags and 0x8000) == 0) return false
        if ((queryFlags and 0x7800) != (responseFlags and 0x7800)) return false

        val queryQuestions = ((query[4].toInt() and 0xFF) shl 8) or (query[5].toInt() and 0xFF)
        val responseQuestions = ((response[4].toInt() and 0xFF) shl 8) or (response[5].toInt() and 0xFF)
        return queryQuestions > 0 && queryQuestions == responseQuestions
    }

    private fun writeFrame(output: FileOutputStream, frame: ByteArray) {
        synchronized(writeLock) {
            runCatching {
                output.write(frame)
            }
        }
    }

    private fun isValidIpv4(ip: String): Boolean {
        val parts = ip.split('.')
        if (parts.size != 4) return false
        return parts.all { part ->
            val num = part.toIntOrNull() ?: return false
            num in 0..255
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (_: SecurityException) {
            // Fallback gracefully if OS restricts foreground start
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.vpn_notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(profile: VpnProfile, protocol: TunnelProtocol): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val disconnectIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, LomaVpnService::class.java).apply { action = ACTION_DISCONNECT },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val modeLabel = if (protocol == TunnelProtocol.DOH_ENCRYPTED) "DoH" else "UDP"
        val contentText = "${profile.name} (${profile.primaryDns}) • $modeLabel"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_shield)
            .setContentTitle(getString(R.string.vpn_notif_title))
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.vpn_notif_disconnect),
                disconnectIntent
            )
            .build()
    }

    private fun stopTunnel(errorMsg: String?) {
        tunnelJob?.cancel()
        tunnelJob = null
        closeTunInterface()
        VpnRuntimeBus.setDisconnected(errorMsg)
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    private fun closeTunInterface() {
        runCatching { tunInterface?.close() }
        tunInterface = null
    }

    override fun onRevoke() {
        stopTunnel(null)
        stopSelf()
        super.onRevoke()
    }

    override fun onDestroy() {
        stopTunnel(null)
        serviceScope.cancel()
        super.onDestroy()
    }
}
