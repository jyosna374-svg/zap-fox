package com.example.util

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.camera.core.ImageProxy
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

sealed interface ScannedQrPayload {
    data class BeamBridgePeer(
        val host: String,
        val port: Int,
        val pin: String,
        val deviceName: String,
        val companionId: String = "",
        val hotspotSsid: String = "",
        val hotspotPassphrase: String = ""
    ) : ScannedQrPayload

    data class WifiHotspotOnly(
        val ssid: String,
        val passphrase: String
    ) : ScannedQrPayload

    data class FtpServer(
        val host: String,
        val port: Int = 2121,
        val username: String = "anonymous",
        val password: String = ""
    ) : ScannedQrPayload

    data class InternetRelayLink(
        val url: String,
        val displayLabel: String
    ) : ScannedQrPayload

    data class Unsupported(
        val rawText: String
    ) : ScannedQrPayload
}

object QrCodeEngine {

    private val decodeHints: Map<DecodeHintType, Any> = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        DecodeHintType.TRY_HARDER to true
    )

    fun buildFtpQrUri(
        host: String,
        port: Int,
        username: String = "",
        password: String = ""
    ): String {
        val cleanHost = host.trim()
        val auth = when {
            username.isNotBlank() && password.isNotBlank() ->
                "${Uri.encode(username)}:${Uri.encode(password)}@"
            username.isNotBlank() ->
                "${Uri.encode(username)}@"
            else -> ""
        }
        return "ftp://$auth$cleanHost:$port/"
    }

    fun buildBeamBridgePairUri(
        host: String,
        port: Int,
        pin: String,
        deviceName: String,
        companionId: String = "",
        hotspotSsid: String = "",
        hotspotPassphrase: String = ""
    ): String {
        val builder = Uri.Builder()
            .scheme("zapfox")
            .authority("pair")
            .appendQueryParameter("host", host)
            .appendQueryParameter("port", port.toString())
            .appendQueryParameter("pin", pin)
            .appendQueryParameter("name", deviceName)
        if (companionId.isNotBlank()) {
            builder.appendQueryParameter("hero", companionId)
        }
        if (hotspotSsid.isNotBlank()) {
            builder.appendQueryParameter("ssid", hotspotSsid)
        }
        if (hotspotPassphrase.isNotBlank()) {
            builder.appendQueryParameter("pass", hotspotPassphrase)
        }
        return builder.build().toString()
    }

    fun buildWifiHotspotQr(ssid: String, passphrase: String): String {
        val safeSsid = escapeWifiQrField(ssid)
        val safePass = escapeWifiQrField(passphrase)
        val auth = if (safePass.isBlank()) "nopass" else "WPA"
        return "WIFI:T:$auth;S:$safeSsid;P:$safePass;H:false;;"
    }

    fun encodeQrBitmap(content: String, sizePx: Int = 640): Bitmap? {
        if (content.isBlank() || sizePx <= 0) return null
        return runCatching {
            val hints = mapOf(
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.MARGIN to 2,
                EncodeHintType.CHARACTER_SET to "UTF-8"
            )
            val bitMatrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
            val width = bitMatrix.width
            val height = bitMatrix.height
            val pixels = IntArray(width * height)
            val darkColor = Color.parseColor("#0F172A")
            val lightColor = Color.WHITE
            for (y in 0 until height) {
                val offset = y * width
                for (x in 0 until width) {
                    pixels[offset + x] = if (bitMatrix.get(x, y)) darkColor else lightColor
                }
            }
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
                setPixels(pixels, 0, width, 0, 0, width, height)
            }
        }.getOrNull()
    }

    fun parseQrPayload(raw: String): ScannedQrPayload {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return ScannedQrPayload.Unsupported(raw)

        // 0. FTP Server QR: ftp://[user[:pass]@]host[:port]/
        if (trimmed.startsWith("ftp://", ignoreCase = true)) {
            val uri = runCatching { Uri.parse(trimmed) }.getOrNull()
            val host = uri?.host.orEmpty().trim()
            val port = if (uri != null && uri.port in 1..65535) uri.port else 2121
            if (host.isNotBlank()) {
                val userInfo = uri?.userInfo.orEmpty()
                val (user, pass) = if (userInfo.contains(":")) {
                    val idx = userInfo.indexOf(':')
                    Uri.decode(userInfo.substring(0, idx)) to Uri.decode(userInfo.substring(idx + 1))
                } else if (userInfo.isNotBlank()) {
                    Uri.decode(userInfo) to ""
                } else {
                    "anonymous" to ""
                }
                return ScannedQrPayload.FtpServer(
                    host = host,
                    port = port,
                    username = user.ifBlank { "anonymous" },
                    password = pass
                )
            }
        }

        // 1. Native ZapFox pairing URI: zapfox://pair?host=...&port=...&pin=...&name=...
        if (trimmed.startsWith("zapfox://", ignoreCase = true)) {
            val uri = runCatching { Uri.parse(trimmed) }.getOrNull()
            val host = uri?.getQueryParameter("host").orEmpty().trim()
            val port = uri?.getQueryParameter("port")?.toIntOrNull() ?: 8765
            val pin = uri?.getQueryParameter("pin").orEmpty().trim()
            val name = uri?.getQueryParameter("name").orEmpty().trim().ifBlank { "ZapFox Friend" }
            val hero = uri?.getQueryParameter("hero").orEmpty().trim()
            val ssid = uri?.getQueryParameter("ssid").orEmpty().trim()
            val pass = uri?.getQueryParameter("pass").orEmpty()
            if (host.isNotBlank() && port in 1024..65535) {
                return ScannedQrPayload.BeamBridgePeer(
                    host = host,
                    port = port,
                    pin = pin,
                    deviceName = name,
                    companionId = hero,
                    hotspotSsid = ssid,
                    hotspotPassphrase = pass
                )
            }
        }

        // 2. Local HTTP pairing/invite link OR public HTTPS 4G/5G Internet Relay link
        if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            val uri = runCatching { Uri.parse(trimmed) }.getOrNull()
            val host = uri?.host.orEmpty().trim()
            val port = if (uri != null && uri.port in 1024..65535) uri.port else 8765
            val pin = uri?.getQueryParameter("token").orEmpty().trim()
            if (host.isNotBlank() && isPrivateLanHost(host)) {
                val urlPath = uri?.path.orEmpty()
                if (urlPath == "/files" || urlPath.startsWith("/files/")) {
                    val ftpPort = uri?.getQueryParameter("ftpPort")?.toIntOrNull()?.takeIf { it in 1..65535 } ?: 2121
                    return ScannedQrPayload.FtpServer(
                        host = host,
                        port = ftpPort,
                        username = "anonymous",
                        password = ""
                    )
                }
                return ScannedQrPayload.BeamBridgePeer(
                    host = host,
                    port = port,
                    pin = pin,
                    deviceName = "ZapFox ($host)"
                )
            }
            if (host.isNotBlank() && trimmed.startsWith("https://", ignoreCase = true)) {
                val tail = uri?.lastPathSegment?.takeIf { it.isNotBlank() } ?: host
                return ScannedQrPayload.InternetRelayLink(
                    url = trimmed,
                    displayLabel = tail
                )
            }
        }

        // 3. Standard Wi-Fi Hotspot QR: WIFI:T:WPA;S:MyHotspot;P:secret;;
        if (trimmed.startsWith("WIFI:", ignoreCase = true)) {
            val body = trimmed.substring(5)
            val fields = parseWifiQrFields(body)
            val ssid = fields["S"].orEmpty()
            val pass = fields["P"].orEmpty()
            if (ssid.isNotBlank()) {
                return ScannedQrPayload.WifiHotspotOnly(ssid = ssid, passphrase = pass)
            }
        }

        return ScannedQrPayload.Unsupported(trimmed)
    }

    fun decodeQrFromImageProxy(imageProxy: ImageProxy): String? {
        return try {
            val plane = imageProxy.planes.firstOrNull() ?: return null
            val width = imageProxy.width
            val height = imageProxy.height
            if (width <= 0 || height <= 0) return null

            val buffer = plane.buffer
            val rowStride = plane.rowStride
            val yBytes = ByteArray(width * height)

            if (rowStride == width) {
                buffer.rewind()
                buffer.get(yBytes, 0, minOf(yBytes.size, buffer.remaining()))
            } else {
                val rowData = ByteArray(rowStride)
                buffer.rewind()
                for (row in 0 until height) {
                    val remaining = buffer.remaining()
                    if (remaining <= 0) break
                    val toRead = minOf(rowStride, remaining)
                    buffer.get(rowData, 0, toRead)
                    System.arraycopy(rowData, 0, yBytes, row * width, minOf(width, toRead))
                }
            }

            val source = PlanarYUVLuminanceSource(
                yBytes,
                width,
                height,
                0,
                0,
                width,
                height,
                false
            )
            val bitmap = BinaryBitmap(HybridBinarizer(source))
            val reader = MultiFormatReader().apply { setHints(decodeHints) }
            runCatching { reader.decodeWithState(bitmap).text }.getOrNull()
        } catch (_: Throwable) {
            null
        } finally {
            imageProxy.close()
        }
    }

    private fun escapeWifiQrField(value: String): String {
        val sb = StringBuilder(value.length)
        for (ch in value) {
            if (ch == '\\' || ch == ';' || ch == ',' || ch == ':' || ch == '"') {
                sb.append('\\')
            }
            sb.append(ch)
        }
        return sb.toString()
    }

    private fun parseWifiQrFields(body: String): Map<String, String> {
        val result = mutableMapOf<String, String>()
        var i = 0
        while (i < body.length) {
            val colon = body.indexOf(':', startIndex = i)
            if (colon <= i) break
            val key = body.substring(i, colon).uppercase()
            val valueBuilder = StringBuilder()
            var j = colon + 1
            while (j < body.length) {
                val c = body[j]
                if (c == '\\' && j + 1 < body.length) {
                    valueBuilder.append(body[j + 1])
                    j += 2
                } else if (c == ';') {
                    j++
                    break
                } else {
                    valueBuilder.append(c)
                    j++
                }
            }
            result[key] = valueBuilder.toString()
            i = j
        }
        return result
    }

    private fun isPrivateLanHost(host: String): Boolean {
        return host.startsWith("192.168.") ||
            host.startsWith("10.") ||
            host.startsWith("172.") ||
            host.endsWith(".local")
    }
}
