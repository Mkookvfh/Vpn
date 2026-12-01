package com.example.data

import android.content.Context
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.TunnelProtocol
import com.example.model.VpnProfile
import com.example.model.VpnSettings
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.nio.charset.StandardCharsets
import java.util.UUID

private val Context.vpnDataStore: DataStore<Preferences> by preferencesDataStore(name = "loma_vpn_prefs")

class VpnPreferencesRepository(private val context: Context) {

    private object Keys {
        val SELECTED_PROFILE_ID = stringPreferencesKey("selected_profile_id")
        val PROTOCOL_MODE = stringPreferencesKey("protocol_mode")
        val AD_BLOCK_ENABLED = booleanPreferencesKey("ad_block_enabled")
        val MTU_OVERRIDE = intPreferencesKey("mtu_override")
        val DARK_THEME = booleanPreferencesKey("dark_theme")
        val EXCLUDED_APPS = stringSetPreferencesKey("excluded_apps")
        val CUSTOM_BLOCKED_DOMAINS = stringSetPreferencesKey("custom_blocked_domains")
        val CUSTOM_PROFILES_JSON = stringPreferencesKey("custom_profiles_json")
    }

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val profileAdapter = moshi.adapter(VpnProfile::class.java)
    private val profileListType = Types.newParameterizedType(List::class.java, VpnProfile::class.java)
    private val profileListAdapter = moshi.adapter<List<VpnProfile>>(profileListType)

    val settingsFlow: Flow<VpnSettings> = context.vpnDataStore.data.map { prefs ->
        val protocolName = prefs[Keys.PROTOCOL_MODE] ?: TunnelProtocol.DOH_ENCRYPTED.name
        val protocol = runCatching { TunnelProtocol.valueOf(protocolName) }
            .getOrDefault(TunnelProtocol.DOH_ENCRYPTED)

        VpnSettings(
            selectedProfileId = prefs[Keys.SELECTED_PROFILE_ID] ?: DefaultProfiles.builtInProfiles.first().id,
            protocolMode = protocol,
            adBlockEnabled = prefs[Keys.AD_BLOCK_ENABLED] ?: true,
            mtuOverride = prefs[Keys.MTU_OVERRIDE] ?: 1500,
            darkTheme = prefs[Keys.DARK_THEME] ?: true,
            excludedApps = prefs[Keys.EXCLUDED_APPS] ?: emptySet(),
            customBlockedDomains = prefs[Keys.CUSTOM_BLOCKED_DOMAINS] ?: emptySet()
        )
    }

    val customProfilesFlow: Flow<List<VpnProfile>> = context.vpnDataStore.data.map { prefs ->
        val json = prefs[Keys.CUSTOM_PROFILES_JSON]
        if (json.isNullOrBlank()) {
            emptyList()
        } else {
            runCatching { profileListAdapter.fromJson(json).orEmpty() }.getOrDefault(emptyList())
        }
    }

    val allProfilesFlow: Flow<List<VpnProfile>> = customProfilesFlow.map { custom ->
        DefaultProfiles.builtInProfiles + custom
    }

    suspend fun getCurrentSettings(): VpnSettings = settingsFlow.first()

    suspend fun getProfileById(id: String): VpnProfile {
        val all = allProfilesFlow.first()
        return all.firstOrNull { it.id == id } ?: DefaultProfiles.builtInProfiles.first()
    }

    suspend fun setSelectedProfile(profileId: String) {
        context.vpnDataStore.edit { it[Keys.SELECTED_PROFILE_ID] = profileId }
    }

    suspend fun setProtocolMode(protocol: TunnelProtocol) {
        context.vpnDataStore.edit { it[Keys.PROTOCOL_MODE] = protocol.name }
    }

    suspend fun setAdBlockEnabled(enabled: Boolean) {
        context.vpnDataStore.edit { it[Keys.AD_BLOCK_ENABLED] = enabled }
    }

    suspend fun setMtuOverride(mtu: Int) {
        context.vpnDataStore.edit { it[Keys.MTU_OVERRIDE] = mtu.coerceIn(1280, 1500) }
    }

