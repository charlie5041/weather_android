package com.charlie.weather.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.util.zip.GZIPInputStream

/** 路況：只分三級；沒有資料的路段不畫（不當成順暢） */
enum class TrafficLevel { FREE, SLOW, JAM }

data class TrafficSegment(
    val points: List<LatLon>,
    val level: TrafficLevel,
    /** 目前的平均車速；沒有資料時為 null */
    val speedKmh: Double? = null,
)

/** 一個路段的即時狀況 */
data class LiveSection(val level: TrafficLevel, val speedKmh: Double? = null, val linkIds: List<String> = emptyList(), val expressway: Boolean = false)

/** 一個道路連結上的偵測器：最滿車道的佔用率（%）、這一分鐘通過的車數，以及有量到車速的車數與它們的「車數 ÷ 車速」總和 */
data class Detector(val occupancy: Double, val vehicles: Int, val timed: Int = 0, val hoursPerKm: Double = 0.0)

/** 路線上車多或壅塞的一段：[fromM]～[toM] 是離起點幾公尺，[delayMinutes] 是比原本預估多花的時間 */
data class RouteTraffic(
    val points: List<LatLon>,
    val level: TrafficLevel,
    val fromM: Double,
    val toM: Double,
    val delayMinutes: Double,
)

/** 一次查詢的結果；[note] 是畫面上要說的原因（查到路況時為 null），截圖就看得出為什麼沒有路況 */
data class TrafficResult(
    val segments: List<TrafficSegment>,
    val note: String? = null,
    /** TDX 不接受這組金鑰：再試也一樣，不用繼續查 */
    val keyRejected: Boolean = false,
    /** 這一分鐘的次數滿了，還有來源沒查到：過多久（毫秒）接著查 */
    val retryInMs: Long? = null,
)

/** TDX 不接受這組 Client Id／Secret */
class TdxKeyRejected : IOException("金鑰不被接受")

/**
 * 交通部 TDX 的即時路況（發布路段的壅塞級別）：國道、省道，以及有提供的縣市市區道路
 * （TDX 目前有臺北、基隆、桃園、臺中、臺南、高雄、宜蘭、苗栗、彰化、雲林、屏東；沒有新北、新竹）。
 * 路段線形是靜態資料，存在 [dir] 30 天；即時資料在記憶體快取 2 分鐘。
 * 這組金鑰每分鐘只能查 5 次（回應標頭 x-ratelimit-limit-minute，所有手機、CI 與道路事件合計），所以範圍內沒有路段的來源不查即時資料。
 * 需要 TDX 的 Client Id／Secret（和道路事件同一組）；沒有或查詢失敗時沒有路況。
 */
