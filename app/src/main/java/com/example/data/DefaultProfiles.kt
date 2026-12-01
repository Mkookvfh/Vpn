package com.example.data

import com.example.model.VpnProfile

object DefaultProfiles {

    val builtInProfiles: List<VpnProfile> = listOf(
        VpnProfile(
            id = "cloudflare_fast",
            name = "Cloudflare Secure",
            regionLabel = "Global Anycast • SG/BKK",
            protocolLabel = "DoH TLS 1.3",
            primaryDns = "1.1.1.1",
            secondaryDns = "1.0.0.1",
            dnsPort = 53,
            dohUrl = "https://cloudflare-dns.com/dns-query",
            mtu = 1500,
            isBuiltIn = true,
            blocksAds = false,
            description = "เร็วสูงสุดระดับโลก เชื่อมต่อโหนดใกล้ประเทศไทยอัตโนมัติ"
        ),
        VpnProfile(
            id = "adguard_shield",
            name = "AdGuard Shield",
            regionLabel = "Global DNS Filter",
            protocolLabel = "DoH + AdBlock",
            primaryDns = "94.140.14.14",
            secondaryDns = "94.140.15.15",
            dnsPort = 53,
            dohUrl = "https://dns.adguard-dns.com/dns-query",
            mtu = 1500,
            isBuiltIn = true,
            blocksAds = true,
            description = "กรองโฆษณา ป๊อปอัป และตัวติดตามในระดับอุโมงค์ DNS"
        ),
        VpnProfile(
            id = "cloudflare_family",
            name = "Cloudflare Family",
            regionLabel = "Malware & SafeGuard",
            protocolLabel = "DoH SafeFilter",
            primaryDns = "1.1.1.3",
            secondaryDns = "1.0.0.3",
            dnsPort = 53,
            dohUrl = "https://family.cloudflare-dns.com/dns-query",
            mtu = 1500,
            isBuiltIn = true,
            blocksAds = false,
            description = "ป้องกันมัลแวร์ ฟิชชิ่ง และเว็บไซต์อันตรายสำหรับทุกคนในบ้าน"
        ),
        VpnProfile(
            id = "quad9_secure",
            name = "Quad9 Threat Shield",
            regionLabel = "Zurich / Anycast",
            protocolLabel = "DoH ThreatBlock",
            primaryDns = "9.9.9.9",
            secondaryDns = "149.112.112.112",
            dnsPort = 53,
            dohUrl = "https://dns.quad9.net/dns-query",
            mtu = 1500,
            isBuiltIn = true,
            blocksAds = false,
            description = "ปกป้องภัยคุกคามไซเบอร์และโดเมนหลอกลวงแบบเรียลไทม์"
        ),
        VpnProfile(
            id = "google_dns",
            name = "Google Public DNS",
            regionLabel = "Global Low-Latency",
            protocolLabel = "DoH HTTP/2",
            primaryDns = "8.8.8.8",
            secondaryDns = "8.8.4.4",
            dnsPort = 53,
            dohUrl = "https://dns.google/dns-query",
            mtu = 1500,
            isBuiltIn = true,
            blocksAds = false,
            description = "เสถียรสูง เชื่อมต่อต่อเนื่องไม่สะดุดสำหรับดูวิดีโอและเล่นเกม"
        )
    )

    // Lightweight built-in tracker & ad domain suffixes blocked locally when AdShield is active
    val builtInAdTrackerSuffixes: Set<String> = setOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "adservice.google.com",
        "pagead2.googlesyndication.com",
        "ads.facebook.com",
        "an.facebook.com",
        "pixel.facebook.com",
        "ads.tiktok.com",
        "analytics.tiktok.com",
        "ads-api.twitter.com",
        "ads.yahoo.com",
        "adnxs.com",
        "app-measurement.com",
        "appsflyer.com",
        "adjust.com",
        "branch.io",
        "criteo.com",
        "taboola.com",
        "outbrain.com",
        "scorecardresearch.com",
        "quantserve.com",
        "pubmatic.com",
        "rubiconproject.com",
        "openx.net",
        "unityads.unity3d.com",
        "applovin.com",
        "vungle.com",
        "mopub.com",
        "inmobi.com",
        "chartboost.com",
        "ironsrc.com",
        "flurry.com",
        "mixpanel.com",
        "segment.io",
        "amplitude.com",
        "hotjar.com",
        "smartadserver.com",
        "advertising.com",
        "zedo.com",
        "popads.net",
        "propellerads.com",
        "exoclick.com"
    )

    fun isDomainBlocked(domain: String, customBlocked: Set<String>): Boolean {
        val normalized = domain.trim().lowercase().trimEnd('.')
        if (normalized.isEmpty()) return false
        return matchesSuffixSet(normalized, builtInAdTrackerSuffixes) ||
            matchesSuffixSet(normalized, customBlocked)
    }

    private fun matchesSuffixSet(domain: String, suffixes: Set<String>): Boolean {
        if (domain in suffixes) return true
        var idx = domain.indexOf('.')
        while (idx != -1) {
            val parent = domain.substring(idx + 1)
            if (parent in suffixes) return true
            idx = domain.indexOf('.', idx + 1)
        }
        return false
    }
}
