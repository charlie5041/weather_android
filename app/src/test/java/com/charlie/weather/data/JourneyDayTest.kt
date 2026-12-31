package com.charlie.weather.data

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

/** 同一天的幾趟：清單收成一張、整天合計、真的合併成一趟 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class JourneyDayTest {
    private val tpe = ZoneOffset.ofHours(8)
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val dir = File(context.filesDir, "journeys")

    private fun ms(d: Int, h: Int, m: Int = 0) = LocalDateTime.of(2026, 12, d, h, m).toInstant(tpe).toEpochMilli()

    private fun trip(id: String, start: Long, minutes: Int, km: Double, from: String?, to: String?, paused: Long = 0, climb: Double? = null) =
        Journey(
            id, start, start + minutes * 60_000L, km,
            (0..minutes).map { TrackPoint(start + it * 60_000L, 25.0 + it * 0.001, 121.5) },
            from, to, pausedMs = paused, climbM = climb,
        )

    private val a = trip("a", ms(30, 8, 12), 48, 21.4, "中和區", "土城區", climb = 100.0)
    private val b = trip("b", ms(30, 10, 35), 52, 24.9, "土城區", "三峽區", paused = 5 * 60_000L)
    private val c = trip("c", ms(30, 16, 26), 74, 36.3, "三峽區", "中和區", climb = 312.0)
    private val other = trip("o", ms(29, 8, 5), 41, 18.2, "中和區", "內湖區")

    @Test
    fun groupsByStartDateNewestFirst() {
        val days = JourneyDay.group(listOf(c, other, a, b), tpe)
        assertEquals(listOf(LocalDate.of(2026, 12, 30), LocalDate.of(2026, 12, 29)), days.map { it.date })
        assertEquals(listOf("a", "b", "c"), days[0].journeys.map { it.id })
        assertEquals(1, days[1].count)
    }

    @Test
    fun tripAcrossMidnightBelongsToStartDay() {
        val late = trip("late", ms(30, 23, 40), 50, 20.0, null, null)
        assertEquals(LocalDate.of(2026, 12, 30), JourneyDay.group(listOf(late), tpe).single().date)
    }

    @Test
    fun dayTotals() {
        val day = JourneyDay.group(listOf(a, b, c), tpe).single()
        assertEquals(82.6, day.distanceKm, 1e-9)
        assertEquals((48 + 47 + 74) * 60_000L, day.movingMs)
        assertEquals(listOf(95 * 60_000L, 299 * 60_000L), day.stops)
        assertEquals(412.0, day.climbM!!, 1e-9)
        assertEquals("中和區 → 土城區 → 三峽區 → 中和區", day.title)
        assertEquals(listOf(0, 49, 102), day.legStarts)
        assertFalse(day.overlapping)
    }

    @Test
    fun mergeTurnsGapsIntoPause() {
        val m = JourneyMerge.merge("m", listOf(c, a, b))!!
        assertEquals(a.startTime, m.startTime)
        assertEquals(c.endTime, m.endTime)
        assertEquals(82.6, m.distanceKm, 1e-9)
        assertEquals(5 * 60_000L + (95 + 299) * 60_000L, m.pausedMs)
        assertEquals((48 + 47 + 74) * 60_000L, m.movingMs)
        assertEquals("中和區", m.fromArea)
        assertEquals("中和區", m.toArea)
        // 起訖相同時不要只顯示「中和區一帶」
        assertEquals("中和區 → 土城區 → 三峽區 → 中和區", m.title)
        assertEquals(412.0, m.climbM!!, 1e-9)
    }

    @Test
    fun mergeKeepsUserNames() {
        val m = JourneyMerge.merge("m", listOf(a.copy(name = "早餐"), b, c.copy(name = "回家")))!!
        assertEquals("早餐＋回家", m.title)
    }

    @Test
    fun overlappingTripsCannotMerge() {
        val dup = trip("dup", a.startTime + 10 * 60_000L, 30, 10.0, null, null)
        assertNull(JourneyMerge.merge("m", listOf(a, dup)))
        assertTrue(JourneyDay.group(listOf(a, dup), tpe).single().overlapping)
        assertNull(JourneyMerge.merge("m", listOf(a)))
    }

    private fun save(j: Journey, withPhoto: Boolean = false) {
        dir.mkdirs()
        val saved = if (withPhoto) j.copy(photos = listOf(JourneyPhoto("p_${j.id}", j.startTime, j.points[1].position))) else j
        File(dir, "${j.id}.json").writeText(Track.toJson(saved).toString())
        File(dir, "${j.id}.csv").writeText(j.points.joinToString("") { Track.encodePoint(it) + "\n" })
        if (withPhoto) {
            File(dir, "photos/${j.id}").mkdirs()
            File(dir, "photos/${j.id}/p_${j.id}.jpg").writeText("jpg")
            File(dir, "photos/${j.id}/p_${j.id}_t.jpg").writeText("thumb")
        }
    }

    @Test
    fun storeMergeMovesOriginalsToTrashAndCopiesPhotos() = runBlocking {
        val store = JourneyStore(context)
        store.clearAll()
        save(a, withPhoto = true)
        save(b)
        save(c, withPhoto = true)

        val merged = store.merge(listOf("a", "b", "c"), now = 7_000L)
        assertNotNull(merged)
        val list = store.list()
        assertEquals(listOf(merged!!.id), list.map { it.id })
        assertEquals(2, list.single().photos.size)
        assertTrue(store.photoFile(merged.id, "p_a").exists())
        assertTrue(store.photoFile(merged.id, "p_c", thumbnail = true).exists())
        // 原始點：三趟接起來，趟與趟之間是暫停
        val segments = Track.parseSegments(File(dir, "${merged.id}.csv").readLines())
        assertEquals(3, segments.size)
        assertEquals(setOf("a", "b", "c"), store.listDeleted(now = 8_000L).map { it.journey.id }.toSet())

        // 還原原本的一趟不會動到合併的那趟
        store.restore("a")
        assertEquals(setOf(merged.id, "a"), store.list().map { it.id }.toSet())
        assertTrue(store.photoFile("a", "p_a").exists())
    }
}
