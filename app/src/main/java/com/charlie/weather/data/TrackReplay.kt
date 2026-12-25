package com.charlie.weather.data

/**
 * 足跡動態回放的時間軸：把軌跡從起點播到終點。
 *
 * - 有可信的時間時照實際快慢播：騎得快的路段跑得快，停紅燈、休息、暫停則縮短，
 *   不然一趟中途吃飯一小時的行程，回放會有一大段畫面不動。
 * - 沒有可信的時間（例如 GPX 時間全部一樣或倒退）時改成等速，依距離播。
 */
class TrackReplay private constructor(
    val points: List<TrackPoint>,
    /** 各點在回放時間軸上的位置（毫秒，已縮短停留） */
    private val axis: DoubleArray,
    /** 各點離起點的距離（公里） */
    private val cumKm: DoubleArray,
    /** true 時照實際時間播；false 時依距離等速播 */
    val timed: Boolean,
) {
    /** 回放時間軸總長（毫秒）；等速播時是假想的移動時間 */
    val axisMs: Double get() = axis.last()

    val totalKm: Double get() = cumKm.last()

    /** 按 1 倍速播完整趟要多久（毫秒） */
    val playbackMs: Long
        get() {
            val minutes = axisMs / 60_000.0
            return (BASE_PLAYBACK_MS + minutes * PLAYBACK_MS_PER_MINUTE).toLong().coerceIn(MIN_PLAYBACK_MS, MAX_PLAYBACK_MS)
        }

    /** 回放中某一刻：[index] 是目前所在路段的起點，[position] 是內插出的位置 */
    data class Frame(val index: Int, val position: LatLon, val km: Double, val time: Long?)

    /** 回放進度 [fraction]（0 起點、1 終點）時的位置、里程與當時時刻 */
    fun at(fraction: Double): Frame {
        val f = fraction.coerceIn(0.0, 1.0)
        if (points.size == 1 || f <= 0.0) return Frame(0, points.first().position, 0.0, points.first().time.takeIf { timed })
        if (f >= 1.0) {
            val last = points.last()
            return Frame(points.lastIndex, last.position, totalKm, last.time.takeIf { timed })
        }
        val target = axisMs * f
        var lo = 0
        var hi = axis.lastIndex
        while (hi - lo > 1) {
            val mid = (lo + hi) / 2
            if (axis[mid] <= target) lo = mid else hi = mid
        }
        val span = axis[hi] - axis[lo]
        val t = if (span <= 0.0) 0.0 else (target - axis[lo]) / span
        val a = points[lo]
        val b = points[hi]
        val pos = LatLon(a.latitude + (b.latitude - a.latitude) * t, a.longitude + (b.longitude - a.longitude) * t)
        val km = cumKm[lo] + (cumKm[hi] - cumKm[lo]) * t
        val time = if (timed) a.time + ((b.time - a.time) * t).toLong() else null
        return Frame(lo, pos, km, time)
    }

    /** 已經走過的路線（含目前位置），畫在地圖上 */
    fun traveled(frame: Frame): List<LatLon> =
        points.subList(0, frame.index + 1).map { it.position } + frame.position

    companion object {
        /** 停留時間最多算這麼久（毫秒）：紅燈、休息、暫停都縮成這樣 */
        const val MAX_STOP_MS = 20_000.0

        /** 比這個時速慢的路段視為停留，只算以這個時速走完需要的時間 */
        const val MIN_KMH = 4.0

        /** 等速播時假想的時速 */
        const val UNTIMED_KMH = 30.0

        /** 回放長度：基本 12 秒，每分鐘行程加 0.1 秒，限 10–40 秒 */
        const val BASE_PLAYBACK_MS = 12_000.0
        const val PLAYBACK_MS_PER_MINUTE = 100.0
        const val MIN_PLAYBACK_MS = 10_000L
        const val MAX_PLAYBACK_MS = 40_000L

        /** 少於 2 點時為 null（沒有路線可播） */
        fun of(points: List<TrackPoint>): TrackReplay? {
            if (points.size < 2) return null
            val cumKm = DoubleArray(points.size)
            for (i in 1 until points.size) cumKm[i] = cumKm[i - 1] + Track.distanceKm(points[i - 1].position, points[i].position)
            val timed = (1 until points.size).all { points[it].time >= points[it - 1].time } &&
                points.last().time > points.first().time
            val axis = DoubleArray(points.size)
            for (i in 1 until points.size) {
                val km = cumKm[i] - cumKm[i - 1]
                val atMinSpeed = km / MIN_KMH * 3_600_000.0
                val step = if (timed) {
                    val dt = (points[i].time - points[i - 1].time).toDouble()
                    // 慢於最低時速的部分算停留，縮短到 MAX_STOP_MS
                    minOf(dt, atMinSpeed + MAX_STOP_MS)
                } else {
                    km / UNTIMED_KMH * 3_600_000.0
                }
                axis[i] = axis[i - 1] + step
            }
            // 全部原地不動（距離 0）時仍要能播：改用點的順序
            if (axis.last() <= 0.0) for (i in axis.indices) axis[i] = i.toDouble()
            return TrackReplay(points, axis, cumKm, timed)
        }
    }
}
