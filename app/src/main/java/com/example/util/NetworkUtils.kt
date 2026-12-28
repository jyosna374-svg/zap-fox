package com.example.util

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.security.SecureRandom

data class WifiLinkAdvisor(
    val bandLabel: String = "Local Wi-Fi",
    val linkSpeedMbps: Int = 0,
    val frequencyMhz: Int = 0,
    val isHighSpeed: Boolean = false,
    val isUsbOrEthernet: Boolean = false,
    val tip: String = "Connect on 5 GHz Wi-Fi or USB-C Tethering for up to 10× faster speeds."
) {
    val isSlowBand: Boolean
        get() = !isHighSpeed && !isUsbOrEthernet && (frequencyMhz in 2400..2500 || linkSpeedMbps in 1..199)
}

enum class NetworkLinkKind {
    WIFI_LAN,
    LOCAL_HOTSPOT,
    WIFI_DIRECT,
    USB_TETHER,
    MOBILE_DATA_ONLY,
    OFFLINE
}

data class NetworkLinkState(
    val kind: NetworkLinkKind = NetworkLinkKind.OFFLINE,
    val reachableLanIp: String = "",
    val cellularIp: String = "",
    val label: String = "Offline"
) {
    val isMobileDataOnly: Boolean get() = kind == NetworkLinkKind.MOBILE_DATA_ONLY
    val canDirectLanConnect: Boolean get() = reachableLanIp.isNotBlank() && reachableLanIp != "127.0.0.1"
}

object NetworkUtils {

    private val random = SecureRandom()

    private fun isCellularOrTunnelInterface(nameLower: String): Boolean {
        return nameLower.startsWith("rmnet") ||
            nameLower.startsWith("v4-rmnet") ||
            nameLower.startsWith("ccmni") ||
            nameLower.startsWith("wwan") ||
            nameLower.startsWith("clat") ||
            nameLower.startsWith("pdp") ||
            nameLower.startsWith("seth_lte") ||
            nameLower.startsWith("epdg") ||
            nameLower.startsWith("tun") ||
            nameLower.startsWith("ppp") ||
            nameLower.startsWith("dummy") ||
            nameLower.startsWith("lo")
    }

    private fun isHotspotInterface(nameLower: String, ip: String): Boolean {
        return nameLower.startsWith("ap") ||
            nameLower.startsWith("swlan") ||
            nameLower.startsWith("softap") ||
            nameLower.startsWith("wlan1") ||
            ip.startsWith("192.168.43.") ||
            ip.startsWith("192.168.49.")
    }

    private fun isUsbOrEthInterface(nameLower: String): Boolean {
        return nameLower.startsWith("rndis") ||
            nameLower.startsWith("usb") ||
            nameLower.startsWith("eth")
    }

    private fun isWifiOrP2pInterface(nameLower: String): Boolean {
        return nameLower.startsWith("wlan") || nameLower.startsWith("p2p")
    }

