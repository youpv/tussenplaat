package nl.youp.radio

import android.app.AlertDialog
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "nl-rNL-w393dp-h850dp-xxhdpi")
class ProgrammeGuideTest {
    private val page = requireNotNull(javaClass.getResource("/npo2-saturday.html")).readText()
    private val station = stations.first()
    private val programme = "Spijkers Met Koppen"

    @Test fun scheduledShowRemainsSelectedAcrossRestartsAndStaleGuides() {
        val app = RuntimeEnvironment.getApplication()
        val cache = ProgrammeGuide(app, station)
        val time = Instant.parse("2026-12-19T11:15:00Z").toEpochMilli()
        cache.cacheDay(npoSchedule(page), time)
        cache.ignored = setOf("Spijkers met koppen")
        val reopened = ProgrammeGuide(app, station)
        val choices = reopened.choices(time)
        assertEquals(programme, choices.first())
        assertEquals(1, choices.count { it.equals(programme, true) })
        assertEquals(7_200_000L, reopened.selected(time).single().run { endMs - startMs })
        assertEquals(Programme("Spijkers met koppen"), reopened.selected(time + 86_400_000L).single())
        assertTrue(ProgrammeGuide(app, station.copy(id = "other")).ignored.isEmpty())
    }

    @Test fun radio2GuideUsesAmsterdamTimeAndIncludesMidnight() {
        val scheduled = npoSchedule(page)
        assertEquals(8, scheduled.size)
        val show = scheduled.single { it.name == programme }
        assertEquals(Instant.parse("2026-12-19T11:00:00Z").toEpochMilli(), show.startMs)
        assertEquals(Instant.parse("2026-12-19T13:00:00Z").toEpochMilli(), show.endMs)
        assertEquals(Instant.parse("2026-12-19T23:00:00Z").toEpochMilli(), scheduled.last().endMs)
        val summer = npoSchedule(page.replace("19-12-2026", "19-07-2026"))
        assertEquals(Instant.parse("2026-07-19T10:00:00Z").toEpochMilli(),
            summer.single { it.name == programme }.startMs)
        assertTrue(runCatching { npoSchedule(page.replace("12:00 - 14:00", "12:00 - 15:00")) }.isFailure)
        assertTrue(runCatching { npoSchedule("<html>Geen gegevens</html>") }.isFailure)
    }

    private fun find(view: View, label: String): TextView? {
        if (view is TextView && view.text.toString().startsWith(label)) return view
        if (view is ViewGroup) for (i in 0 until view.childCount)
            find(view.getChildAt(i), label)?.let { return it }
        return null
    }

    @Test fun selectingAndRemovingAShowKeepsOtherFiltersIntact() {
        val app = RuntimeEnvironment.getApplication()
        val guide = ProgrammeGuide(app, station)
        val before = Options(app.settings)
        assertTrue(guide.ignored.isEmpty())
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        try {
            controller.get().findViewById<View>(R.id.settings).performClick()
            val panel = org.robolectric.shadows.ShadowDialog.getLatestDialog()
            val root = panel.window!!.decorView
            val button = requireNotNull(find(root, "Programma’s"))
            fun choose(save: Boolean) {
                button.performClick()
                val picker = ShadowAlertDialog.getLatestAlertDialog()
                val list = picker.listView
                val index = (0 until list.count).single { list.getItemAtPosition(it).toString() == programme }
                list.setSelection(index)
                shadowOf(android.os.Looper.getMainLooper()).idle()
                assertEquals(programme in guide.ignored, list.isItemChecked(index))
                val row = requireNotNull(list.getChildAt(index - list.firstVisiblePosition))
                list.performItemClick(row, index, list.getItemIdAtPosition(index))
                picker.getButton(if (save) AlertDialog.BUTTON_POSITIVE else AlertDialog.BUTTON_NEGATIVE).performClick()
                shadowOf(android.os.Looper.getMainLooper()).idle()
            }
            choose(false)
            assertTrue(guide.ignored.isEmpty())
            choose(true)
            assertEquals(setOf(programme), ProgrammeGuide(app, station).ignored)
            assertTrue(button.let { it as TextView }.text.contains(programme))
            assertEquals(before, Options(app.settings))
            assertEquals(listOf(Programme(programme)), guide.selected())
            choose(true)
            assertTrue(guide.ignored.isEmpty())
            assertEquals(before, Options(app.settings))
            panel.dismiss()
        } finally {
            controller.destroy()
        }
    }
}
