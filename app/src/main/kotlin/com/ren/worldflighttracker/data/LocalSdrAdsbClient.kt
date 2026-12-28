package com.ren.worldflighttracker.data

import com.ren.worldflighttracker.domain.model.FlightState
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Locale

/**
 * Client and URL validator for experimental local SDR receivers (`readsb`, `dump1090`, `tar1090`,
 * `PiAware`, `RTL1090`) serving `aircraft.json` over home Wi-Fi/LAN or encrypted VPN (Tailscale).
 *
 * Security invariants:
 * - Rejects non-HTTP(S) schemes (`file://`, `javascript:`, `content://`, etc.).
 * - Allows `https://` for any host (e.g., Tailscale `*.ts.net` or reverse-proxied local servers).
 * - Allows cleartext `http://` strictly for home-LAN mDNS/DNS suffixes permitted by
 *   `res/xml/network_security_config.xml` (`.local`, `.lan`, `.home.arpa`, `localhost`, `127.0.0.1`).
 * - Enforces a short 2.2-second timeout so an offline Raspberry Pi never stalls global flight refreshes.
 */
object LocalSdrAdsbClient {

    private const val DEFAULT_LOCAL_TIMEOUT_MS = 2_200
    private val NUMERIC_IPV4_REGEX = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")

    /**
     * Returns `true` if [rawUrl] is a syntactically valid `https://` URL or a local-hostname
     * `http://` URL permitted by Android's `network_security_config.xml`.
     */
    fun isAllowedLocalSdrUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return false
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return false
        val host = uri.host?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotEmpty() } ?: return false

        return when (scheme) {
            "https" -> true
            "http" -> isPermittedCleartextLocalHost(host)
            else -> false
        }
    }

    /**
     * Detects when a user enters a raw cleartext numeric IP (e.g. `http://192.168.1.50:8080/...`)
     * so the settings dialog can guide them to use their device's `.local` hostname
     * (`http://raspberrypi.local:8080/...`) or `https://` under Android's cleartext policy.
     */
    fun usesBlockedCleartextNumericIp(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return false
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return false
        val host = uri.host?.trim()?.lowercase(Locale.US) ?: return false
        if (scheme != "http") return false
        if (host == "127.0.0.1") return false
        return NUMERIC_IPV4_REGEX.matches(host) || host.contains(':')
    }

    internal fun isPermittedCleartextLocalHost(host: String): Boolean {
        val lower = host.trim().lowercase(Locale.US)
        return lower == "localhost" ||
            lower == "127.0.0.1" ||
            lower == "local" ||
            lower.endsWith(".local") ||
            lower == "lan" ||
            lower.endsWith(".lan") ||
            lower == "home.arpa" ||
            lower.endsWith(".home.arpa")
    }

    /**
     * Fetches and parses a local `dump1090` / `readsb` `aircraft.json` payload.
     * Silently returns `emptyList()` if the receiver is unreachable, powered off, or outside home Wi-Fi.
     */
    fun fetchLocalAircraftStates(
        rawUrl: String,
        timeoutMs: Int = DEFAULT_LOCAL_TIMEOUT_MS,
        httpGetOverride: ((String, Int) -> String?)? = null
    ): List<FlightState> {
        val cleanUrl = rawUrl.trim()
        if (!isAllowedLocalSdrUrl(cleanUrl)) return emptyList()
        val payload = if (httpGetOverride != null) {
            runCatching { httpGetOverride(cleanUrl, timeoutMs) }.getOrNull()
        } else {
            httpGetText(cleanUrl, timeoutMs)
        } ?: return emptyList()
        return FlightDataParser.parseAdsbLolStates(payload)
    }

    private fun httpGetText(urlString: String, timeoutMs: Int): String? {
        val conn = (runCatching { URL(urlString).openConnection() }.getOrNull() as? HttpURLConnection)
            ?: return null
        return try {
            conn.instanceFollowRedirects = false
            conn.requestMethod = "GET"
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.setRequestProperty("User-Agent", "WorldFlightTracker/1.0.0 (Local SDR Client)")
            conn.setRequestProperty("Accept", "application/json")
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader().use { it.readText() }
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }
}