class TdxTraffic(
    private val clientId: String,
    private val clientSecret: String,
    private val dir: File,
) {
    private val lock = Mutex()
    private var token: Pair<String, Long>? = null
    private var limitedUntil = 0L
    private val shapes = mutableMapOf<String, Map<String, List<LatLon>>>()
    private val live = mutableMapOf<String, Pair<Long, Map<String, LiveSection>>>()
    private val occupancy = mutableMapOf<String, Pair<Long, Map<String, Detector>>>()

    /** 外框（南、西、北、東）內有路況的路段 */
    suspend fun segments(south: Double, west: Double, north: Double, east: Double): TrafficResult = lock.withLock {
        if (clientId.isBlank() || clientSecret.isBlank()) return@withLock TrafficResult(emptyList(), NO_KEY)
        val sources = sourcesFor(south, west, north, east)
        val result = mutableListOf<TrafficSegment>()
        val failures = mutableListOf<String>()
        for (source in sources) {
            val shape = try {
                shapesOf(source)
            } catch (e: TdxKeyRejected) {
                return@withLock TrafficResult(emptyList(), KEY_REJECTED, keyRejected = true)
            } catch (e: IOException) {
                failures += "${label(source)}路段 ${e.message ?: "連線失敗"}"
                continue
            } catch (e: org.json.JSONException) {
                failures += "${label(source)}路段格式不符"
                continue
            }
            val inside = shape.filterValues { points -> points.any { it.latitude in south..north && it.longitude in west..east } }
            if (inside.isEmpty()) continue
            val levels = try {
                liveOf(source)
            } catch (e: TdxKeyRejected) {
                return@withLock TrafficResult(emptyList(), KEY_REJECTED, keyRejected = true)
            } catch (e: IOException) {
                failures += "${label(source)}即時 ${e.message ?: "連線失敗"}"
                recent(source) ?: continue
            } catch (e: org.json.JSONException) {
                failures += "${label(source)}即時格式不符"
                recent(source) ?: continue
            }
            val here = levels.filterKeys { it in inside }
            // 範圍內有車多或壅塞才多查一次偵測器，省次數
            val busy = if (source in DETECTOR_CITIES && here.values.any { it.level != TrafficLevel.FREE }) {
                try {
                    occupancyOf(source)
                } catch (e: TdxKeyRejected) {
                    return@withLock TrafficResult(emptyList(), KEY_REJECTED, keyRejected = true)
                } catch (e: IOException) {
                    // 次數滿了就一分鐘後再查；其他失敗照發布的級別畫
                    if ("HTTP 429" in e.message.orEmpty()) failures += "${label(source)}偵測器 HTTP 429"
                    emptyMap()
                } catch (e: org.json.JSONException) {
                    emptyMap()
                }
            } else {
                emptyMap()
            }
            here.forEach { (id, section) ->
                val checked = verified(section, busy) ?: return@forEach
                result += TrafficSegment(inside.getValue(id), checked.level, checked.speedKmh)
            }
            if (levels.isNotEmpty() && shape.isNotEmpty() && levels.keys.none { it in shape }) failures += "${label(source)}路段代碼對不上"
        }
        TrafficResult(result, note(result.isNotEmpty(), failures), retryInMs = if (failures.any { "HTTP 429" in it }) (limitedUntil - System.currentTimeMillis()).coerceAtLeast(1_000L) else null)
    }

    /** 這次查不到時先用上次的，太舊就不用 */
    private fun recent(source: String): Map<String, LiveSection>? =
        live[source]?.takeIf { System.currentTimeMillis() - it.first < KEEP_MS }?.second

    private suspend fun shapesOf(source: String): Map<String, List<LatLon>> {
        shapes[source]?.let { return it }
        val file = File(dir, "traffic-shape-${source.replace('/', '-')}.json")
        val text = if (file.exists() && System.currentTimeMillis() - file.lastModified() < SHAPE_MS) {
            file.readText()
        } else {
            try {
                get("$BASE/SectionShape/$source?\$format=JSON").also { dir.mkdirs(); file.writeText(it) }
            } catch (e: TdxKeyRejected) {
                throw e
            } catch (e: IOException) {
                // 下載失敗時用舊檔
                if (file.exists()) file.readText() else throw e
            }
        }
        return parseShapes(text).also { shapes[source] = it }
    }

    private suspend fun liveOf(source: String): Map<String, LiveSection> {
        live[source]?.takeIf { System.currentTimeMillis() - it.first < if (it.second.isEmpty()) EMPTY_MS else LIVE_MS }?.let { return it.second }
        val levels = parseLive(source, get("$BASE/Live/$source?\$format=JSON&\$select=SectionID,LinkIDs,CongestionLevelID,CongestionLevel,TravelSpeed,DataCollectTime"), Instant.now())
        live[source] = System.currentTimeMillis() to levels
        return levels
    }

    /** 各道路連結的車輛偵測器，2 分鐘快取 */
    private suspend fun occupancyOf(source: String): Map<String, Detector> {
        occupancy[source]?.takeIf { System.currentTimeMillis() - it.first < LIVE_MS }?.let { return it.second }
        val found = parseDetectors(get("$BASE/Live/VD/$source?\$format=JSON&\$select=VDID,LinkFlows,Status,DataCollectTime"), Instant.now())
        occupancy[source] = System.currentTimeMillis() to found
        return found
    }

    private suspend fun accessToken(): String {
        token?.takeIf { System.currentTimeMillis() < it.second }?.let { return it.first }
        val body = "grant_type=client_credentials&client_id=${URLEncoder.encode(clientId, "UTF-8")}" +
            "&client_secret=${URLEncoder.encode(clientSecret, "UTF-8")}"
        val text = withContext(Dispatchers.IO) {
            val conn = URL(TOKEN_URL).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 10_000
                conn.readTimeout = 15_000
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                conn.outputStream.use { it.write(body.toByteArray()) }
                // 金鑰錯誤時 TDX 回 400 invalid_client（不是 401）
                if (conn.responseCode in listOf(400, 401)) throw TdxKeyRejected()
                if (conn.responseCode !in 200..299) throw IOException("登入 HTTP ${conn.responseCode}")
                conn.inputStream.bufferedReader().use { it.readText() }
            } finally {
                conn.disconnect()
            }
        }
        val json = JSONObject(text)
        val value = json.getString("access_token")
        token = value to System.currentTimeMillis() + (json.optLong("expires_in", 3600) - 60) * 1000
        return value
    }

    private suspend fun get(url: String): String {
        // 這一分鐘已經滿了就不要再送，送了也是 429
        if (System.currentTimeMillis() < limitedUntil) throw IOException("HTTP 429")
        val bearer = try {
            accessToken()
        } catch (e: org.json.JSONException) {
            throw IOException(e)
        }
        return withContext(Dispatchers.IO) {
            val conn = URL(url).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 10_000
                conn.readTimeout = 30_000
                conn.setRequestProperty("Authorization", "Bearer $bearer")
                conn.setRequestProperty("Accept-Encoding", "gzip")
                if (conn.responseCode == 429 || conn.getHeaderField("ratelimit-remaining")?.trim() == "0") {
                    val seconds = conn.getHeaderField("ratelimit-reset")?.trim()?.toLongOrNull()?.coerceIn(1, 60) ?: 60
                    limitedUntil = System.currentTimeMillis() + (seconds + 1) * 1000
                }
                if (conn.responseCode !in 200..299) throw IOException("HTTP ${conn.responseCode}")
                val stream = if (conn.contentEncoding.equals("gzip", ignoreCase = true)) GZIPInputStream(conn.inputStream) else conn.inputStream
                stream.bufferedReader().use { it.readText() }
            } finally {
                conn.disconnect()
            }
        }
    }

    companion object {
        const val NO_KEY = "沒有 TDX 金鑰"
        const val KEY_REJECTED = "TDX 不接受這組金鑰，請更新"

        private fun label(source: String): String = when {
            source == "Freeway" -> "國道"
            source == "Highway" -> "省道"
            else -> CITY_NAMES[source.removePrefix("City/")] ?: source
        }

        /** 沒查到路況時的原因：額度、金鑰、連線失敗，或這附近本來就沒有發布路段 */
        fun note(found: Boolean, failures: List<String>): String? {
            if (found && failures.isEmpty()) return null
            val text = failures.joinToString("、")
            return when {
                failures.all { "HTTP 429" in it } && found -> null // 其餘的一分鐘後接著查
                failures.any { "HTTP 429" in it } -> "查詢太密集，1 分鐘內自動再查"
                failures.any { "HTTP 401" in it || "HTTP 403" in it } -> "TDX 金鑰無效（$text）"
                failures.isNotEmpty() && !found -> "查詢失敗：$text"
                failures.isNotEmpty() -> "部分查不到：$text"
                else -> "這附近沒有 TDX 路況資料"
            }
        }

        private val CITY_NAMES = mapOf(
            "Taipei" to "臺北", "Keelung" to "基隆", "Taoyuan" to "桃園", "Taichung" to "臺中", "Tainan" to "臺南",
            "Kaohsiung" to "高雄", "YilanCounty" to "宜蘭", "MiaoliCounty" to "苗栗", "ChanghuaCounty" to "彰化",
            "YunlinCounty" to "雲林", "PingtungCounty" to "屏東",
        )

        private const val TOKEN_URL = "https://tdx.transportdata.tw/auth/realms/TDXConnect/protocol/openid-connect/token"
        private const val BASE = "https://tdx.transportdata.tw/api/basic/v2/Road/Traffic"
        private const val LIVE_MS = 2 * 60_000L
        private const val KEEP_MS = 10 * 60_000L
        private const val STALE_MINUTES = 30

        /** 整份都過時的來源多久再查一次（省道曾經整份停在前一天） */
        private const val EMPTY_MS = 15 * 60_000L
        private const val SHAPE_MS = 30 * 24 * 60 * 60_000L

        /** 有市區即時路況的縣市與大約的外框（南、西、北、東），只用來決定要查哪些縣市 */
        private val CITIES = mapOf(
            "Taipei" to doubleArrayOf(24.96, 121.45, 25.21, 121.67),
            "Keelung" to doubleArrayOf(25.05, 121.62, 25.20, 121.82),
            "Taoyuan" to doubleArrayOf(24.58, 120.98, 25.13, 121.48),
            "Taichung" to doubleArrayOf(23.99, 120.45, 24.45, 121.45),
            "Tainan" to doubleArrayOf(22.88, 120.02, 23.42, 120.66),
            "Kaohsiung" to doubleArrayOf(22.45, 120.17, 23.30, 120.95),
            "YilanCounty" to doubleArrayOf(24.30, 121.30, 24.99, 121.98),
            "MiaoliCounty" to doubleArrayOf(24.25, 120.62, 24.75, 121.25),
            "ChanghuaCounty" to doubleArrayOf(23.79, 120.23, 24.21, 120.70),
            "YunlinCounty" to doubleArrayOf(23.50, 120.12, 23.85, 120.75),
            "PingtungCounty" to doubleArrayOf(21.89, 120.40, 22.90, 120.92),
        )

        /** 外框會用到的資料來源：國道、省道一定查，市區只查外框有碰到的縣市；市區先查，次數滿了也先看得到附近 */
        fun sourcesFor(south: Double, west: Double, north: Double, east: Double): List<String> =
            CITIES.filter { (_, b) -> south <= b[2] && north >= b[0] && west <= b[3] && east >= b[1] }
                .entries.sortedBy { (_, b) ->
                    // 外框中心離哪個縣市近就先查
                    kotlin.math.abs((south + north - b[0] - b[2]) / 2) + kotlin.math.abs((west + east - b[1] - b[3]) / 2)
                }
                .map { "City/${it.key}" } + listOf("Freeway", "Highway")

        /** 分 A～F 六級（桃園 A～E 五級）的縣市 */
        private val LETTER_GRADES = setOf("City/Taipei", "City/Keelung", "City/Taoyuan")

        /**
         * 壅塞級別轉成三級。各機關分的級數不同（2026-12 查 TDX CongestionLevel）：
         * 國道 1 順暢、2～3 車多、4～5 壅塞；基隆、桃園是 A～F，A、B 當順暢，C、D 當車多，E、F 當壅塞；
         * 臺北一般道路 A～C（30 公里／時以上）順暢、D～E 車多、F（不到 20）壅塞；快速道路見 [expressway]；
         * 省道和其他縣市 1 順暢、2 車多、3 以上壅塞。
         * -1 是道路封閉（當成壅塞）；0、-99（資料不足）或沒有值時不畫。
         */
        fun level(source: String, congestion: Int?): TrafficLevel? {
            val (free, slow) = when (source) {
                "Freeway" -> 1 to 3
                TAIPEI -> 3 to 5
                in LETTER_GRADES -> 2 to 4
                else -> 1 to 2
            }
            return when {
                congestion == null -> null
                congestion == -1 -> TrafficLevel.JAM
                congestion <= 0 -> null
                congestion <= free -> TrafficLevel.FREE
                congestion <= slow -> TrafficLevel.SLOW
                else -> TrafficLevel.JAM
            }
        }

        private const val TAIPEI = "City/Taipei"

        /** 用車輛偵測器複查車多與壅塞的縣市（2026-12 只查證過臺北） */
        private val DETECTOR_CITIES = setOf(TAIPEI)

        /** 臺北快速道路的分級代號；它的 D 級是 50～60 公里／時，直接套級別會把正常車流標成車多 */
        private const val TAIPEI_EXPRESSWAY = "RoadClass2_default"
        private const val EXPRESSWAY_FREE_KMH = 45.0
        private const val EXPRESSWAY_JAM_KMH = 25.0

        /** 每條車道的佔用率都不超過這個（%）就不是車多 */
        private const val EMPTY_OCCUPANCY = 15.0

        /** 一輛車通過偵測器約佔 6 公尺：每分鐘輛數 × 36 ÷ 時速 ＝ 佔用率（%） */
        private const val OCCUPANCY_FACTOR = 36.0

        /** 至少量到幾輛車才用實測車速 */
        private const val MIN_VEHICLES = 5

        /** 臺北一般道路，和 [level] 的 A～C、D～E、F 同一組界線 */
        private fun street(speedKmh: Double): TrafficLevel = when {
            speedKmh >= 30 -> TrafficLevel.FREE
            speedKmh >= 20 -> TrafficLevel.SLOW
            else -> TrafficLevel.JAM
        }

        private fun expressway(speedKmh: Double): TrafficLevel = when {
            speedKmh >= EXPRESSWAY_FREE_KMH -> TrafficLevel.FREE
            speedKmh >= EXPRESSWAY_JAM_KMH -> TrafficLevel.SLOW
            else -> TrafficLevel.JAM
        }

        /**
         * 發布的路段車速會在車少時偏低：2026-12-29 23:06 西藏路往西發布 18 公里／時（F 級），
         * 同一時間偵測器量到 10 輛車以 59～71 公里／時通過、佔用率 1%。
         * 真的塞車時車道一定被佔滿，所以有車通過而車道是空的就當順暢；
         * 一輛車都沒量到時，那個車速沒有根據（路是空的，或偵測器沒在送資料），當成沒資料回傳 null。
         * 沒有偵測器資料時照發布的級別。
         */
        fun verified(section: LiveSection, detectors: Map<String, Detector>): LiveSection? {
            if (section.level == TrafficLevel.FREE) return section
            val measured = section.linkIds.mapNotNull { detectors[it] }
            if (measured.isEmpty()) return section
            if (measured.all { it.occupancy <= EMPTY_OCCUPANCY }) {
                return if (measured.any { it.vehicles > 0 }) section.copy(level = TrafficLevel.FREE, speedKmh = null) else null
            }
            // 有車道被佔住：可能只是一條車道在等紅燈，照所有通過的車平均多快重新分級
            val timed = measured.sumOf { it.timed }
            if (timed < MIN_VEHICLES) return section
            val speed = timed / measured.sumOf { it.hoursPerKm }
            if (speed <= (section.speedKmh ?: 0.0)) return section
            return section.copy(level = if (section.expressway) expressway(speed) else street(speed), speedKmh = speed)
        }

        /** 每個道路連結最滿的車道佔用率；故障（-99）的車道不算，佔用率欄位偏低時用車數與車速推算的補上 */
        fun parseDetectors(json: String, now: Instant): Map<String, Detector> {
            val array = items(json)
            val result = mutableMapOf<String, Detector>()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                if (item.optInt("Status", 0) != 0) continue
                val collected = runCatching { OffsetDateTime.parse(item.optString("DataCollectTime")).toInstant() }.getOrNull()
                if (collected == null || Duration.between(collected, now).toMinutes() > STALE_MINUTES) continue
                val flows = item.optJSONArray("LinkFlows") ?: continue
                for (j in 0 until flows.length()) {
                    val flow = flows.optJSONObject(j) ?: continue
                    val id = flow.optString("LinkID").takeIf { it.isNotBlank() } ?: continue
                    val lanes = flow.optJSONArray("Lanes") ?: continue
                    for (k in 0 until lanes.length()) {
                        val lane = lanes.optJSONObject(k) ?: continue
                        val speed = lane.optDouble("Speed", -1.0)
                        val occupied = lane.optDouble("Occupancy", -1.0)
                        if (speed < 0 || occupied < 0) continue
                        val vehicles = lane.optJSONArray("Vehicles")
                        val volume = (0 until (vehicles?.length() ?: 0)).sumOf { vehicles!!.optJSONObject(it)?.optInt("Volume")?.coerceAtLeast(0) ?: 0 }
                        // 有車通過，車速和佔用率卻都是 0：這條車道量不到，不能當成空的
                        if (volume > 0 && speed == 0.0 && occupied == 0.0) continue
                        val implied = if (speed > 0) volume * OCCUPANCY_FACTOR / speed else 0.0
                        val old = result[id]
                        result[id] = Detector(
                            occupancy = maxOf(old?.occupancy ?: 0.0, occupied, implied),
                            vehicles = (old?.vehicles ?: 0) + volume,
                            timed = (old?.timed ?: 0) + if (speed > 0) volume else 0,
                            hoursPerKm = (old?.hoursPerKm ?: 0.0) + if (speed > 0) volume / speed else 0.0,
                        )
                    }
                }
            }
            return result
        }

        /** TDX 的回應是包了一層的物件（資料陣列在其中一個欄位），也接受直接是陣列 */
        private fun items(json: String): JSONArray {
            val trimmed = json.trimStart()
            if (trimmed.startsWith("[")) return JSONArray(trimmed)
            val obj = JSONObject(trimmed)
            obj.optJSONArray("Items")?.let { return it }
            obj.keys().forEach { key -> obj.optJSONArray(key)?.let { return it } }
            return JSONArray()
        }

        /** [now] 之前超過 [STALE_MINUTES] 分鐘的資料不算即時（省道有些路段停在前一天），不畫 */
        fun parseLive(source: String, json: String, now: Instant): Map<String, LiveSection> {
            val array = items(json)
            val result = mutableMapOf<String, LiveSection>()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val id = item.optString("SectionID").takeIf { it.isNotBlank() } ?: continue
                val collected = runCatching { OffsetDateTime.parse(item.optString("DataCollectTime")).toInstant() }.getOrNull()
                if (collected != null && Duration.between(collected, now).toMinutes() > STALE_MINUTES) continue
                val congestion = if (item.has("CongestionLevel")) item.optString("CongestionLevel").toIntOrNull() else null
                // 沒有車速時是負數或 0；太大的是沒車經過時的預設值
                val speed = item.optDouble("TravelSpeed").takeIf { it > 0 && it <= 150 }
                val graded = level(source, congestion) ?: continue
                val closed = congestion == -1
                val fast = source == TAIPEI && item.optString("CongestionLevelID") == TAIPEI_EXPRESSWAY
                val links = item.optJSONArray("LinkIDs")
                // 封閉的路不拿偵測器複查：沒有車正是因為封閉
                val linkIds = if (closed) emptyList() else (0 until (links?.length() ?: 0)).mapNotNull { links!!.optJSONObject(it)?.optString("LinkID") }
                result[id] = LiveSection(if (fast && !closed && speed != null) expressway(speed) else graded, speed, linkIds, fast)
            }
            return result
        }

        fun parseShapes(json: String): Map<String, List<LatLon>> {
            val array = items(json)
            val result = mutableMapOf<String, List<LatLon>>()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val id = item.optString("SectionID").takeIf { it.isNotBlank() } ?: continue
                val points = TdxRoadEvents.wkt(item.optString("Geometry"))
                if (points.size >= 2) result[id] = points
            }
            return result
        }
    }
}

