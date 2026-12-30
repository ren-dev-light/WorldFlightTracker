package com.ren.worldflighttracker.ui.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.ren.worldflighttracker.domain.geo.SolarTerminator
import com.ren.worldflighttracker.domain.model.GeoPoint
import com.ren.worldflighttracker.domain.model.UiLanguage
import java.io.File
import java.net.URL
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.HttpsURLConnection
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sinh
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

enum class EarthMapStyle(val labelJa: String, val labelEn: String) {
    SPACE_CITY_LIGHTS("宇宙夜景＋都市名", "Space Night + Cities"),
    REALTIME_DAY_NIGHT("リアルタイム昼夜＋最新夜景", "Real-Time Day/Night + Night Lights"),
    NEAR_REALTIME_NOAA_NIGHT("最新日次・衛星夜景 (NOAA-21)", "Daily Satellite Night (NOAA-21)"),
    HIGH_RES_SATELLITE("高精細・航空衛星写真", "High-Res Satellite Imagery");

    fun label(lang: UiLanguage): String = if (lang == UiLanguage.EN) labelEn else labelJa
}

/**
 * Watermark-free Web Mercator (EPSG:3857) multi-zoom tile engine:
 * - Purges legacy v1 CARTO cache on startup so zero watermarked tiles ever appear.
 * - Bundled 2048x2048 NASA VIIRS City Lights (earth_city_lights_z3.jpg) + 1024x1024 NASA Blue Marble (earth_day_bluemarble_z3.jpg).
 * - NASA GIBS VIIRS_CityLights_2012 (z = 1..8) & NOAA-21 Gap-Filled Daily Nighttime Radiance (z = 1..8).
 * - Esri ArcGIS World_Imagery high-resolution aerial/satellite photography (z = 2..18, runway/terminal detail!).
 * - Esri ArcGIS Reference/World_Boundaries_and_Places transparent label overlay (z = 2..16, zero API key watermark!).
 */
class EarthNightTileManager(context: Context) {
    private val appContext = context.applicationContext
    private val diskCacheDir = File(appContext.cacheDir, "earth_map_tiles_v2").apply { mkdirs() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val downloadSemaphore = Semaphore(permits = 10)
    private val inFlightKeys: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap())
    private val failedCooldownUntilMs = ConcurrentHashMap<String, Long>()

    // 64 MB memory budget measured in KB (4 bytes per ARGB_8888 pixel)
    private val memoryCache = object : LruCache<String, ImageBitmap>(64 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            ((value.width * value.height * 4) / 1024).coerceAtLeast(1)
    }

    private val _tileGeneration = MutableStateFlow(0)
    val tileGeneration: StateFlow<Int> = _tileGeneration.asStateFlow()

    @Volatile
    var baseNightEarthBitmap: ImageBitmap? = null
        private set

    @Volatile
    private var rawDayPixels512: IntArray? = null
    @Volatile
    private var cachedDayMask: Pair<Long, ImageBitmap>? = null

    init {
        scope.launch {
            runCatching { File(appContext.cacheDir, "earth_map_tiles_v1").deleteRecursively() }
        }

        runCatching {
            appContext.assets.open("earth_city_lights_z3.jpg").use { stream ->
                BitmapFactory.decodeStream(stream)?.asImageBitmap()
            }
        }.getOrNull()?.let { bmp ->
            baseNightEarthBitmap = bmp
        }

        runCatching {
            appContext.assets.open("earth_day_bluemarble_z3.jpg").use { stream ->
                val rawBmp = BitmapFactory.decodeStream(stream)
                if (rawBmp != null) {
                    val scaled = Bitmap.createScaledBitmap(rawBmp, DAY_MASK_SIZE, DAY_MASK_SIZE, true)
                    val pixels = IntArray(DAY_MASK_SIZE * DAY_MASK_SIZE)
                    scaled.getPixels(pixels, 0, DAY_MASK_SIZE, 0, 0, DAY_MASK_SIZE, DAY_MASK_SIZE)
                    rawDayPixels512 = pixels
                    if (scaled !== rawBmp) scaled.recycle()
                    rawBmp.recycle()
                }
            }
        }
    }

    enum class TileLayer(val prefix: String, val maxZoom: Int, val ext: String) {
        NASA_CITY_LIGHTS("nasa_viirs_city", 8, "jpg"),
        NOAA21_DAILY_NIGHT("noaa21_daily_dnb", 8, "png"),
        ESRI_WORLD_IMAGERY("esri_imagery", 18, "jpg"),
        ESRI_PLACE_LABELS("esri_places_ref", 16, "png")
    }

