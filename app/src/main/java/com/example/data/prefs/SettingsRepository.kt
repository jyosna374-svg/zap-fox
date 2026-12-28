package com.example.data.prefs

import android.content.Context
import android.os.Build
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.ui.theme.ShonenCompanion
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.security.SecureRandom

private val Context.beamSettingsStore: DataStore<Preferences> by preferencesDataStore(name = "beambridge_settings")

data class AppSettings(
    val deviceName: String = defaultDeviceName(),
    val serverPort: Int = 8765,
    val sessionPin: String = "482910",
    val autoAcceptTrusted: Boolean = true,
    val clipboardAutoSync: Boolean = true,
    val clipboardValidityHours: Int = 24,
    val chunkSizeMb: Int = 0,
    val parallelStreams: Int = 12,
    val activeCompanion: ShonenCompanion = ShonenCompanion.SHINOBI,
    val themeMode: ThemeMode = ThemeMode.LIGHT, // Bright Daylight Aurora default!
    val shakeToSendEnabled: Boolean = true,
    val soundHapticsEnabled: Boolean = true,
    val pcIdleTimeoutMinutes: Int = 15, // 15-min default activity-aware idle auto-lock (0 = Off)
    val pcRotatePortOnSession: Boolean = true, // Rotate dynamic port + PIN every disconnect/start
    val ftpPort: Int = 2121,
    val ftpIdleTimeoutMinutes: Int = 15, // 15-min default activity-aware idle auto-stop (0 = Off)
    val ftpAnonymous: Boolean = true,
    val ftpUsername: String = "zapfox",
    val ftpPassword: String = "",
    val ftpReadOnly: Boolean = false,
    val ftpTreeUri: String = "",
    val ftpFolderLabel: String = "ZapFox FTP Folder",
    val ftpBookmarksJson: String = "[]",
    val vaultBiometricLockEnabled: Boolean = true,
    val appBiometricLockEnabled: Boolean = false,
    val batterySaverAutoStopEnabled: Boolean = true,
    val otpAutoClearEnabled: Boolean = true,
    val autoCleanupEnabled: Boolean = true,
    val customRelayUrl: String = "",
    val customRelayToken: String = "",
    val sharedRelayLinksJson: String = "[]"
) {
    val chunkSizeBytes: Int get() = if (chunkSizeMb <= 0) 0 else chunkSizeMb.coerceIn(4, 64) * 1_048_576
    val clipboardValidityMs: Long get() = if (clipboardValidityHours <= 0) 0L else clipboardValidityHours * 3_600_000L

    companion object {
        fun defaultDeviceName(): String {
            val model = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android"
            val manufacturer = Build.MANUFACTURER?.takeIf { it.isNotBlank() } ?: ""
            return if (manufacturer.isNotBlank() && !model.startsWith(manufacturer, ignoreCase = true)) {
                "${manufacturer.replaceFirstChar { it.uppercase() }} $model"
            } else {
                model
            }.take(24)
        }
    }
}

class SettingsRepository(private val context: Context) {