/** 查路況的範圍與「路線旁」的判斷 */
object TrafficArea {
    /** 點或路線的外框（南、西、北、東），四周加 [padKm] 公里 */
    fun around(points: List<LatLon>, padKm: Double): DoubleArray {
        val lat = padKm / 110.57
        val lon = padKm / (111.32 * kotlin.math.cos(Math.toRadians(points.first().latitude)))
        return doubleArrayOf(
            points.minOf { it.latitude } - lat,
            points.minOf { it.longitude } - lon,
            points.maxOf { it.latitude } + lat,
            points.maxOf { it.longitude } + lon,
        )
    }

    /**
     * 把路況配到導航路線上：路線每小段找旁邊（[km] 公里內）、方向相同、最近的路段，照它的級別分段。
     * 回傳的點都在路線上，畫出來就是路線本身變色，不會多一條平行的線；反方向與橫向的路不算。
     * TDX 臺北的線形照行車方向畫（2026-12 查證：成對的反向路段多半在左側）。
     * 太短的段併進旁邊比較長的段，拉遠看才不會碎。只回傳車多與壅塞。
     * [plannedKmh]：路線在離起點幾公尺處原本預估的車速，用來算多花幾分鐘；不給就不算。
     */
    fun onRoute(
        segments: List<TrafficSegment>,
        path: List<LatLon>,
        km: Double = 0.03,
        plannedKmh: (Double) -> Double? = { null },
    ): List<RouteTraffic> {
        if (path.size < 2 || segments.isEmpty()) return emptyList()
        // 路段的每一小線段放進格子，只比對附近的，長途路線才不會算很久
        val grid = HashMap<Pair<Int, Int>, MutableList<Edge>>()
        segments.forEach { segment ->
            segment.points.zipWithNext { a, b ->
                val edge = Edge(a, b, bearing(a, b), segment.level, segment.speedKmh)
                for (i in cell(minOf(a.latitude, b.latitude))..cell(maxOf(a.latitude, b.latitude))) {
                    for (j in cell(minOf(a.longitude, b.longitude))..cell(maxOf(a.longitude, b.longitude))) {
                        grid.getOrPut(i to j) { mutableListOf() } += edge
                    }
                }
            }
        }
        fun nearest(p: LatLon, heading: Double): Edge? {
            var best: Edge? = null
            var bestKm = km
            for (i in cell(p.latitude) - 1..cell(p.latitude) + 1) for (j in cell(p.longitude) - 1..cell(p.longitude) + 1) {
                grid[i to j]?.forEach { edge ->
                    if (turn(edge.bearing, heading) > MAX_TURN) return@forEach
                    val d = TdxRoadEvents.distanceToSegmentKm(p, edge.a, edge.b)
                    if (d <= bestKm) {
                        best = edge
                        bestKm = d
                    }
                }
            }
            // 順暢和沒資料都是路線原本的顏色
            return best?.takeIf { it.level != TrafficLevel.FREE }
        }

        val runs = mutableListOf<Run>()
        var alongKm = 0.0
        path.zipWithNext { a, b ->
            val length = distanceKm(a, b)
            if (length == 0.0) return@zipWithNext
            val heading = bearing(a, b)
            val steps = kotlin.math.ceil(length / STEP_KM).toInt()
            for (k in 0 until steps) {
                val from = between(a, b, k.toDouble() / steps)
                val to = if (k == steps - 1) b else between(a, b, (k + 1.0) / steps)
                val edge = nearest(between(a, b, (k + 0.5) / steps), heading)
                val level = edge?.level
                val step = length / steps
                val planned = if (edge?.speedKmh != null) plannedKmh(alongKm * 1000) else null
                val delay = if (planned == null) 0.0 else (step / edge!!.speedKmh!!.coerceAtLeast(MIN_KMH) - step / planned).coerceAtLeast(0.0) * 60
                alongKm += step
                val last = runs.lastOrNull()
                if (last != null && last.level == level) {
                    last.points += to
                    last.km += step
                    last.delayMinutes += delay
                } else {
                    runs += Run(level, mutableListOf(from, to), step, delay)
                }
            }
        }
        mergeShort(runs, (runs.sumOf { it.km } * SHORT_SHARE).coerceIn(SHORT_MIN_KM, SHORT_MAX_KM))
        var fromM = 0.0
        return runs.mapNotNull { run ->
            val start = fromM
            fromM += run.km * 1000
            run.level?.let { RouteTraffic(run.points.toList(), it, start, fromM, run.delayMinutes) }
        }
    }

