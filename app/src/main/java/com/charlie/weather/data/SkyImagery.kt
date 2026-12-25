package com.charlie.weather.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset

/**
 * 中央氣象署「雷達整合回波圖-臺灣(鄰近地區)_無地形」（O-A0058-003）。
 * 3600×3600 的 PNG，經緯度等距：東經 118～124 度、北緯 20.5～26.5 度，每 10 分鐘更新。
 * 圖上已有地圖、色標與觀測時間。
 */
object CwaRadarImage {
    const val IMAGE = "Observation/O-A0058-003.png"
    const val META = "Observation/O-A0058-003.json"
    const val WEST = 118.0
    const val EAST = 124.0
    const val SOUTH = 20.5
    const val NORTH = 26.5

    /** 地點在圖的範圍內（四周留一點邊，避免點畫在圖框上）。台灣本島、澎湖、金門、馬祖、綠島、蘭嶼都在內。 */
    fun covers(latitude: Double, longitude: Double): Boolean =
        longitude in (WEST + 0.2)..(EAST - 0.2) && latitude in (SOUTH + 0.2)..(NORTH - 0.2)

    /** 地點在圖上的位置（0～1，左上角為 0,0）。 */
    fun position(latitude: Double, longitude: Double): Pair<Float, Float> =
        ((longitude - WEST) / (EAST - WEST)).toFloat() to ((NORTH - latitude) / (NORTH - SOUTH)).toFloat()

    /** 說明檔裡的觀測時間（台灣時間）。 */
    fun parseTime(json: String): LocalDateTime? = runCatching {
        val text = JSONObject(json).getJSONObject("cwaopendata").getJSONObject("dataset").getString("DateTime")
        OffsetDateTime.parse(text).withOffsetSameInstant(ZoneOffset.ofHours(8)).toLocalDateTime()
    }.getOrNull()
}

/**
 * 中央氣象署「高解析東亞紅外線彩色衛星雲圖」（O-B0032-002，向日葵衛星）。
 * 1200×1200 的 JPG，每 10 分鐘更新；紅外線日夜都看得到雲。
 * 說明檔寫的經緯度範圍（102～155E、0～50N）和圖上的海岸線對不起來，所以不在圖上標地點，
 * 只用大約的範圍判斷地點是否在東亞。
 */
object CwaSatelliteImage {
    const val IMAGE = "Observation/O-B0032-002.jpg"
    const val META = "Observation/O-B0032-002.json"

    fun covers(latitude: Double, longitude: Double): Boolean =
        longitude in 100.0..148.0 && latitude in 2.0..48.0

    fun parseTime(json: String): LocalDateTime? = runCatching {
        val text = JSONObject(json).getJSONObject("cwaopendata").getJSONObject("dataset")
            .getJSONObject("ObsTime").getString("Datetime")
        OffsetDateTime.parse(text).withOffsetSameInstant(ZoneOffset.ofHours(8)).toLocalDateTime()
    }.getOrNull()
}

/**
 * RainViewer 全球雷達回波（台灣以外的地點使用）。
 * 免費版限個人與教育用途、最大縮放 7、只有過去 2 小時（每 10 分鐘一張）、只剩色系 2，
 * 每個 IP 每分鐘 100 次請求，且一定要註明來源並連到 rainviewer.com。
 */
object RainViewer {
    const val FRAMES_URL = "https://api.rainviewer.com/public/weather-maps.json"
    const val MAX_ZOOM = 7
    const val HOME = "https://www.rainviewer.com/"

    /** 動畫用最近幾張（1 小時）；太多會超過每分鐘的請求上限 */
    const val ANIMATION_FRAMES = 7

    data class Frame(val time: Long, val path: String)
    data class Frames(val host: String, val past: List<Frame>)

    fun parseFrames(json: String): Frames? = runCatching {
        val root = JSONObject(json)
        val host = root.getString("host")
        val arr = root.getJSONObject("radar").getJSONArray("past")
        val past = (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Frame(o.getLong("time"), o.getString("path"))
        }.sortedBy { it.time }
        Frames(host, past).takeIf { past.isNotEmpty() }
    }.getOrNull()

