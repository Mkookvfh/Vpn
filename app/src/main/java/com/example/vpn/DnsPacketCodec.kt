package com.example.vpn

import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger

data class ParsedUdpPacket(
    val srcIp: ByteArray,
    val dstIp: ByteArray,
    val srcPort: Int,
    val dstPort: Int,
    val payload: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ParsedUdpPacket) return false
        return srcIp.contentEquals(other.srcIp) &&
            dstIp.contentEquals(other.dstIp) &&
            srcPort == other.srcPort &&
            dstPort == other.dstPort &&
            payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = srcIp.contentHashCode()
        result = 31 * result + dstIp.contentHashCode()
        result = 31 * result + srcPort
        result = 31 * result + dstPort
        result = 31 * result + payload.contentHashCode()
        return result
    }
}

object DnsPacketCodec {

    private val ipIdCounter = AtomicInteger(1)

    fun parseIpv4UdpPacket(packet: ByteArray, length: Int): ParsedUdpPacket? {
        if (length < 28 || length > packet.size) return null

        val version = (packet[0].toInt() ushr 4) and 0x0F
        if (version != 4) return null

        val ihl = (packet[0].toInt() and 0x0F) * 4
        if (ihl < 20 || length < ihl + 8) return null

        val protocol = packet[9].toInt() and 0xFF
        if (protocol != 17) return null // UDP only

        val totalLength = ((packet[2].toInt() and 0xFF) shl 8) or (packet[3].toInt() and 0xFF)
        val effectiveLen = minOf(length, totalLength)
        if (effectiveLen < ihl + 8) return null

        val srcIp = packet.copyOfRange(12, 16)
        val dstIp = packet.copyOfRange(16, 20)

        val srcPort = ((packet[ihl].toInt() and 0xFF) shl 8) or (packet[ihl + 1].toInt() and 0xFF)
        val dstPort = ((packet[ihl + 2].toInt() and 0xFF) shl 8) or (packet[ihl + 3].toInt() and 0xFF)
        val udpLength = ((packet[ihl + 4].toInt() and 0xFF) shl 8) or (packet[ihl + 5].toInt() and 0xFF)

        val payloadStart = ihl + 8
        val payloadEnd = minOf(effectiveLen, ihl + udpLength)
        if (payloadEnd <= payloadStart) return null

        val payload = packet.copyOfRange(payloadStart, payloadEnd)
        return ParsedUdpPacket(
            srcIp = srcIp,
            dstIp = dstIp,
            srcPort = srcPort,
            dstPort = dstPort,
            payload = payload
        )
    }

    fun extractDnsDomain(dnsPayload: ByteArray): String? {
        if (dnsPayload.size < 13) return null
        val qdCount = ((dnsPayload[4].toInt() and 0xFF) shl 8) or (dnsPayload[5].toInt() and 0xFF)
        if (qdCount < 1) return null

        var offset = 12
        val labels = mutableListOf<String>()
        var hops = 0
        while (offset < dnsPayload.size && hops < 64) {
            val len = dnsPayload[offset].toInt() and 0xFF
            if (len == 0) break
            // Compression pointer not expected in first question, guard safely
            if ((len and 0xC0) == 0xC0) break
            offset++
            if (offset + len > dnsPayload.size) return null
            val label = String(dnsPayload, offset, len, Charsets.US_ASCII)
            labels.add(label)
            offset += len
            hops++
        }
        return if (labels.isEmpty()) null else labels.joinToString(".").lowercase()
    }

    fun buildBlockedDnsResponse(query: ByteArray): ByteArray? {
        if (query.size < 12) return null
        val qdCount = ((query[4].toInt() and 0xFF) shl 8) or (query[5].toInt() and 0xFF)
        if (qdCount < 1) return null

        // Locate end of Question section
        var offset = 12
        while (offset < query.size) {
            val len = query[offset].toInt() and 0xFF
            if (len == 0) {
                offset++
                break
            }
            if ((len and 0xC0) == 0xC0) {
                offset += 2
                break
            }
            offset += 1 + len
        }
        val questionEnd = offset + 4 // QTYPE (2) + QCLASS (2)
        if (questionEnd > query.size) return null

        val response = ByteArray(questionEnd)
        // Copy Transaction ID
        response[0] = query[0]
        response[1] = query[1]
        // Flags: QR=1, preserve RD bit, RA=1, RCODE=3 (NXDOMAIN)
        val rdBit = query[2].toInt() and 0x01
        response[2] = (0x80 or rdBit).toByte()
        response[3] = 0x83.toByte()
        // QDCOUNT = 1, ANCOUNT = 0, NSCOUNT = 0, ARCOUNT = 0
        response[4] = 0x00
        response[5] = 0x01
        // Copy Question section verbatim
        System.arraycopy(query, 12, response, 12, questionEnd - 12)
        return response
    }