    /** 從離起點 [alongM] 公尺處到終點，因為路況還會多花幾分鐘（走到一半的路段照剩下的比例算） */
    fun delayAhead(traffic: List<RouteTraffic>, alongM: Double): Double = traffic.sumOf { t ->
        val length = t.toM - t.fromM
        if (length <= 0) 0.0 else t.delayMinutes * ((t.toM - alongM) / length).coerceIn(0.0, 1.0)
    }

    /**
     * 從最短的開始，把太短的段併進旁邊比較長的那段：車多短於 [minKm]、壅塞短於 [JAM_MIN_KM]。
     * 壅塞再短也常是眼前要遇到的，所以只併掉比對誤差造成的碎段。
     * 沒有顏色的段（順暢或沒資料）只有夾在兩段有顏色的中間才補起來，頭尾的不會被塗成壅塞。
     */
    private fun mergeShort(runs: MutableList<Run>, minKm: Double) {
        while (runs.size > 1) {
            val i = runs.indices.filter { k ->
                when (runs[k].level) {
                    TrafficLevel.JAM -> runs[k].km < JAM_MIN_KM
                    null -> k in 1 until runs.lastIndex && runs[k].km < SHORT_MIN_KM
                    else -> runs[k].km < minKm
                }
            }.minByOrNull { runs[it].km } ?: return
            val before = runs.getOrNull(i - 1)
            val after = runs.getOrNull(i + 1)
            val level = if (after == null || (before != null && before.km >= after.km)) before!!.level else after.level
            // 併過去之後，兩邊同級的也接起來
            var first = i
            var last = i
            if (before?.level == level) first = i - 1
            if (after != null && after.level == level) last = i + 1
            val merged = Run(level, runs[first].points.toMutableList(), runs[first].km, runs[first].delayMinutes)
            for (k in first + 1..last) {
                merged.points += runs[k].points.drop(1)
                merged.km += runs[k].km
                merged.delayMinutes += runs[k].delayMinutes
            }
            for (k in last downTo first) runs.removeAt(k)
            runs.add(first, merged)
        }
    }