    /**
     * Returns a 512x512 Web Mercator daylight Blue Marble bitmap alpha-feathered along the real-time
     * solar terminator so sunlit continents show Blue Marble while night regions reveal City Lights underneath.
     */
    fun getRealtimeSunlitEarthBitmap(epochMillis: Long, subsolar: GeoPoint): ImageBitmap? {
        val srcPixels = rawDayPixels512 ?: return null
        val minuteBucket = epochMillis / 60_000L
        val existing = cachedDayMask
        if (existing != null && existing.first == minuteBucket) {
            return existing.second
        }

        val size = DAY_MASK_SIZE
        val sinDec = sin(Math.toRadians(subsolar.latitude))
        val cosDec = cos(Math.toRadians(subsolar.latitude))
        val subLonRad = Math.toRadians(subsolar.longitude)

        val cosHourAngle = DoubleArray(size) { x ->
            val lonDeg = ((x + 0.5) / size.toDouble()) * 360.0 - 180.0
            cos(Math.toRadians(lonDeg) - subLonRad)
        }

        val outPixels = IntArray(size * size)
        for (y in 0 until size) {
            val mercY = (y + 0.5) / size.toDouble()
            val latRad = atan(sinh(PI * (1.0 - 2.0 * mercY)))
            val sinLat = sin(latRad)
            val cosLat = cos(latRad)
            val rowOffset = y * size

            for (x in 0 until size) {
                val sinElev = sinLat * sinDec + cosLat * cosDec * cosHourAngle[x]
                // Smooth twilight transition from -7° (sin ≈ -0.122) to +5.5° (sin ≈ +0.096)
                val t = ((sinElev + 0.122) / 0.218).coerceIn(0.0, 1.0)
                val smoothAlpha = (t * t * (3.0 - 2.0 * t) * 255.0).toInt().coerceIn(0, 255)
                val rgb = srcPixels[rowOffset + x] and 0x00FFFFFF
                outPixels[rowOffset + x] = (smoothAlpha shl 24) or rgb
            }
        }

        val maskedBmp = Bitmap.createBitmap(outPixels, size, size, Bitmap.Config.ARGB_8888).asImageBitmap()
        cachedDayMask = minuteBucket to maskedBmp
        return maskedBmp
    }

    fun getOrRequestTile(layer: TileLayer, z: Int, x: Int, y: Int): ImageBitmap? {
        if (z !in 1..layer.maxZoom) return null
        val n = 1 shl z
        val wrappedX = ((x % n) + n) % n
        if (y !in 0 until n) return null

        val key = "${layer.prefix}_${z}_${wrappedX}_$y"
        synchronized(memoryCache) {
            memoryCache.get(key)?.let { return it }
        }

        val nowMs = System.currentTimeMillis()
        val cooldownUntil = failedCooldownUntilMs[key]
        if (cooldownUntil != null && nowMs < cooldownUntil) {
            return null
        }

        if (inFlightKeys.add(key)) {
            scope.launch {
                try {
                    val diskFile = File(diskCacheDir, "$key.${layer.ext}")
                    val hasDiskFile = diskFile.exists() && diskFile.length() > 128L
                    val isFreshDisk = hasDiskFile &&
                        (layer != TileLayer.NOAA21_DAILY_NIGHT ||
                            (System.currentTimeMillis() - diskFile.lastModified()) < 43_200_000L)

                    var decoded: ImageBitmap? = null
                    if (isFreshDisk) {
                        val diskBytes = runCatching { diskFile.readBytes() }.getOrNull()
                        decoded = diskBytes?.takeIf { it.isNotEmpty() }?.let {
                            BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap()
                        }
                        if (decoded == null) {
                            // Self-heal corrupted or captive-portal disk cache entry
                            runCatching { diskFile.delete() }
                        }
                    }

                    if (decoded == null) {
                        val fetchOutcome = downloadSemaphore.withPermit {
                            fetchTileBytes(layer, z, wrappedX, y)
                        }
                        val fetchedBytes = fetchOutcome.first
                        if (fetchedBytes != null && fetchedBytes.isNotEmpty()) {
                            decoded = BitmapFactory.decodeByteArray(fetchedBytes, 0, fetchedBytes.size)?.asImageBitmap()
                            if (decoded != null) {
                                runCatching {
                                    val tmpFile = File(diskCacheDir, "$key.${System.nanoTime()}.tmp")
                                    tmpFile.writeBytes(fetchedBytes)
                                    tmpFile.renameTo(diskFile)
                                }
                            }
                        } else if (hasDiskFile && layer == TileLayer.NOAA21_DAILY_NIGHT) {
                            // Offline fallback: reuse previous day's NOAA-21 tile if network fetch failed
                            val staleBytes = runCatching { diskFile.readBytes() }.getOrNull()
                            decoded = staleBytes?.takeIf { it.isNotEmpty() }?.let {
                                BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap()
                            }
                        }

                        if (decoded == null) {
                            val code = fetchOutcome.second
                            val backoffMs = if (code == 404 || code == 400) 600_000L else 60_000L
                            failedCooldownUntilMs[key] = System.currentTimeMillis() + backoffMs
                        }
                    }

                    if (decoded != null) {
                        failedCooldownUntilMs.remove(key)
                        synchronized(memoryCache) {
                            memoryCache.put(key, decoded)
                        }
                        _tileGeneration.update { it + 1 }
                    }
                } catch (_: Exception) {
                } finally {
                    inFlightKeys.remove(key)
                }
            }
        }
        return null
    }