    private object Keys {
        val DEVICE_NAME = stringPreferencesKey("device_name")
        val SERVER_PORT = intPreferencesKey("server_port")
        val SESSION_PIN = stringPreferencesKey("session_pin")
        val AUTO_ACCEPT_TRUSTED = booleanPreferencesKey("auto_accept_trusted")
        val CLIPBOARD_AUTO_SYNC = booleanPreferencesKey("clipboard_auto_sync")
        val CLIPBOARD_VALIDITY_HOURS = intPreferencesKey("clipboard_validity_hours")
        val CHUNK_SIZE_MB = intPreferencesKey("chunk_size_mb")
        val PARALLEL_STREAMS = intPreferencesKey("parallel_streams")
        val ACTIVE_COMPANION = stringPreferencesKey("active_companion")
        val THEME_MODE = stringPreferencesKey("theme_mode_v2")
        val SHAKE_TO_SEND = booleanPreferencesKey("shake_to_send")
        val SOUND_HAPTICS = booleanPreferencesKey("sound_haptics")
        val PC_IDLE_TIMEOUT_MIN = intPreferencesKey("pc_idle_timeout_min")
        val PC_ROTATE_PORT = booleanPreferencesKey("pc_rotate_port")
        val FTP_PORT = intPreferencesKey("ftp_port")
        val FTP_IDLE_TIMEOUT_MIN = intPreferencesKey("ftp_idle_timeout_min")
        val FTP_ANONYMOUS = booleanPreferencesKey("ftp_anonymous")
        val FTP_USERNAME = stringPreferencesKey("ftp_username")
        val FTP_PASSWORD = stringPreferencesKey("ftp_password")
        val FTP_READ_ONLY = booleanPreferencesKey("ftp_read_only")
        val FTP_TREE_URI = stringPreferencesKey("ftp_tree_uri")
        val FTP_FOLDER_LABEL = stringPreferencesKey("ftp_folder_label")
        val FTP_BOOKMARKS_JSON = stringPreferencesKey("ftp_bookmarks_json")
        val VAULT_BIOMETRIC_LOCK = booleanPreferencesKey("vault_biometric_lock")
        val APP_BIOMETRIC_LOCK = booleanPreferencesKey("app_biometric_lock")
        val BATTERY_SAVER_AUTO_STOP = booleanPreferencesKey("battery_saver_auto_stop")
        val OTP_AUTO_CLEAR = booleanPreferencesKey("otp_auto_clear_enabled")
        val AUTO_CLEANUP_ENABLED = booleanPreferencesKey("auto_cleanup_enabled")
        val CUSTOM_RELAY_URL = stringPreferencesKey("custom_relay_url")
        val CUSTOM_RELAY_TOKEN = stringPreferencesKey("custom_relay_token")
        val SHARED_LINKS_JSON = stringPreferencesKey("shared_relay_links_json")
    }

    private val secureRandom = SecureRandom()

    val settingsFlow: Flow<AppSettings> = context.beamSettingsStore.data.map { prefs ->
        val savedPin = prefs[Keys.SESSION_PIN]
        AppSettings(
            deviceName = prefs[Keys.DEVICE_NAME] ?: AppSettings.defaultDeviceName(),
            serverPort = (prefs[Keys.SERVER_PORT] ?: 8765).coerceIn(1024, 65535),
            sessionPin = savedPin ?: generatePin(),
            autoAcceptTrusted = prefs[Keys.AUTO_ACCEPT_TRUSTED] ?: true,
            clipboardAutoSync = prefs[Keys.CLIPBOARD_AUTO_SYNC] ?: true,
            clipboardValidityHours = prefs[Keys.CLIPBOARD_VALIDITY_HOURS] ?: 24,
            chunkSizeMb = (prefs[Keys.CHUNK_SIZE_MB] ?: 0).let { saved ->
                if (saved in listOf(0, 8, 16, 32, 64)) saved else 0
            },
            parallelStreams = (prefs[Keys.PARALLEL_STREAMS] ?: 12).coerceIn(1, 12),
            activeCompanion = ShonenCompanion.fromId(prefs[Keys.ACTIVE_COMPANION]),
            themeMode = runCatching {
                ThemeMode.valueOf(prefs[Keys.THEME_MODE] ?: ThemeMode.LIGHT.name)
            }.getOrDefault(ThemeMode.LIGHT),
            shakeToSendEnabled = prefs[Keys.SHAKE_TO_SEND] ?: true,
            soundHapticsEnabled = prefs[Keys.SOUND_HAPTICS] ?: true,
            pcIdleTimeoutMinutes = (prefs[Keys.PC_IDLE_TIMEOUT_MIN] ?: 15).let {
                if (it in listOf(0, 5, 15, 30)) it else 15
            },
            pcRotatePortOnSession = prefs[Keys.PC_ROTATE_PORT] ?: true,
            ftpPort = (prefs[Keys.FTP_PORT] ?: 2121).coerceIn(1024, 65535),
            ftpIdleTimeoutMinutes = (prefs[Keys.FTP_IDLE_TIMEOUT_MIN] ?: 15).let {
                if (it in listOf(0, 5, 15, 30)) it else 15
            },
            ftpAnonymous = prefs[Keys.FTP_ANONYMOUS] ?: true,
            ftpUsername = prefs[Keys.FTP_USERNAME]?.takeIf { it.isNotBlank() } ?: "zapfox",
            ftpPassword = prefs[Keys.FTP_PASSWORD] ?: "",
            ftpReadOnly = prefs[Keys.FTP_READ_ONLY] ?: false,
            ftpTreeUri = prefs[Keys.FTP_TREE_URI] ?: "",
            ftpFolderLabel = prefs[Keys.FTP_FOLDER_LABEL]?.takeIf { it.isNotBlank() } ?: "ZapFox FTP Folder",
            ftpBookmarksJson = prefs[Keys.FTP_BOOKMARKS_JSON]?.takeIf { it.isNotBlank() } ?: "[]",
            vaultBiometricLockEnabled = prefs[Keys.VAULT_BIOMETRIC_LOCK] ?: true,
            appBiometricLockEnabled = prefs[Keys.APP_BIOMETRIC_LOCK] ?: false,
            batterySaverAutoStopEnabled = prefs[Keys.BATTERY_SAVER_AUTO_STOP] ?: true,
            otpAutoClearEnabled = prefs[Keys.OTP_AUTO_CLEAR] ?: true,
            autoCleanupEnabled = prefs[Keys.AUTO_CLEANUP_ENABLED] ?: true,
            customRelayUrl = prefs[Keys.CUSTOM_RELAY_URL]?.trim().orEmpty(),
            customRelayToken = prefs[Keys.CUSTOM_RELAY_TOKEN]?.trim().orEmpty(),
            sharedRelayLinksJson = prefs[Keys.SHARED_LINKS_JSON]?.takeIf { it.isNotBlank() } ?: "[]"
        )
    }