    private class Edge(val a: LatLon, val b: LatLon, val bearing: Double, val level: TrafficLevel, val speedKmh: Double?)
    private class Run(val level: TrafficLevel?, val points: MutableList<LatLon>, var km: Double, var delayMinutes: Double)

    private fun cell(degrees: Double) = kotlin.math.floor(degrees / CELL).toInt()

    private fun between(a: LatLon, b: LatLon, f: Double) =
        LatLon(a.latitude + (b.latitude - a.latitude) * f, a.longitude + (b.longitude - a.longitude) * f)

    private fun distanceKm(a: LatLon, b: LatLon) = Geo.distanceM(a, b) / 1000

    /** 兩點間的方位角（度）；路段很短，用平面近似 */
    private fun bearing(a: LatLon, b: LatLon): Double = Math.toDegrees(
        kotlin.math.atan2((b.longitude - a.longitude) * kotlin.math.cos(Math.toRadians(a.latitude)), b.latitude - a.latitude),
    )

    /** 兩個方位角差多少（0～180） */
    private fun turn(a: Double, b: Double): Double = kotlin.math.abs(((a - b) % 360 + 540) % 360 - 180)

    private const val CELL = 0.001
    private const val STEP_KM = 0.02
    private const val MAX_TURN = 40.0

    /** 車速低於這個就當作這個，避免一小段塞住算出好幾十分鐘 */
    private const val MIN_KMH = 5.0

    /** 短於路線總長的 1.5%（150～500 公尺）就併掉 */
    private const val SHORT_SHARE = 0.015
    private const val SHORT_MIN_KM = 0.15
    private const val JAM_MIN_KM = 0.06
    private const val SHORT_MAX_KM = 0.5
}
