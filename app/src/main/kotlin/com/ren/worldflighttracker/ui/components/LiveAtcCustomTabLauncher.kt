package com.ren.worldflighttracker.ui.components

import android.content.Context
import android.content.Intent
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.net.toUri
import java.util.Locale
import kotlin.math.roundToInt

/**
 * External browser launcher and strict HTTPS origin validator for `LiveATC.net` feeds.
 *
 * Launches `LiveATC.net` inside a non-fullscreen Side-Sheet (`>= 600.dp` Laptop/Tablet/Foldable)
 * or 50% Bottom Half-Sheet (`< 600.dp` Phone) Chrome Custom Tab so the live radar remains visible.
 */
fun launchSplitLiveAtcCustomTab(
    context: Context,
    url: String,
    windowWidthPx: Int,
    windowHeightPx: Int,
    isWideScreen: Boolean
) {
    if (!isAllowedLiveAtcHttpsUri(url)) return
    launchSplitHttpsSheetInternal(context, url, windowWidthPx, windowHeightPx, isWideScreen)
}

/**
 * Launches an official airline/flight schedule verification page (`FlightAware`) inside a
 * non-fullscreen Side-Sheet (`>= 600.dp`) or 50% Bottom Half-Sheet (`< 600.dp`) Custom Tab.
 */
fun launchSplitScheduleCustomTab(
    context: Context,
    url: String,
    windowWidthPx: Int,
    windowHeightPx: Int,
    isWideScreen: Boolean
) {
    if (!isAllowedScheduleLookupHttpsUri(url)) return
    launchSplitHttpsSheetInternal(context, url, windowWidthPx, windowHeightPx, isWideScreen)
}

private fun launchSplitHttpsSheetInternal(
    context: Context,
    url: String,
    windowWidthPx: Int,
    windowHeightPx: Int,
    isWideScreen: Boolean
) {
    val safeUri = url.toUri()
    runCatching {
        val builder = CustomTabsIntent.Builder()
            .setShowTitle(true)

        if (isWideScreen) {
            val sideSheetWidthPx = (windowWidthPx * 0.38f).roundToInt().coerceAtLeast(360)
            builder
                .setInitialActivityWidthPx(sideSheetWidthPx)
                .setActivitySideSheetBreakpointDp(600)
                .setActivitySideSheetPosition(CustomTabsIntent.ACTIVITY_SIDE_SHEET_POSITION_END)
                .setActivitySideSheetDecorationType(CustomTabsIntent.ACTIVITY_SIDE_SHEET_DECORATION_TYPE_SHADOW)
                .setActivitySideSheetMaximizationEnabled(true)
        } else {
            val halfHeightPx = (windowHeightPx * 0.50f).roundToInt().coerceAtLeast(340)
            builder.setInitialActivityHeightPx(halfHeightPx, CustomTabsIntent.ACTIVITY_HEIGHT_DEFAULT)
        }

        val customTabsIntent = builder.build()
        if (isWideScreen) {
            customTabsIntent.intent.addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
        }
        customTabsIntent.launchUrl(context, safeUri)
    }.onFailure {
        runCatching {
            val fallback = Intent(Intent.ACTION_VIEW, safeUri).apply {
                if (isWideScreen) addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
            }
            context.startActivity(fallback)
        }
    }
}

internal fun isAllowedScheduleLookupHttpsUri(rawUrl: String?): Boolean {
    if (rawUrl.isNullOrBlank()) return false
    val uri = runCatching { rawUrl.toUri() }.getOrNull() ?: return false
    if (uri.scheme?.lowercase(Locale.ROOT) != "https") return false
    val host = uri.host?.lowercase(Locale.ROOT) ?: return false
    return host == "flightaware.com" || host.endsWith(".flightaware.com")
}

/**
 * Strict domain allowlist restricting embedded LiveATC WebView navigation exclusively to
 * HTTPS `liveatc.net` (and subdomains), `cloudflare.com` (passive access gate), and `about:blank`.
 */
internal fun isAllowedLiveAtcHttpsUri(rawUrl: String?): Boolean {
    if (rawUrl.isNullOrBlank()) return false
    val uri = runCatching { rawUrl.toUri() }.getOrNull() ?: return false
    val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
    if (scheme == "about" && rawUrl == "about:blank") return true
    if (scheme != "https") return false
    val host = uri.host?.lowercase(Locale.ROOT) ?: return false
    return host == "liveatc.net" ||
        host.endsWith(".liveatc.net") ||
        host == "cloudflare.com" ||
        host.endsWith(".cloudflare.com")
}