    suspend fun ensureSessionPinInitialized(): String {
        val current = context.beamSettingsStore.data.first()[Keys.SESSION_PIN]
        if (!current.isNullOrBlank()) return current
        val fresh = generatePin()
        context.beamSettingsStore.edit { it[Keys.SESSION_PIN] = fresh }
        return fresh
    }

    suspend fun rotateSessionPin(): String {
        val fresh = generatePin()
        context.beamSettingsStore.edit { it[Keys.SESSION_PIN] = fresh }
        return fresh
    }

    suspend fun updateDeviceName(name: String) {
        val clean = name.trim().take(32).ifBlank { AppSettings.defaultDeviceName() }
        context.beamSettingsStore.edit { it[Keys.DEVICE_NAME] = clean }
    }

    suspend fun updateServerPort(port: Int) {
        context.beamSettingsStore.edit { it[Keys.SERVER_PORT] = port.coerceIn(1024, 65535) }
    }

    suspend fun setClipboardAutoSync(enabled: Boolean) {
        context.beamSettingsStore.edit { it[Keys.CLIPBOARD_AUTO_SYNC] = enabled }
    }

    suspend fun setClipboardValidityHours(hours: Int) {
        val valid = if (hours in listOf(0, 1, 24, 168)) hours else 24
        context.beamSettingsStore.edit { it[Keys.CLIPBOARD_VALIDITY_HOURS] = valid }
    }

    suspend fun setChunkSizeMb(mb: Int) {
        val valid = if (mb in listOf(0, 8, 16, 32, 64)) mb else 0
        context.beamSettingsStore.edit { it[Keys.CHUNK_SIZE_MB] = valid }
    }

    suspend fun setParallelStreams(lanes: Int) {
        context.beamSettingsStore.edit { it[Keys.PARALLEL_STREAMS] = lanes.coerceIn(1, 12) }
    }

