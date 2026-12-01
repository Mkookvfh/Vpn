package com.example.vpn

import com.example.model.TunnelProtocol
import com.example.model.VpnProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

object LatencyProbe {

    private val probeClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .writeTimeout(3, TimeUnit.SECONDS)
        .build()

    // Minimal valid DNS A query for "example.com" (RFC 1035 wire format)
    private val sampleDnsQuery: ByteArray = byteArrayOf(
        0x12, 0x34, // ID
        0x01, 0x00, // Standard query, recursion desired
        0x00, 0x01, // QDCOUNT = 1
        0x00, 0x00, // ANCOUNT = 0
        0x00, 0x00, // NSCOUNT = 0
        0x00, 0x00, // ARCOUNT = 0
        0x07, 'e'.code.toByte(), 'x'.code.toByte(), 'a'.code.toByte(), 'm'.code.toByte(),
        'p'.code.toByte(), 'l'.code.toByte(), 'e'.code.toByte(),
        0x03, 'c'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(),
        0x00,       // End of QNAME
        0x00, 0x01, // QTYPE = A
        0x00, 0x01  // QCLASS = IN
    )

    private val DOH_MEDIA_TYPE = "application/dns-message".toMediaType()

    suspend fun measureProfileLatencyMs(
        profile: VpnProfile,
        protocol: TunnelProtocol
    ): Long? = withContext(Dispatchers.IO) {
        if (protocol == TunnelProtocol.DOH_ENCRYPTED && !profile.dohUrl.isNullOrBlank()) {
            measureDohLatency(profile.dohUrl) ?: measureUdpOrTcpLatency(profile.primaryDns, profile.dnsPort)
        } else {
            measureUdpOrTcpLatency(profile.primaryDns, profile.dnsPort)
        }
    }

    private fun measureDohLatency(dohUrl: String): Long? {
        return runCatching {
            val request = Request.Builder()
                .url(dohUrl)
                .header("Accept", "application/dns-message")
                .post(sampleDnsQuery.toRequestBody(DOH_MEDIA_TYPE))
                .build()
            val startNs = System.nanoTime()
            probeClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                response.body?.bytes()
            }
            ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
        }.getOrNull()
    }

    private fun measureUdpOrTcpLatency(host: String, port: Int): Long? {
        // First try real UDP DNS query timing
        val udpResult = runCatching {
            DatagramSocket().use { socket ->
                socket.soTimeout = 2500
                val address = InetAddress.getByName(host)
                val outPacket = DatagramPacket(sampleDnsQuery, sampleDnsQuery.size, address, port)
                val inBuf = ByteArray(512)
                val inPacket = DatagramPacket(inBuf, inBuf.size)
                val startNs = System.nanoTime()
                socket.send(outPacket)
                socket.receive(inPacket)
                ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            }
        }.getOrNull()
        if (udpResult != null) return udpResult

        // Fallback to TCP connect handshake timing
        return runCatching {
            Socket().use { socket ->
                val startNs = System.nanoTime()
                socket.connect(InetSocketAddress(host, port), 2500)
                ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            }
        }.getOrNull()
    }
}