    /**
     * Returns ONLY a peer-reachable local LAN / Hotspot / Wi-Fi Direct / USB IPv4 address.
     * Deliberately excludes cellular CGNAT interfaces (rmnet*, ccmni*, clat*, tun*) so ZapFox
     * never generates an unreachable 10.x.x.x carrier QR link when on 4G/5G Mobile Data.
     */
    fun getLocalIpv4Address(preferHotspot: Boolean = false): String {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            val candidates = mutableListOf<Pair<Int, String>>()
            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback) continue
                val name = iface.name.lowercase()
                if (isCellularOrTunnelInterface(name)) continue
                for (addr in iface.inetAddresses.toList()) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        if (ip.startsWith("127.")) continue
                        val isHotspotIface = isHotspotInterface(name, ip)
                        val isUsbIface = isUsbOrEthInterface(name)
                        val isWifiIface = isWifiOrP2pInterface(name)
                        if (!isHotspotIface && !isUsbIface && !isWifiIface) continue
                        val priority = if (preferHotspot) {
                            when {
                                isHotspotIface -> 0
                                name.startsWith("p2p") -> 1
                                isUsbIface -> 2
                                name.startsWith("wlan") -> 3
                                else -> 4
                            }
                        } else {
                            when {
                                isUsbIface -> 0
                                name.startsWith("wlan") && !isHotspotIface -> 1
                                name.startsWith("p2p") -> 2
                                isHotspotIface -> 3
                                else -> 4
                            }
                        }
                        candidates += priority to ip
                    }
                }
            }
            candidates.minByOrNull { it.first }?.second ?: "127.0.0.1"
        }.getOrDefault("127.0.0.1")
    }

    /**
     * Inspects all active network interfaces & ConnectivityManager transports to cleanly distinguish
     * reachable Wi-Fi / Hotspot / Wi-Fi Direct / USB from Mobile-Data-only (4G/5G CGNAT) or Offline.
     */
    fun getNetworkLinkState(
        context: Context,
        isLocalHotspotActive: Boolean = false,
        isWifiDirectActive: Boolean = false
    ): NetworkLinkState {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            var usbIp = ""
            var hotspotIp = ""
            var p2pIp = ""
            var wifiIp = ""
            var cellIp = ""

            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback) continue
                val name = iface.name.lowercase()
                for (addr in iface.inetAddresses.toList()) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        if (ip.startsWith("127.")) continue
                        when {
                            isCellularOrTunnelInterface(name) -> if (cellIp.isBlank()) cellIp = ip
                            isUsbOrEthInterface(name) -> if (usbIp.isBlank()) usbIp = ip
                            isHotspotInterface(name, ip) -> if (hotspotIp.isBlank()) hotspotIp = ip
                            name.startsWith("p2p") -> if (p2pIp.isBlank()) p2pIp = ip
                            name.startsWith("wlan") -> if (wifiIp.isBlank()) wifiIp = ip
                        }
                    }
                }
            }

            val cm = context.getSystemService(ConnectivityManager::class.java)
            val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
            val hasCellularTransport = caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true || cellIp.isNotBlank()

            when {
                isLocalHotspotActive && hotspotIp.isNotBlank() -> NetworkLinkState(
                    kind = NetworkLinkKind.LOCAL_HOTSPOT,
                    reachableLanIp = hotspotIp,
                    cellularIp = cellIp,
                    label = "Offline Hotspot ($hotspotIp)"
                )
                isWifiDirectActive && (p2pIp.isNotBlank() || hotspotIp.isNotBlank()) -> {
                    val ip = p2pIp.ifBlank { hotspotIp }
                    NetworkLinkState(
                        kind = NetworkLinkKind.WIFI_DIRECT,
                        reachableLanIp = ip,
                        cellularIp = cellIp,
                        label = "Wi-Fi Direct ($ip)"
                    )
                }
                usbIp.isNotBlank() -> NetworkLinkState(
                    kind = NetworkLinkKind.USB_TETHER,
                    reachableLanIp = usbIp,
                    cellularIp = cellIp,
                    label = "USB-C / Wired LAN ($usbIp)"
                )
                wifiIp.isNotBlank() -> NetworkLinkState(
                    kind = NetworkLinkKind.WIFI_LAN,
                    reachableLanIp = wifiIp,
                    cellularIp = cellIp,
                    label = "Wi-Fi ($wifiIp)"
                )
                hotspotIp.isNotBlank() -> NetworkLinkState(
                    kind = NetworkLinkKind.LOCAL_HOTSPOT,
                    reachableLanIp = hotspotIp,
                    cellularIp = cellIp,
                    label = "Hotspot ($hotspotIp)"
                )
                p2pIp.isNotBlank() -> NetworkLinkState(
                    kind = NetworkLinkKind.WIFI_DIRECT,
                    reachableLanIp = p2pIp,
                    cellularIp = cellIp,
                    label = "Wi-Fi Direct ($p2pIp)"
                )
                hasCellularTransport -> NetworkLinkState(
                    kind = NetworkLinkKind.MOBILE_DATA_ONLY,
                    reachableLanIp = "",
                    cellularIp = cellIp,
                    label = "4G/5G Mobile Data Only"
                )
                else -> NetworkLinkState(
                    kind = NetworkLinkKind.OFFLINE,
                    reachableLanIp = "",
                    cellularIp = "",
                    label = "Offline"
                )
            }
        }.getOrDefault(NetworkLinkState())
    }

    /**
     * Picks a fresh, guaranteed-available ephemeral port in 49152..61999 so every new
     * PC Bridge session or Disconnect immediately invalidates old IP:port links.
     */
    fun pickFreshEphemeralPort(avoidPort: Int = 8765): Int {
        repeat(24) {
            val candidate = 49152 + random.nextInt(12848) // 49152..61999
            if (candidate != avoidPort && isPortAvailable(candidate)) {
                return candidate
            }
        }
        return runCatching {
            ServerSocket(0).use { it.localPort }
        }.getOrDefault(if (avoidPort == 8765) 8766 else 8765)
    }

    private fun isPortAvailable(port: Int): Boolean {
        return runCatching {
            ServerSocket().use { ss ->
                ss.reuseAddress = true
                ss.bind(InetSocketAddress(port))
                true
            }
        }.getOrDefault(false)
    }

    /**
     * Inspects live Wi-Fi radio frequency (2.4 / 5 / 6 GHz), link speed (Mbps), or USB/Ethernet
     * so ZapFox can show realistic speed expectations and guide users to 10x faster 5 GHz / USB-C.
     */
    @Suppress("DEPRECATION")
    fun getWifiLinkAdvisor(context: Context): WifiLinkAdvisor {
        return runCatching {
            // 1. Check for USB Tethering / Wired Ethernet interface first (true wired Gigabit!)
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            val hasUsbOrEth = interfaces.any { iface ->
                iface.isUp && !iface.isLoopback &&
                    (iface.name.startsWith("rndis", ignoreCase = true) ||
                        iface.name.startsWith("usb", ignoreCase = true) ||
                        iface.name.startsWith("eth", ignoreCase = true)) &&
                    iface.inetAddresses.toList().any { it is Inet4Address && !it.isLoopbackAddress }
            }
            if (hasUsbOrEth) {
                return@runCatching WifiLinkAdvisor(
                    bandLabel = "USB-C / Wired LAN",
                    linkSpeedMbps = 1000,
                    frequencyMhz = 0,
                    isHighSpeed = true,
                    isUsbOrEthernet = true,
                    tip = "Wired USB-C / Ethernet active — Ultra-Turbo maximum throughput unlocked!"
                )
            }

            // 2. Inspect active Wi-Fi capabilities / WifiInfo
            var wifiInfo: WifiInfo? = null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val cm = context.getSystemService(ConnectivityManager::class.java)
                val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
                if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                    wifiInfo = caps.transportInfo as? WifiInfo
                }
            }
            if (wifiInfo == null) {
                val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                wifiInfo = wm?.connectionInfo
            }

            val freq = wifiInfo?.frequency ?: 0
            val speed = (wifiInfo?.linkSpeed ?: 0).coerceAtLeast(0)

            when {
                freq >= 5925 -> WifiLinkAdvisor(
                    bandLabel = "6 GHz Wi-Fi 6E/7",
                    linkSpeedMbps = speed,
                    frequencyMhz = freq,
                    isHighSpeed = true,
                    tip = "6 GHz Ultra-Wide band active — peak 12-lane Gigabit speed ready!"
                )
                freq >= 4900 -> WifiLinkAdvisor(
                    bandLabel = "5 GHz Wi-Fi",
                    linkSpeedMbps = speed,
                    frequencyMhz = freq,
                    isHighSpeed = true,
                    tip = "5 GHz High-Speed Wi-Fi active — ready for 50–100+ MB/s Ultra-Turbo bursts!"
                )
                freq in 2400..2500 -> WifiLinkAdvisor(
                    bandLabel = "2.4 GHz Wi-Fi",
                    linkSpeedMbps = speed,
                    frequencyMhz = freq,
                    isHighSpeed = false,
                    tip = "2.4 GHz hardware caps speed near 5–8 MB/s. Switch to 5 GHz Wi-Fi, Phone 5 GHz Hotspot, or USB-C Tethering for up to 10× speed!"
                )
                speed > 0 -> WifiLinkAdvisor(
                    bandLabel = "Wi-Fi LAN",
                    linkSpeedMbps = speed,
                    frequencyMhz = freq,
                    isHighSpeed = speed >= 200,
                    tip = if (speed >= 200) "High-speed LAN active — Ultra-Turbo ready!"
                    else "Use 5 GHz Wi-Fi or USB-C Tethering for up to 10× faster transfers."
                )
                else -> WifiLinkAdvisor(
                    bandLabel = "Hotspot / Offline",
                    linkSpeedMbps = 0,
                    frequencyMhz = 0,
                    isHighSpeed = false,
                    tip = "Connect both devices to 5 GHz Wi-Fi or plug in USB-C Tethering for maximum speed."
                )
            }
        }.getOrDefault(WifiLinkAdvisor())
    }

    fun getBatteryPercent(context: Context): Int {
        return runCatching {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            if (level >= 0 && scale > 0) (level * 100) / scale else -1
        }.getOrDefault(-1)
    }
}