    fun findBestCachedAncestor(layer: TileLayer, z: Int, x: Int, y: Int): Triple<ImageBitmap, Int, Pair<Int, Int>>? {
        var curZ = z - 1
        var curX = x shr 1
        var curY = y shr 1
        while (curZ >= 2) {
            val n = 1 shl curZ
            val wx = ((curX % n) + n) % n
            val key = "${layer.prefix}_${curZ}_${wx}_$curY"
            val cached = synchronized(memoryCache) { memoryCache.get(key) }
            if (cached != null) {
                return Triple(cached, curZ, wx to curY)
            }
            curZ--
            curX = curX shr 1
            curY = curY shr 1
        }
        return null
    }

    private fun fetchTileBytes(layer: TileLayer, z: Int, x: Int, y: Int): Pair<ByteArray?, Int> {
        val url = when (layer) {
            TileLayer.NASA_CITY_LIGHTS ->
                "https://gibs.earthdata.nasa.gov/wmts/epsg3857/best/VIIRS_CityLights_2012/default/GoogleMapsCompatible_Level8/$z/$y/$x.jpg"
            TileLayer.NOAA21_DAILY_NIGHT ->
                "https://gibs.earthdata.nasa.gov/wmts/epsg3857/best/VIIRS_NOAA21_GapFilled_BRDF_Corrected_DayNightBand_Radiance/default/default/GoogleMapsCompatible_Level8/$z/$y/$x.png"
            TileLayer.ESRI_WORLD_IMAGERY ->
                "https://services.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/$z/$y/$x"
            TileLayer.ESRI_PLACE_LABELS ->
                "https://services.arcgisonline.com/ArcGIS/rest/services/Reference/World_Boundaries_and_Places/MapServer/tile/$z/$y/$x"
        }
        val conn = (URL(url).openConnection() as? HttpsURLConnection) ?: return null to -1
        return try {
            conn.requestMethod = "GET"
            conn.connectTimeout = 6500
            conn.readTimeout = 6500
            conn.setRequestProperty("User-Agent", "WorldFlightTracker/1.0.1 (Android Space Radar)")
            val code = conn.responseCode
            val contentType = conn.contentType.orEmpty().lowercase(java.util.Locale.US)
            if (code in 200..299 && (contentType.isBlank() || contentType.startsWith("image/"))) {
                val bytes = conn.inputStream.use { stream ->
                    val buf = ByteArray(16 * 1024)
                    val out = java.io.ByteArrayOutputStream()
                    var total = 0
                    while (true) {
                        val r = stream.read(buf)
                        if (r < 0) break
                        total += r
                        if (total > MAX_TILE_BYTES) return null to -2
                        out.write(buf, 0, r)
                    }
                    out.toByteArray()
                }
                bytes to code
            } else {
                null to code
            }
        } catch (_: Exception) {
            null to -1
        } finally {
            conn.disconnect()
        }
    }

    fun close() {
        scope.cancel()
    }

    companion object {
        private const val DAY_MASK_SIZE = 512
        private const val MAX_TILE_BYTES = 2 * 1024 * 1024
    }
}
