package com.charlie.weather.data

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** 刪除先進「最近刪除」，30 天內可以連同名稱、原始點與照片一起還原 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class JourneyTrashTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val dir = File(context.filesDir, "journeys")

    private fun saveSample(id: String): Journey {
        val points = (0..10).map { i -> TrackPoint(1_000_000L + i * 60_000L, 25.0 + i * 0.001, 121.5 + i * 0.001) }
        val j = Journey(id, points.first().time, points.last().time, 1.5, points, name = "週末烏來",
            photos = listOf(JourneyPhoto("p1", null, null)))
        dir.mkdirs()
        File(dir, "$id.json").writeText(Track.toJson(j).toString())
        File(dir, "$id.csv").writeText("raw")
        File(dir, "photos/$id").mkdirs()
        File(dir, "photos/$id/p1.jpg").writeText("jpg")
        return j
    }

    @Test
    fun deleteMovesToTrashAndRestoreBringsEverythingBack() = runBlocking {
        val store = JourneyStore(context)
        saveSample("a")
        store.delete("a", now = 5_000L)

        assertTrue(store.list().none { it.id == "a" })
        assertFalse(File(dir, "photos/a/p1.jpg").exists())
        val deleted = store.listDeleted(now = 6_000L)
        assertEquals(listOf("a"), deleted.map { it.journey.id })
        assertEquals(5_000L, deleted.single().deletedAt)

        store.restore("a")
        val back = store.list().single { it.id == "a" }
        assertEquals("週末烏來", back.name)
        assertEquals("raw", File(dir, "a.csv").readText())
        assertEquals("jpg", File(dir, "photos/a/p1.jpg").readText())
        assertTrue(store.listDeleted(now = 6_000L).isEmpty())
    }

    @Test
    fun expiredTrashIsPurgedAfter30Days() = runBlocking {
        val store = JourneyStore(context)
        saveSample("b")
        store.delete("b", now = 0L)
        val day = 24 * 60 * 60_000L
        assertEquals(1, store.listDeleted(now = 29 * day).size)
        assertTrue(store.listDeleted(now = 30 * day).isEmpty())
        assertFalse(File(dir, "trash/b").exists())
    }

    @Test
    fun purgeDeletesForGood() = runBlocking {
        val store = JourneyStore(context)
        saveSample("c")
        store.delete("c")
        store.purge("c")
        assertTrue(store.listDeleted().isEmpty())
        assertTrue(store.list().none { it.id == "c" })
    }

    @Test
    fun daysLeftCountsDown() {
        val day = 24 * 60 * 60_000L
        assertEquals(30, JourneyStore.trashDaysLeft(0L, 0L))
        assertEquals(29, JourneyStore.trashDaysLeft(0L, day))
        assertEquals(1, JourneyStore.trashDaysLeft(0L, 29 * day + 1))
    }
}
