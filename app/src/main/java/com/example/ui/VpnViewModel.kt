package com.example.ui

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import com.example.data.VpnPreferencesRepository
import com.example.model.DnsLogEntry
import com.example.model.InstalledAppInfo
import com.example.model.LatencyStatus
import com.example.model.ServerPingState
import com.example.model.TunnelProtocol
import com.example.model.VpnConnectionState
import com.example.model.VpnProfile
import com.example.model.VpnSettings
import com.example.model.VpnTelemetry
import com.example.vpn.LatencyProbe
import com.example.vpn.LomaVpnService
import com.example.vpn.VpnRuntimeBus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.util.UUID

data class VpnUiState(
    val settings: VpnSettings = VpnSettings(),
    val profiles: List<VpnProfile> = emptyList(),
    val selectedProfile: VpnProfile? = null,
    val telemetry: VpnTelemetry = VpnTelemetry(),
    val logs: List<DnsLogEntry> = emptyList(),
    val pingStates: Map<String, ServerPingState> = emptyMap(),
    val installedApps: List<InstalledAppInfo> = emptyList(),
    val isTestingAll: Boolean = false,
    val elapsedSeconds: Long = 0L,
    val feedbackMessage: String? = null
)

class VpnViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = VpnPreferencesRepository(application.applicationContext)

    private val pingStates = MutableStateFlow<Map<String, ServerPingState>>(emptyMap())
    private val isTestingAll = MutableStateFlow(false)
    private val installedApps = MutableStateFlow<List<InstalledAppInfo>>(emptyList())
    private val elapsedSeconds = MutableStateFlow(0L)
    private val feedbackMessage = MutableStateFlow<String?>(null)

    private val baseFlow = combine(
        repository.settingsFlow,
        repository.allProfilesFlow,
        VpnRuntimeBus.telemetry,
        VpnRuntimeBus.logs
    ) { settings, profiles, telemetry, logs ->
        Quadruple(settings, profiles, telemetry, logs)
    }

    private val auxFlow = combine(
        pingStates,
        isTestingAll,
        installedApps,
        elapsedSeconds,
        feedbackMessage
    ) { pings, testing, apps, elapsed, feedback ->
        AuxState(pings, testing, apps, elapsed, feedback)
    }

    val uiState: StateFlow<VpnUiState> = combine(baseFlow, auxFlow) { base, aux ->
        val selected = base.profiles.firstOrNull { it.id == base.settings.selectedProfileId }
            ?: base.profiles.firstOrNull()
        VpnUiState(
            settings = base.settings,
            profiles = base.profiles,
            selectedProfile = selected,
            telemetry = base.telemetry,
            logs = base.logs,
            pingStates = aux.pings,
            installedApps = aux.apps,
            isTestingAll = aux.testing,
            elapsedSeconds = aux.elapsed,
            feedbackMessage = aux.feedback
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = VpnUiState()
    )

    init {
        startConnectionTimer()
        loadInstalledApps()
    }

    private fun startConnectionTimer() {
        viewModelScope.launch {
            while (true) {
                val telemetry = VpnRuntimeBus.telemetry.value
                elapsedSeconds.value = if (
                    telemetry.state == VpnConnectionState.CONNECTED &&
                    telemetry.connectedSinceMs > 0L
                ) {
                    ((System.currentTimeMillis() - telemetry.connectedSinceMs) / 1000L).coerceAtLeast(0L)
                } else {
                    0L
                }
                delay(1000L)
            }
        }
    }

    private fun loadInstalledApps() {
        viewModelScope.launch {
            val apps = withContext(Dispatchers.IO) {
                val context = getApplication<Application>()
                val pm = context.packageManager
                val intent = Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_LAUNCHER)
                }
                val resolveInfos = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
                resolveInfos
                    .mapNotNull { info ->
                        val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                        if (pkg == context.packageName) return@mapNotNull null
                        val label = info.loadLabel(pm)?.toString()?.trim().orEmpty().ifEmpty { pkg }
                        InstalledAppInfo(packageName = pkg, label = label)
                    }
                    .distinctBy { it.packageName }
                    .sortedBy { it.label.lowercase() }
            }
            installedApps.value = apps
        }
    }

    fun startVpnConnection() {
        LomaVpnService.startConnect(getApplication())
    }

    fun stopVpnConnection() {
        LomaVpnService.startDisconnect(getApplication())
    }

    fun selectProfile(profileId: String) {
        viewModelScope.launch {
            repository.setSelectedProfile(profileId)
            if (VpnRuntimeBus.telemetry.value.state == VpnConnectionState.CONNECTED) {
                LomaVpnService.refreshConfig(getApplication())
            }
        }
    }

    fun setProtocolMode(protocol: TunnelProtocol) {
        viewModelScope.launch {
            repository.setProtocolMode(protocol)
            if (VpnRuntimeBus.telemetry.value.state == VpnConnectionState.CONNECTED) {
                LomaVpnService.refreshConfig(getApplication())
            }
        }
    }

    fun setAdBlockEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.setAdBlockEnabled(enabled)
            if (VpnRuntimeBus.telemetry.value.state == VpnConnectionState.CONNECTED) {
                LomaVpnService.refreshConfig(getApplication())
            }
        }
    }

    fun setMtuOverride(mtu: Int) {
        viewModelScope.launch {
            repository.setMtuOverride(mtu)
            if (VpnRuntimeBus.telemetry.value.state == VpnConnectionState.CONNECTED) {
                LomaVpnService.refreshConfig(getApplication())
            }
        }
    }

    fun setDarkTheme(dark: Boolean) {
        viewModelScope.launch {
            repository.setDarkTheme(dark)
        }
    }

    fun toggleExcludedApp(packageName: String) {
        viewModelScope.launch {
            repository.toggleExcludedApp(packageName)
            if (VpnRuntimeBus.telemetry.value.state == VpnConnectionState.CONNECTED) {
                LomaVpnService.refreshConfig(getApplication())
            }
        }
    }

    fun addCustomBlockedDomain(domain: String) {
        viewModelScope.launch {
            val cleaned = domain.trim().lowercase()
            if (!cleaned.contains('.')) {
                feedbackMessage.value = "กรุณากรอกชื่อโดเมนให้ถูกต้อง เช่น ads.example.com"
                return@launch
            }
            repository.addCustomBlockedDomain(cleaned)
            if (VpnRuntimeBus.telemetry.value.state == VpnConnectionState.CONNECTED) {
                LomaVpnService.refreshConfig(getApplication())
            }
            feedbackMessage.value = "เพิ่ม $cleaned เข้ารายการบล็อกแล้ว"
        }
    }

    fun removeCustomBlockedDomain(domain: String) {
        viewModelScope.launch {
            repository.removeCustomBlockedDomain(domain)
            if (VpnRuntimeBus.telemetry.value.state == VpnConnectionState.CONNECTED) {
                LomaVpnService.refreshConfig(getApplication())
            }
        }
    }

    fun addCustomProfile(
        name: String,
        region: String,
        primaryDns: String,
        secondaryDns: String,
        portText: String,
        dohUrl: String
    ) {
        val cleanName = name.trim()
        val cleanDns = primaryDns.trim()
        if (cleanName.isEmpty() || cleanDns.isEmpty()) {
            feedbackMessage.value = "กรุณาระบุชื่อโปรไฟล์และ IP เซิร์ฟเวอร์"
            return
        }
        val port = portText.toIntOrNull()?.takeIf { it in 1..65535 } ?: 53
        val cleanDoh = dohUrl.trim().takeIf { it.startsWith("https://") }
        val profile = VpnProfile(
            id = "custom_${UUID.randomUUID().toString().take(8)}",
            name = cleanName,
            regionLabel = region.trim().ifEmpty { "โปรไฟล์กำหนดเอง" },
            protocolLabel = if (cleanDoh != null) "Custom DoH" else "Custom UDP",
            primaryDns = cleanDns,
            secondaryDns = secondaryDns.trim(),
            dnsPort = port,
            dohUrl = cleanDoh,
            mtu = 1500,
            isBuiltIn = false,
            blocksAds = false,
            description = "โหนดเชื่อมต่อที่ผู้ใช้กำหนดเอง"
        )
        viewModelScope.launch {
            repository.saveCustomProfile(profile)
            repository.setSelectedProfile(profile.id)
            feedbackMessage.value = "บันทึกโปรไฟล์ ${profile.name} แล้ว"
            testSingleLatency(profile)
        }
    }

    fun importConfig(rawInput: String) {
        val result = repository.parseImportedProfile(rawInput)
        result.onSuccess { profile ->
            viewModelScope.launch {
                repository.saveCustomProfile(profile)
                repository.setSelectedProfile(profile.id)
                feedbackMessage.value = "นำเข้าโปรไฟล์ ${profile.name} สำเร็จ"
                testSingleLatency(profile)
            }
        }.onFailure { err ->
            feedbackMessage.value = err.message ?: "ไม่สามารถนำเข้า Config ได้"
        }
    }

    fun deleteCustomProfile(profileId: String) {
        viewModelScope.launch {
            repository.deleteCustomProfile(profileId)
            feedbackMessage.value = "ลบโปรไฟล์แล้ว"
        }
    }

    fun exportProfileConfig(profile: VpnProfile): String {
        return repository.exportProfileUri(profile)
    }

    fun testSingleLatency(profile: VpnProfile) {
        viewModelScope.launch {
            val protocol = uiState.value.settings.protocolMode
            pingStates.update { it + (profile.id to ServerPingState(LatencyStatus.TESTING)) }
            val ms = LatencyProbe.measureProfileLatencyMs(profile, protocol)
            pingStates.update {
                it + (
                    profile.id to if (ms != null) {
                        ServerPingState(LatencyStatus.MEASURED, ms)
                    } else {
                        ServerPingState(LatencyStatus.UNREACHABLE, null)
                    }
                    )
            }
        }
    }

    fun testAllLatencies() {
        val profiles = uiState.value.profiles
        if (profiles.isEmpty() || isTestingAll.value) return

        viewModelScope.launch {
            isTestingAll.value = true
            val protocol = uiState.value.settings.protocolMode
            pingStates.update { current ->
                current + profiles.associate { it.id to ServerPingState(LatencyStatus.TESTING) }
            }

            coroutineScope {
                profiles.map { profile ->
                    async {
                        val ms = LatencyProbe.measureProfileLatencyMs(profile, protocol)
                        pingStates.update {
                            it + (
                                profile.id to if (ms != null) {
                                    ServerPingState(LatencyStatus.MEASURED, ms)
                                } else {
                                    ServerPingState(LatencyStatus.UNREACHABLE, null)
                                }
                                )
                        }
                    }
                }.awaitAll()
            }
            isTestingAll.value = false
        }
    }

    fun clearLogs() {
        VpnRuntimeBus.clearLogs()
    }

    fun showFeedback(message: String) {
        feedbackMessage.value = message
    }

    fun clearFeedback() {
        feedbackMessage.value = null
    }

    private data class Quadruple<A, B, C, D>(
        val settings: A,
        val profiles: B,
        val telemetry: C,
        val logs: D
    )

    private data class AuxState(
        val pings: Map<String, ServerPingState>,
        val testing: Boolean,
        val apps: List<InstalledAppInfo>,
        val elapsed: Long,
        val feedback: String?
    )
}