    suspend fun setDarkTheme(dark: Boolean) {
        context.vpnDataStore.edit { it[Keys.DARK_THEME] = dark }
    }

    suspend fun toggleExcludedApp(packageName: String) {
        context.vpnDataStore.edit { prefs ->
            val current = prefs[Keys.EXCLUDED_APPS] ?: emptySet()
            prefs[Keys.EXCLUDED_APPS] = if (packageName in current) {
                current - packageName
            } else {
                current + packageName
            }
        }
    }

    suspend fun addCustomBlockedDomain(domain: String) {
        val cleaned = domain.trim().lowercase()
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore('/')
            .trimEnd('.')
        if (cleaned.isBlank() || !cleaned.contains('.')) return

        context.vpnDataStore.edit { prefs ->
            val current = prefs[Keys.CUSTOM_BLOCKED_DOMAINS] ?: emptySet()
            prefs[Keys.CUSTOM_BLOCKED_DOMAINS] = current + cleaned
        }
    }

    suspend fun removeCustomBlockedDomain(domain: String) {
        context.vpnDataStore.edit { prefs ->
            val current = prefs[Keys.CUSTOM_BLOCKED_DOMAINS] ?: emptySet()
            prefs[Keys.CUSTOM_BLOCKED_DOMAINS] = current - domain
        }
    }

    suspend fun saveCustomProfile(profile: VpnProfile) {
        context.vpnDataStore.edit { prefs ->
            val current = prefs[Keys.CUSTOM_PROFILES_JSON]?.let {
                runCatching { profileListAdapter.fromJson(it).orEmpty() }.getOrDefault(emptyList())
            } ?: emptyList()
            val updated = current.filterNot { it.id == profile.id } + profile.copy(isBuiltIn = false)
            prefs[Keys.CUSTOM_PROFILES_JSON] = profileListAdapter.toJson(updated)
        }
    }

    suspend fun deleteCustomProfile(profileId: String) {
        context.vpnDataStore.edit { prefs ->
            val current = prefs[Keys.CUSTOM_PROFILES_JSON]?.let {
                runCatching { profileListAdapter.fromJson(it).orEmpty() }.getOrDefault(emptyList())
            } ?: emptyList()
            val updated = current.filterNot { it.id == profileId }
            prefs[Keys.CUSTOM_PROFILES_JSON] = profileListAdapter.toJson(updated)
            if (prefs[Keys.SELECTED_PROFILE_ID] == profileId) {
                prefs[Keys.SELECTED_PROFILE_ID] = DefaultProfiles.builtInProfiles.first().id
            }
        }
    }

    fun exportProfileUri(profile: VpnProfile): String {
        val json = profileAdapter.toJson(profile.copy(isBuiltIn = false))
        val encoded = Base64.encodeToString(
            json.toByteArray(StandardCharsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP
        )
        return "lomavpn://$encoded"
    }

    fun parseImportedProfile(rawInput: String): Result<VpnProfile> {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("ข้อมูล Config ว่างเปล่า"))
        }

        return runCatching {
            val jsonText = if (trimmed.startsWith("lomavpn://", ignoreCase = true)) {
                val payload = trimmed.substringAfter("://").trim()
                val decodedBytes = Base64.decode(payload, Base64.URL_SAFE or Base64.NO_WRAP)
                String(decodedBytes, StandardCharsets.UTF_8)
            } else {
                trimmed
            }

            val parsed = profileAdapter.fromJson(jsonText)
                ?: throw IllegalArgumentException("รูปแบบ JSON ไม่ถูกต้อง")

            if (parsed.name.isBlank() || parsed.primaryDns.isBlank()) {
                throw IllegalArgumentException("ต้องระบุชื่อโปรไฟล์และ IP เซิร์ฟเวอร์")
            }

            parsed.copy(
                id = "custom_${UUID.randomUUID().toString().take(8)}",
                isBuiltIn = false,
                dnsPort = parsed.dnsPort.takeIf { it in 1..65535 } ?: 53,
                mtu = parsed.mtu.coerceIn(1280, 1500)
            )
        }
    }
}