    fun buildIpv4UdpResponsePacket(request: ParsedUdpPacket, udpPayload: ByteArray): ByteArray {
        val ipHeaderLen = 20
        val udpLen = 8 + udpPayload.size
        val totalLen = ipHeaderLen + udpLen

        val out = ByteArray(totalLen)
        val buf = ByteBuffer.wrap(out)

        // IPv4 Header
        buf.put(0x45.toByte()) // Version 4, IHL 5
        buf.put(0x00.toByte()) // DSCP/ECN
        buf.putShort(totalLen.toShort())
        buf.putShort((ipIdCounter.getAndIncrement() and 0xFFFF).toShort())
        buf.putShort(0x4000.toShort()) // Don't fragment
        buf.put(64.toByte()) // TTL
        buf.put(17.toByte()) // UDP
        buf.putShort(0.toShort()) // Checksum placeholder
        buf.put(request.dstIp) // Response Src = Request Dst
        buf.put(request.srcIp) // Response Dst = Request Src

        // UDP Header
        buf.putShort(request.dstPort.toShort())
        buf.putShort(request.srcPort.toShort())
        buf.putShort(udpLen.toShort())
        buf.putShort(0.toShort()) // UDP checksum placeholder
        buf.put(udpPayload)

        // Compute IPv4 Header Checksum
        val ipChecksum = onesComplementSum(out, 0, ipHeaderLen)
        out[10] = ((ipChecksum ushr 8) and 0xFF).toByte()
        out[11] = (ipChecksum and 0xFF).toByte()

        // Compute UDP Checksum with IPv4 pseudo-header
        val udpChecksum = computeUdpChecksum(
            srcIp = request.dstIp,
            dstIp = request.srcIp,
            udpSegment = out,
            udpOffset = ipHeaderLen,
            udpLength = udpLen
        )
        out[26] = ((udpChecksum ushr 8) and 0xFF).toByte()
        out[27] = (udpChecksum and 0xFF).toByte()

        return out
    }

    private fun onesComplementSum(data: ByteArray, offset: Int, length: Int): Int {
        var sum = 0L
        var i = offset
        val end = offset + length
        while (i + 1 < end) {
            val word = ((data[i].toInt() and 0xFF) shl 8) or (data[i + 1].toInt() and 0xFF)
            sum += word
            i += 2
        }
        if (i < end) {
            sum += (data[i].toInt() and 0xFF) shl 8
        }
        while ((sum ushr 16) != 0L) {
            sum = (sum and 0xFFFF) + (sum ushr 16)
        }
        return sum.inv().toInt() and 0xFFFF
    }

    private fun computeUdpChecksum(
        srcIp: ByteArray,
        dstIp: ByteArray,
        udpSegment: ByteArray,
        udpOffset: Int,
        udpLength: Int
    ): Int {
        var sum = 0L

        // Pseudo-header: Src IP + Dst IP + Protocol(17) + UDP Length
        sum += ((srcIp[0].toInt() and 0xFF) shl 8) or (srcIp[1].toInt() and 0xFF)
        sum += ((srcIp[2].toInt() and 0xFF) shl 8) or (srcIp[3].toInt() and 0xFF)
        sum += ((dstIp[0].toInt() and 0xFF) shl 8) or (dstIp[1].toInt() and 0xFF)
        sum += ((dstIp[2].toInt() and 0xFF) shl 8) or (dstIp[3].toInt() and 0xFF)
        sum += 17L
        sum += udpLength.toLong()

        var i = udpOffset
        val end = udpOffset + udpLength
        while (i + 1 < end) {
            val word = ((udpSegment[i].toInt() and 0xFF) shl 8) or (udpSegment[i + 1].toInt() and 0xFF)
            sum += word
            i += 2
        }
        if (i < end) {
            sum += (udpSegment[i].toInt() and 0xFF) shl 8
        }

        while ((sum ushr 16) != 0L) {
            sum = (sum and 0xFFFF) + (sum ushr 16)
        }
        val checksum = sum.inv().toInt() and 0xFFFF
        return if (checksum == 0) 0xFFFF else checksum
    }
}