    /** 雷達圖磚：256px、色系 2（Universal Blue）、平滑、顯示降雪。 */
    fun tileUrl(host: String, frame: Frame, tile: MapTile): String =
        "$host${frame.path}/256/${tile.zoom}/${tile.x}/${tile.y}/2/1_1.png"

    /** 雷達涵蓋範圍圖磚：有雷達的地方不透明。 */
    fun coverageUrl(host: String, tile: MapTile): String =
        "$host/v2/coverage/0/256/${tile.zoom}/${tile.x}/${tile.y}/0/0_0.png"
}

/**
 * 天氣頁「雷達與衛星」卡片用的圖檔下載與快取（cacheDir/sky）。
 * 檔案以改名方式整個換掉，同一個檔案同時只會有一個下載。
 */
class SkyImageryCache(cacheDir: File) {
    private val dir = File(cacheDir, "sky").apply { mkdirs() }
    private val locks = mutableMapOf<String, Mutex>()

    data class Image(val file: File, val time: LocalDateTime?)

    suspend fun cwaRadar(): Image? = cwaImage(CwaRadarImage.IMAGE, CwaRadarImage.META, CwaRadarImage::parseTime)

    suspend fun cwaSatellite(): Image? = cwaImage(CwaSatelliteImage.IMAGE, CwaSatelliteImage.META, CwaSatelliteImage::parseTime)

    private suspend fun cwaImage(image: String, meta: String, parseTime: (String) -> LocalDateTime?): Image? {
        val time = bytes(meta.replace('/', '_'), "${CwaRepository.BASE_URL}/$meta", CWA_TTL)
            ?.let { parseTime(String(it)) }
        val key = image.replace('/', '_')
        bytes(key, "${CwaRepository.BASE_URL}/$image", CWA_TTL) ?: return null
        return Image(File(dir, key), time)
    }

    suspend fun rainViewerFrames(): RainViewer.Frames? =
        bytes("rainviewer.json", RainViewer.FRAMES_URL, FRAMES_TTL)?.let { RainViewer.parseFrames(String(it)) }

    /** 某一張雷達圖的圖磚；時間不同檔名就不同，所以抓過就不用再抓。 */
    suspend fun rainViewerTile(frames: RainViewer.Frames, frame: RainViewer.Frame, tile: MapTile): ByteArray? =
        bytes("rv_${frame.time}_${tile.zoom}_${tile.x}_${tile.y}.png", RainViewer.tileUrl(frames.host, frame, tile), Long.MAX_VALUE)

    suspend fun rainViewerCoverage(frames: RainViewer.Frames, tile: MapTile): ByteArray? =
        bytes("rvcov_${tile.zoom}_${tile.x}_${tile.y}.png", RainViewer.coverageUrl(frames.host, tile), COVERAGE_TTL)

    /** 舊的 RainViewer 圖磚（超過 3 小時）刪掉，免得快取一直變大。 */
    fun prune() {
        val cutoff = System.currentTimeMillis() - 3 * 60 * 60_000L
        dir.listFiles()?.filter { it.name.startsWith("rv_") && it.lastModified() < cutoff }?.forEach { it.delete() }
    }

    private suspend fun bytes(key: String, url: String, ttl: Long): ByteArray? = withContext(Dispatchers.IO) {
        val lock = synchronized(locks) { locks.getOrPut(key) { Mutex() } }
        lock.withLock {
            val f = File(dir, key)
            if (f.exists() && System.currentTimeMillis() - f.lastModified() < ttl) return@withLock f.readBytes()
            try {
                val data = download(url)
                val tmp = File(dir, "$key.tmp")
                tmp.writeBytes(data)
                if (!tmp.renameTo(f)) {
                    f.writeBytes(data)
                    tmp.delete()
                }
                data
            } catch (e: IOException) {
                f.takeIf { it.exists() }?.readBytes()
            }
        }
    }

    private fun download(url: String): ByteArray {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("User-Agent", "MyWeatherAndroid/1.0 (github.com/charlie5041/weather_android)")
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            return conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }

    private companion object {
        const val CWA_TTL = 10 * 60_000L
        const val FRAMES_TTL = 5 * 60_000L
        const val COVERAGE_TTL = 7L * 24 * 60 * 60_000
    }
}
