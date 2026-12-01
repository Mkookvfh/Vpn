package com.example.vpn

import com.example.model.DnsAction
import com.example.model.DnsLogEntry
import com.example.model.VpnConnectionState
import com.example.model.VpnTelemetry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicLong

object VpnRuntimeBus {

    private const val MAX_LOGS = 150
    private const val MAX_LATENCY_POINTS = 24

    private val logIdGen = AtomicLong(1L)

    private val _telemetry = MutableStateFlow(VpnTelemetry())
    val telemetry: StateFlow<VpnTelemetry> = _telemetry.asStateFlow()

    private val _logs = MutableStateFlow<List<DnsLogEntry>>(emptyList())
    val logs: StateFlow<List<DnsLogEntry>> = _logs.asStateFlow()

    fun setConnecting(profileId: String) {
        _telemetry.update {
            it.copy(
                state = VpnConnectionState.CONNECTING,
                activeProfileId = profileId,
                errorMessage = null
            )
        }
    }

    fun setConnected(profileId: String) {
        _telemetry.update {
            VpnTelemetry(
                state = VpnConnectionState.CONNECTED,
                activeProfileId = profileId,
                connectedSinceMs = System.currentTimeMillis(),
                txBytes = 0L,
                rxBytes = 0L,
                queriesCount = 0L,
                blockedCount = 0L,
                lastLatencyMs = 0L,
                latencyHistory = emptyList(),
                errorMessage = null
            )
        }
    }

    fun setDisconnected(errorMessage: String? = null) {
        _telemetry.update {
            it.copy(
                state = if (errorMessage != null) VpnConnectionState.ERROR else VpnConnectionState.DISCONNECTED,
                connectedSinceMs = 0L,
                errorMessage = errorMessage
            )
        }
    }

    fun recordPacketEvent(
        domain: String,
        action: DnsAction,
        txDelta: Int,
        rxDelta: Int,
        latencyMs: Long
    ) {
        _telemetry.update { current ->
            val updatedHistory = if (latencyMs > 0 && action != DnsAction.FAILED) {
                (current.latencyHistory + latencyMs).takeLast(MAX_LATENCY_POINTS)
            } else {
                current.latencyHistory
            }
            current.copy(
                txBytes = current.txBytes + txDelta,
                rxBytes = current.rxBytes + rxDelta,
                queriesCount = current.queriesCount + 1,
                blockedCount = if (action == DnsAction.BLOCKED_TRACKER) {
                    current.blockedCount + 1
                } else {
                    current.blockedCount
                },
                lastLatencyMs = if (latencyMs > 0) latencyMs else current.lastLatencyMs,
                latencyHistory = updatedHistory
            )
        }

        val entry = DnsLogEntry(
            id = logIdGen.getAndIncrement(),
            timestampMs = System.currentTimeMillis(),
            domain = domain,
            action = action,
            latencyMs = latencyMs,
            bytes = txDelta + rxDelta
        )
        _logs.update { current ->
            (listOf(entry) + current).take(MAX_LOGS)
        }
    }

    fun clearLogs() {
        _logs.value = emptyList()
    }
}
