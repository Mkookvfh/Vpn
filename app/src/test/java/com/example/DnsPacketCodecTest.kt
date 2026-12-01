package com.example

import com.example.data.DefaultProfiles
import com.example.vpn.DnsPacketCodec
import com.example.vpn.ParsedUdpPacket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsPacketCodecTest {

    private fun buildSampleDnsQuery(domain: String): ByteArray {
        val labels = domain.split('.')
        val qnameBytes = mutableListOf<Byte>()
        for (label in labels) {
            qnameBytes.add(label.length.toByte())
            label.forEach { qnameBytes.add(it.code.toByte()) }
        }
        qnameBytes.add(0.toByte())

        val header = byteArrayOf(
            0xAB.toByte(), 0xCD.toByte(), // ID
            0x01, 0x00, // Standard query, RD=1
            0x00, 0x01, // QDCOUNT=1
            0x00, 0x00,
            0x00, 0x00,
            0x00, 0x00
        )
        val qTail = byteArrayOf(0x00, 0x01, 0x00, 0x01) // QTYPE=A, QCLASS=IN
        return header + qnameBytes.toByteArray() + qTail
    }

    @Test
    fun extractDnsDomain_parsesStandardDomain() {
        val query = buildSampleDnsQuery("api.cloudflare.com")
        val extracted = DnsPacketCodec.extractDnsDomain(query)
        assertEquals("api.cloudflare.com", extracted)
    }

    @Test
    fun buildBlockedDnsResponse_returnsValidNxDomain() {
        val query = buildSampleDnsQuery("doubleclick.net")
        val response = DnsPacketCodec.buildBlockedDnsResponse(query)
        assertNotNull(response)
        response!!
        assertEquals(0xAB.toByte(), response[0])
        assertEquals(0xCD.toByte(), response[1])
        assertEquals(0x81.toByte(), response[2]) // QR=1, RD=1
        assertEquals(0x83.toByte(), response[3]) // RA=1, RCODE=3 (NXDOMAIN)
        assertEquals("doubleclick.net", DnsPacketCodec.extractDnsDomain(response))
    }

    @Test
    fun buildIpv4UdpResponsePacket_roundTripsCleanly() {
        val query = buildSampleDnsQuery("example.com")
        val req = ParsedUdpPacket(
            srcIp = byteArrayOf(10, 8, 0, 2),
            dstIp = byteArrayOf(1, 1, 1, 1),
            srcPort = 54321,
            dstPort = 53,
            payload = query
        )
        val blocked = DnsPacketCodec.buildBlockedDnsResponse(query)!!
        val frame = DnsPacketCodec.buildIpv4UdpResponsePacket(req, blocked)

        val reparsed = DnsPacketCodec.parseIpv4UdpPacket(frame, frame.size)
        assertNotNull(reparsed)
        reparsed!!
        assertEquals(53, reparsed.srcPort)
        assertEquals(54321, reparsed.dstPort)
        assertTrue(reparsed.srcIp.contentEquals(byteArrayOf(1, 1, 1, 1)))
        assertTrue(reparsed.dstIp.contentEquals(byteArrayOf(10, 8, 0, 2)))
    }

    @Test
    fun blocklist_matchesSubdomainsAndCustomRules() {
        assertTrue(DefaultProfiles.isDomainBlocked("stats.doubleclick.net", emptySet()))
        assertTrue(DefaultProfiles.isDomainBlocked("sub.ads.example.com", setOf("ads.example.com")))
        assertFalse(DefaultProfiles.isDomainBlocked("example.com", setOf("ads.example.com")))
    }
}
