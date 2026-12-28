package com.example.discovery

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class LocalHotspotState(
    val isActive: Boolean = false,
    val isStarting: Boolean = false,
    val ssid: String = "",
    val passphrase: String = "",
    val joinedSsid: String = "",
    val isJoining: Boolean = false,
    val errorMessage: String? = null
)

class LocalHotspotManager(
    private val context: Context
) {
    private val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val connectivityManager = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var reservation: WifiManager.LocalOnlyHotspotReservation? = null
    private var activeNetworkCallback: ConnectivityManager.NetworkCallback? = null

    private val _state = MutableStateFlow(LocalHotspotState())
    val state: StateFlow<LocalHotspotState> = _state.asStateFlow()

    fun hasHotspotPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.NEARBY_WIFI_DEVICES) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    @SuppressLint("MissingPermission")
    fun startLocalHotspot(
        onStarted: () -> Unit = {},
        onFailed: (String) -> Unit = {}
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            val msg = "Offline Local-Only Hotspot requires Android 8.0 or newer."
            _state.value = _state.value.copy(
                isStarting = false,
                isActive = false,
                errorMessage = msg
            )
            onFailed(msg)
            return
        }
        if (_state.value.isActive || _state.value.isStarting) return

        val mgr = wifiManager
        if (mgr == null) {
            val msg = "Wi-Fi hardware is unavailable on this device."
            _state.value = _state.value.copy(errorMessage = msg)
            onFailed(msg)
            return
        }
        if (!hasHotspotPermission()) {
            val msg = "Grant Nearby Wi-Fi permission to start Offline Hotspot."
            _state.value = _state.value.copy(errorMessage = msg)
            onFailed(msg)
            return
        }

        _state.value = _state.value.copy(isStarting = true, errorMessage = null)

        try {
            mgr.startLocalOnlyHotspot(
                object : WifiManager.LocalOnlyHotspotCallback() {
                    override fun onStarted(res: WifiManager.LocalOnlyHotspotReservation) {
                        reservation = res
                        val (ssid, pass) = extractCredentials(res)
                        _state.value = _state.value.copy(
                            isActive = true,
                            isStarting = false,
                            ssid = ssid,
                            passphrase = pass,
                            errorMessage = null
                        )
                        onStarted()
                    }

                    override fun onStopped() {
                        reservation = null
                        _state.value = _state.value.copy(
                            isActive = false,
                            isStarting = false,
                            ssid = "",
                            passphrase = ""
                        )
                    }

                    override fun onFailed(reason: Int) {
                        reservation = null
                        val message = when (reason) {
                            ERROR_NO_CHANNEL -> "No free Wi-Fi channel available. Turn Wi-Fi on and retry."
                            ERROR_TETHERING_DISALLOWED -> "Hotspot is disabled by device or system policy."
                            ERROR_INCOMPATIBLE_MODE -> "Turn off your regular Mobile Hotspot first, then retry."
                            else -> "Could not start Offline Hotspot (code $reason)."
                        }
                        _state.value = _state.value.copy(
                            isActive = false,
                            isStarting = false,
                            ssid = "",
                            passphrase = "",
                            errorMessage = message
                        )
                        onFailed(message)
                    }
                },
                mainHandler
            )
        } catch (e: SecurityException) {
            _state.value = _state.value.copy(
                isActive = false,
                isStarting = false,
                errorMessage = "Nearby Wi-Fi permission is required to host an Offline Hotspot."
            )
        } catch (e: Exception) {
            _state.value = _state.value.copy(
                isActive = false,
                isStarting = false,
                errorMessage = e.message ?: "Offline Hotspot failed to start."
            )
        }
    }

    fun stopLocalHotspot() {
        runCatching { reservation?.close() }
        reservation = null
        _state.value = _state.value.copy(
            isActive = false,
            isStarting = false,
            ssid = "",
            passphrase = "",
            errorMessage = null
        )
    }

    fun joinHotspot(
        ssid: String,
        passphrase: String,
        onResult: (connected: Boolean, message: String?) -> Unit
    ) {
        if (ssid.isBlank()) {
            onResult(false, "Missing hotspot network name.")
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            onResult(false, "Connect to Wi-Fi \"$ssid\" manually in Settings (Android 10+ required for auto-join).")
            return
        }
        val cm = connectivityManager
        if (cm == null) {
            onResult(false, "Network manager unavailable.")
            return
        }

        disconnectJoinedHotspot()
        _state.value = _state.value.copy(isJoining = true, errorMessage = null)

        val specifierBuilder = WifiNetworkSpecifier.Builder().setSsid(ssid)
        if (passphrase.isNotBlank()) {
            specifierBuilder.setWpa2Passphrase(passphrase)
        }

        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specifierBuilder.build())
            .build()

        var finished = false
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (finished) return
                finished = true
                runCatching { cm.bindProcessToNetwork(network) }
                _state.value = _state.value.copy(
                    isJoining = false,
                    joinedSsid = ssid,
                    errorMessage = null
                )
                mainHandler.post { onResult(true, "Connected to offline hotspot \"$ssid\"") }
            }

            override fun onUnavailable() {
                if (finished) return
                finished = true
                _state.value = _state.value.copy(
                    isJoining = false,
                    joinedSsid = "",
                    errorMessage = "Could not join \"$ssid\"."
                )
                mainHandler.post { onResult(false, "Hotspot join cancelled or \"$ssid\" is out of range.") }
            }

            override fun onLost(network: Network) {
                runCatching { cm.bindProcessToNetwork(null) }
                _state.value = _state.value.copy(joinedSsid = "")
            }
        }

        activeNetworkCallback = callback
        try {
            cm.requestNetwork(request, callback, 20_000)
        } catch (e: Exception) {
            activeNetworkCallback = null
            _state.value = _state.value.copy(
                isJoining = false,
                errorMessage = e.message ?: "Could not request hotspot connection."
            )
            onResult(false, e.message ?: "Could not request hotspot connection.")
        }
    }

    fun disconnectJoinedHotspot() {
        val cm = connectivityManager ?: return
        activeNetworkCallback?.let { cb ->
            runCatching { cm.unregisterNetworkCallback(cb) }
        }
        activeNetworkCallback = null
        runCatching { cm.bindProcessToNetwork(null) }
        _state.value = _state.value.copy(isJoining = false, joinedSsid = "")
    }

    @Suppress("DEPRECATION")
    private fun extractCredentials(res: WifiManager.LocalOnlyHotspotReservation): Pair<String, String> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val softAp = res.softApConfiguration
            val rawSsid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                softAp.wifiSsid?.toString().orEmpty()
            } else {
                softAp.ssid.orEmpty()
            }
            val cleanSsid = rawSsid.trim('"')
            val pass = softAp.passphrase.orEmpty()
            return cleanSsid to pass
        }
        val cfg = res.wifiConfiguration
        val ssid = cfg?.SSID.orEmpty().trim('"')
        val pass = cfg?.preSharedKey.orEmpty().trim('"')
        return ssid to pass
    }
}