    suspend fun setPcIdleTimeoutMinutes(minutes: Int) {
        val valid = if (minutes in listOf(0, 5, 15, 30)) minutes else 15
        context.beamSettingsStore.edit { it[Keys.PC_IDLE_TIMEOUT_MIN] = valid }
    }

    suspend fun setPcRotatePortOnSession(enabled: Boolean) {
        context.beamSettingsStore.edit { it[Keys.PC_ROTATE_PORT] = enabled }
    }

    suspend fun setAutoAcceptTrusted(enabled: Boolean) {
        context.beamSettingsStore.edit { it[Keys.AUTO_ACCEPT_TRUSTED] = enabled }
    }

    suspend fun setActiveCompanion(companion: ShonenCompanion) {
        context.beamSettingsStore.edit { it[Keys.ACTIVE_COMPANION] = companion.id }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.beamSettingsStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setShakeToSendEnabled(enabled: Boolean) {
        context.beamSettingsStore.edit { it[Keys.SHAKE_TO_SEND] = enabled }
    }

    suspend fun setSoundHapticsEnabled(enabled: Boolean) {
        context.beamSettingsStore.edit { it[Keys.SOUND_HAPTICS] = enabled }
    }

    suspend fun setVaultBiometricLockEnabled(enabled: Boolean) {
        context.beamSettingsStore.edit { it[Keys.VAULT_BIOMETRIC_LOCK] = enabled }
    }

    suspend fun setAppBiometricLockEnabled(enabled: Boolean) {
        context.beamSettingsStore.edit { it[Keys.APP_BIOMETRIC_LOCK] = enabled }
    }

    suspend fun setFtpIdleTimeoutMinutes(minutes: Int) {
        val valid = if (minutes in listOf(0, 5, 15, 30)) minutes else 15
        context.beamSettingsStore.edit { it[Keys.FTP_IDLE_TIMEOUT_MIN] = valid }
    }

    suspend fun setBatterySaverAutoStopEnabled(enabled: Boolean) {
        context.beamSettingsStore.edit { it[Keys.BATTERY_SAVER_AUTO_STOP] = enabled }
    }

    suspend fun setOtpAutoClearEnabled(enabled: Boolean) {
        context.beamSettingsStore.edit { it[Keys.OTP_AUTO_CLEAR] = enabled }
    }

    suspend fun setAutoCleanupEnabled(enabled: Boolean) {
        context.beamSettingsStore.edit { it[Keys.AUTO_CLEANUP_ENABLED] = enabled }
    }

    suspend fun updateFtpConfig(
        port: Int? = null,
        anonymous: Boolean? = null,
        username: String? = null,
        password: String? = null,
        readOnly: Boolean? = null
    ) {
        context.beamSettingsStore.edit { prefs ->
            port?.let { prefs[Keys.FTP_PORT] = it.coerceIn(1024, 65535) }
            anonymous?.let { prefs[Keys.FTP_ANONYMOUS] = it }
            username?.let { prefs[Keys.FTP_USERNAME] = it.trim().take(32).ifBlank { "zapfox" } }
            password?.let { prefs[Keys.FTP_PASSWORD] = it.take(64) }
            readOnly?.let { prefs[Keys.FTP_READ_ONLY] = it }
        }
    }

    suspend fun updateFtpFolder(treeUri: String, label: String) {
        context.beamSettingsStore.edit { prefs ->
            prefs[Keys.FTP_TREE_URI] = treeUri
            prefs[Keys.FTP_FOLDER_LABEL] = label.ifBlank { "ZapFox FTP Folder" }
        }
    }

    suspend fun updateFtpBookmarksJson(json: String) {
        context.beamSettingsStore.edit { prefs ->
            prefs[Keys.FTP_BOOKMARKS_JSON] = json.ifBlank { "[]" }
        }
    }

    suspend fun updateCustomRelayConfig(url: String, token: String) {
        val cleanUrl = url.trim().trimEnd('/')
        val cleanToken = token.trim()
        context.beamSettingsStore.edit { prefs ->
            prefs[Keys.CUSTOM_RELAY_URL] = cleanUrl
            prefs[Keys.CUSTOM_RELAY_TOKEN] = cleanToken
        }
    }

    suspend fun updateSharedLinksJson(json: String) {
        context.beamSettingsStore.edit { prefs ->
            prefs[Keys.SHARED_LINKS_JSON] = json.ifBlank { "[]" }
        }
    }

    suspend fun exportSettingsBackupJson(): String {
        val s = settingsFlow.first()
        val root = org.json.JSONObject().apply {
            put("app", "ZapFox")
            put("schemaVersion", 1)
            put("exportedAtMs", System.currentTimeMillis())
            put("deviceName", s.deviceName)
            put("serverPort", s.serverPort)
            put("autoAcceptTrusted", s.autoAcceptTrusted)
            put("clipboardAutoSync", s.clipboardAutoSync)
            put("clipboardValidityHours", s.clipboardValidityHours)
            put("chunkSizeMb", s.chunkSizeMb)
            put("parallelStreams", s.parallelStreams)
            put("activeCompanion", s.activeCompanion.id)
            put("themeMode", s.themeMode.name)
            put("shakeToSendEnabled", s.shakeToSendEnabled)
            put("soundHapticsEnabled", s.soundHapticsEnabled)
            put("pcIdleTimeoutMinutes", s.pcIdleTimeoutMinutes)
            put("pcRotatePortOnSession", s.pcRotatePortOnSession)
            put("ftpPort", s.ftpPort)
            put("ftpIdleTimeoutMinutes", s.ftpIdleTimeoutMinutes)
            put("ftpAnonymous", s.ftpAnonymous)
            put("ftpUsername", s.ftpUsername)
            put("ftpReadOnly", s.ftpReadOnly)
            put("ftpBookmarksJson", runCatching { org.json.JSONArray(s.ftpBookmarksJson) }.getOrElse { org.json.JSONArray() })
            put("vaultBiometricLockEnabled", s.vaultBiometricLockEnabled)
            put("appBiometricLockEnabled", s.appBiometricLockEnabled)
            put("batterySaverAutoStopEnabled", s.batterySaverAutoStopEnabled)
            put("otpAutoClearEnabled", s.otpAutoClearEnabled)
            put("autoCleanupEnabled", s.autoCleanupEnabled)
            put("customRelayUrl", s.customRelayUrl)
        }
        return root.toString(2)
    }

    suspend fun importSettingsBackupJson(rawJson: String): Result<String> = runCatching {
        val obj = org.json.JSONObject(rawJson)
        if (obj.optString("app").lowercase() != "zapfox") {
            throw IllegalArgumentException("Not a valid ZapFox backup file")
        }
        val importedBookmarks = obj.optJSONArray("ftpBookmarksJson")?.toString()
        context.beamSettingsStore.edit { prefs ->
            obj.optString("deviceName").takeIf { it.isNotBlank() }?.let { prefs[Keys.DEVICE_NAME] = it.trim().take(32) }
            if (obj.has("serverPort")) prefs[Keys.SERVER_PORT] = obj.optInt("serverPort", 8765).coerceIn(1024, 65535)
            if (obj.has("autoAcceptTrusted")) prefs[Keys.AUTO_ACCEPT_TRUSTED] = obj.optBoolean("autoAcceptTrusted", true)
            if (obj.has("clipboardAutoSync")) prefs[Keys.CLIPBOARD_AUTO_SYNC] = obj.optBoolean("clipboardAutoSync", true)
            if (obj.has("clipboardValidityHours")) {
                val h = obj.optInt("clipboardValidityHours", 24)
                prefs[Keys.CLIPBOARD_VALIDITY_HOURS] = if (h in listOf(0, 1, 24, 168)) h else 24
            }
            if (obj.has("chunkSizeMb")) {
                val mb = obj.optInt("chunkSizeMb", 0)
                prefs[Keys.CHUNK_SIZE_MB] = if (mb in listOf(0, 8, 16, 32, 64)) mb else 0
            }
            if (obj.has("parallelStreams")) prefs[Keys.PARALLEL_STREAMS] = obj.optInt("parallelStreams", 12).coerceIn(1, 12)
            obj.optString("activeCompanion").takeIf { it.isNotBlank() }?.let { prefs[Keys.ACTIVE_COMPANION] = ShonenCompanion.fromId(it).id }
            obj.optString("themeMode").takeIf { it.isNotBlank() }?.let { name ->
                runCatching { ThemeMode.valueOf(name) }.getOrNull()?.let { prefs[Keys.THEME_MODE] = it.name }
            }
            if (obj.has("shakeToSendEnabled")) prefs[Keys.SHAKE_TO_SEND] = obj.optBoolean("shakeToSendEnabled", true)
            if (obj.has("soundHapticsEnabled")) prefs[Keys.SOUND_HAPTICS] = obj.optBoolean("soundHapticsEnabled", true)
            if (obj.has("pcIdleTimeoutMinutes")) {
                val m = obj.optInt("pcIdleTimeoutMinutes", 15)
                prefs[Keys.PC_IDLE_TIMEOUT_MIN] = if (m in listOf(0, 5, 15, 30)) m else 15
            }
            if (obj.has("pcRotatePortOnSession")) prefs[Keys.PC_ROTATE_PORT] = obj.optBoolean("pcRotatePortOnSession", true)
            if (obj.has("ftpPort")) prefs[Keys.FTP_PORT] = obj.optInt("ftpPort", 2121).coerceIn(1024, 65535)
            if (obj.has("ftpIdleTimeoutMinutes")) {
                val fm = obj.optInt("ftpIdleTimeoutMinutes", 15)
                prefs[Keys.FTP_IDLE_TIMEOUT_MIN] = if (fm in listOf(0, 5, 15, 30)) fm else 15
            }
            if (obj.has("ftpAnonymous")) prefs[Keys.FTP_ANONYMOUS] = obj.optBoolean("ftpAnonymous", true)
            obj.optString("ftpUsername").takeIf { it.isNotBlank() }?.let { prefs[Keys.FTP_USERNAME] = it.trim().take(32) }
            if (obj.has("ftpReadOnly")) prefs[Keys.FTP_READ_ONLY] = obj.optBoolean("ftpReadOnly", false)
            if (!importedBookmarks.isNullOrBlank()) prefs[Keys.FTP_BOOKMARKS_JSON] = importedBookmarks
            if (obj.has("vaultBiometricLockEnabled")) prefs[Keys.VAULT_BIOMETRIC_LOCK] = obj.optBoolean("vaultBiometricLockEnabled", true)
            if (obj.has("appBiometricLockEnabled")) prefs[Keys.APP_BIOMETRIC_LOCK] = obj.optBoolean("appBiometricLockEnabled", false)
            if (obj.has("batterySaverAutoStopEnabled")) prefs[Keys.BATTERY_SAVER_AUTO_STOP] = obj.optBoolean("batterySaverAutoStopEnabled", true)
            if (obj.has("otpAutoClearEnabled")) prefs[Keys.OTP_AUTO_CLEAR] = obj.optBoolean("otpAutoClearEnabled", true)
            if (obj.has("autoCleanupEnabled")) prefs[Keys.AUTO_CLEANUP_ENABLED] = obj.optBoolean("autoCleanupEnabled", true)
            if (obj.has("customRelayUrl")) {
                val importedUrl = obj.optString("customRelayUrl").trim().trimEnd('/')
                if (importedUrl.isBlank() || com.example.transfer.ZeroLoginInternetRelay.isValidRelayBaseUrl(importedUrl)) {
                    prefs[Keys.CUSTOM_RELAY_URL] = importedUrl
                }
            }
        }
        val bmCount = obj.optJSONArray("ftpBookmarksJson")?.length() ?: 0
        "Imported preferences and $bmCount FTP bookmark(s)"
    }

    private fun generatePin(): String {
        val code = secureRandom.nextInt(900_000) + 100_000
        return code.toString()
    }
}
