package com.example.model

import com.squareup.moshi.JsonClass

enum class VpnConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    ERROR
}

enum class TunnelProtocol {
    DOH_ENCRYPTED,
    UDP_FAST
}

enum class DnsAction {
    ENCRYPTED_DOH,
    FORWARDED_UDP,
    BLOCKED_TRACKER,
    FAILED
}

enum class LatencyStatus {
    UNTESTED,
    TESTING,
    MEASURED,
    UNREACHABLE
}

@JsonClass(generateAdapter = true)
data class VpnProfile(
    val id: String,
    val name: String,
    val regionLabel: String,
    val protocolLabel: String,
    val primaryDns: String,
    val secondaryDns: String = "",
    val dnsPort: Int = 53,
    val dohUrl: String? = null,
    val mtu: Int = 1500,
    val isBuiltIn: Boolean = false,
    val blocksAds: Boolean = false,
    val description: String = ""
)

data class ServerPingState(
    val status: LatencyStatus = LatencyStatus.UNTESTED,
    val latencyMs: Long? = null
)

data class DnsLogEntry(
    val id: Long,
    val timestampMs: Long,
    val domain: String,
    val action: DnsAction,
    val latencyMs: Long,
    val bytes: Int
)

data class VpnTelemetry(
    val state: VpnConnectionState = VpnConnectionState.DISCONNECTED,
    val activeProfileId: String? = null,
    val connectedSinceMs: Long = 0L,
    val txBytes: Long = 0L,
    val rxBytes: Long = 0L,
    val queriesCount: Long = 0L,
    val blockedCount: Long = 0L,
    val lastLatencyMs: Long = 0L,
    val latencyHistory: List<Long> = emptyList(),
    val errorMessage: String? = null
)

data class InstalledAppInfo(
    val packageName: String,
    val label: String
)

data class VpnSettings(
    val selectedProfileId: String = "cloudflare_fast",
    val protocolMode: TunnelProtocol = TunnelProtocol.DOH_ENCRYPTED,
    val adBlockEnabled: Boolean = true,
    val mtuOverride: Int = 1500,
    val darkTheme: Boolean = true,
    val excludedApps: Set<String> = emptySet(),
    val customBlockedDomains: Set<String> = emptySet()
)
