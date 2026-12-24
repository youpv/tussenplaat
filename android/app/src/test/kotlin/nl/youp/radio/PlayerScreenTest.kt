package nl.youp.radio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.ImageButton
import android.widget.Switch
import android.widget.TextView
import androidx.core.view.allViews
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlertDialog

/** Layout and drawing run locally. No phone, network or actual media session. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "nl-rNL-w393dp-h850dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlayerScreenTest {
    @Test fun castingDuringSpotifyOffersBothTimingsAndCanBeDismissed() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        try {
            val activity = controller.get()
            val picker = RoomDialog(activity) { null }
            val choices = mutableListOf<Boolean>()
            fun open(): android.app.AlertDialog {
                picker.chooseTiming { choices += it }
                return ShadowAlertDialog.getLatestAlertDialog()
            }
            val dialog = open()
            val body = dialog.window!!.decorView
            val width = (344 * activity.resources.displayMetrics.density).toInt()
            body.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            body.layout(0, 0, width, body.measuredHeight)
            System.getenv("RADIO_RENDER_DIR")?.let {
                val image = Bitmap.createBitmap(width, body.height, Bitmap.Config.ARGB_8888)
                body.draw(Canvas(image))
                File(it, "android-cast-spotify.png").outputStream().use { out -> image.compress(Bitmap.CompressFormat.PNG, 100, out) }
            }
            dialog.cancel()
            assertTrue(choices.isEmpty())
            open().getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
            open().getButton(android.app.AlertDialog.BUTTON_NEGATIVE).performClick()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals(listOf(false, true), choices)
        } finally { controller.destroy() }
    }

    @Test fun artistsCanBeAddedAndAllowedAgainAndKeepSavedSongs() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        try {
            val activity = controller.get()
            val prefs = activity.settings
            val songs = listOf(SkippedSong("Ed Sheeran", "Perfect"))
            prefs.saveSkipped(songs)
            // A choice from a version with one switch per artist.
            prefs.edit().putBoolean("skip_ed_sheeran", false).apply()
            fun open() = activity.findViewById<View>(R.id.settings).run {
                performClick()
                org.robolectric.shadows.ShadowDialog.getLatestDialog()
            }
            val panel = open()
            fun views() = panel.window!!.decorView.allViews
            assertEquals(listOf("Ella Langley", "Taylor Swift", "Alex Warren", "Stella Lefty"), prefs.skippedArtists())
            val field = views().filterIsInstance<android.widget.EditText>().single()
            field.setText("  Racoon ")
            views().filterIsInstance<android.widget.Button>().single { it.text == "Toevoegen" }.performClick()
            field.setText("racoon")
            field.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_DONE)
            assertEquals(listOf("Ella Langley", "Taylor Swift", "Alex Warren", "Stella Lefty", "Racoon"), prefs.skippedArtists())
            views().single { it.contentDescription == "Ella Langley weer toestaan" }.performClick()
            assertEquals(listOf("Taylor Swift", "Alex Warren", "Stella Lefty", "Racoon"), prefs.skippedArtists())
            views().filterIsInstance<Switch>().single { it.text.contains("Temper City") }.apply {
                assertTrue(isChecked)
                performClick()
            }
            assertFalse(prefs.getBoolean(SKIP_BANDS_IL, true))
            assertEquals(songs, prefs.skippedSongs())
            panel.dismiss()
        } finally { controller.destroy() }
    }

    private fun renderSettings(name: String) {
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        try {
            val activity = controller.get()
            activity.settings.saveArtists(listOf("Ed Sheeran", "Een artiest met een heel lange naam en nog een toevoeging feat. Iemand Anders"))
            activity.findViewById<View>(R.id.settings).performClick()
            val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
            val scroll = dialog.window!!.decorView.allViews.filterIsInstance<android.widget.ScrollView>().first()
            val page = scroll.getChildAt(0)
            val density = activity.resources.displayMetrics.density
            for (w in listOf(393, 320)) {
                val width = (w * density).toInt()
                page.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                page.layout(0, 0, width, page.measuredHeight)
                for (view in page.allViews.filter { it.hasOnClickListeners() && it.visibility == View.VISIBLE && it.width > 0 })
                    assertTrue("$w ${(view as? TextView)?.text ?: view.contentDescription}", view.height >= 47 * density && view.width >= 47 * density)
                System.getenv("RADIO_RENDER_DIR")?.let {
                    val image = Bitmap.createBitmap(width, page.height, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(image)
                    canvas.drawColor(activity.getColor(R.color.ground))
                    page.draw(canvas)
                    File(it, "$name-$w.png").outputStream().use { out -> image.compress(Bitmap.CompressFormat.PNG, 100, out) }
                }
            }
            dialog.dismiss()
        } finally { controller.destroy() }
    }

    @Test fun settingsFitAndKeepLargeTargets() = renderSettings("android-settings")
    @Test @Config(qualifiers = "nl-rNL-w393dp-h850dp-night-xxhdpi")
    fun settingsFitInTheDark() = renderSettings("android-settings-night")

    @Test fun skipOfferIsExplicitReversibleAndUnavailableForProgrammes() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        try {
            val activity = controller.get()
            val offer = SkipOffer(activity)
            val button = activity.findViewById<TextView>(R.id.remember_skip)
            val song = NowPlaying(artist = "Herbie Hancock", title = "Rockit", buffering = false)
            offer.show(song)
            assertTrue(activity.settings.skippedSongs().isEmpty())
            assertEquals(View.VISIBLE, button.visibility)
            assertTrue(button.performClick())
            assertEquals(listOf(SkippedSong("Herbie Hancock", "Rockit")), activity.settings.skippedSongs())
            assertTrue(button.performClick())
            assertTrue(activity.settings.skippedSongs().isEmpty())
            offer.show(song.copy(artist = stations.first().name))
            assertEquals(View.GONE, button.visibility)
            offer.show(song.copy(filler = true, spotify = true))
            assertEquals(View.VISIBLE, button.visibility)
            offer.clear()
            assertEquals(View.VISIBLE, activity.findViewById<TextView>(R.id.picks).visibility)
        } finally { controller.destroy() }
    }

    @Test fun phonePlayerFitsEvenWhenCastingWithALongTitle() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        try {
            val activity = controller.get()
            val root = activity.findViewById<android.widget.ScrollView>(R.id.screen)
            activity.findViewById<TextView>(R.id.room_status).apply {
                visibility = View.VISIBLE
                text = "Speelt op Speaker boven"
            }
            activity.findViewById<View>(R.id.room_volume).visibility = View.VISIBLE
            activity.findViewById<android.widget.SeekBar>(R.id.room_level).progress = 37
            activity.findViewById<TextView>(R.id.room_percent).text = "37%"
            activity.findViewById<TextView>(R.id.title).text = "Het Zondagochtend Concert - AVROTROS"
            activity.findViewById<TextView>(R.id.artist).text = "NPO Klassiek"
            val density = activity.resources.displayMetrics.density
            root.setPadding(0, (36 * density).toInt(), 0, (36 * density).toInt())
            for ((w, h) in listOf(393 to 850, 411 to 840, 360 to 640)) {
                val width = (w * density).toInt()
                val height = (h * density).toInt()
                root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                root.layout(0, 0, width, height)
                System.getenv("RADIO_RENDER_DIR")?.let {
                    val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(image)
                    canvas.drawColor(activity.getColor(R.color.ground))
                    root.draw(canvas)
                    File(it, "android-cast-$w.png").outputStream().use { out -> image.compress(Bitmap.CompressFormat.PNG, 100, out) }
                }
                val content = root.getChildAt(0)
                assertFalse("screen $w x $h, content ${content.height / density}dp", root.canScrollVertically(1))
                assertTrue(content.bottom <= height - root.paddingBottom)
                assertTrue(activity.findViewById<View>(R.id.picks).bottom <= content.height)
            }
        } finally { controller.destroy() }
    }

    @Test fun castAndSleepAreSeparateAccessibleButtonsAndDiscoveryStartsHidden() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        try {
            val activity = controller.get()
            val root = activity.findViewById<View>(R.id.screen)
            val density = activity.resources.displayMetrics.density
            val width = (393 * density).toInt()
            val height = (850 * density).toInt()
            root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, width, height)
            val room = activity.findViewById<ImageButton>(R.id.room)
            val sleep = activity.findViewById<ImageButton>(R.id.sleep)
            assertEquals(activity.getString(R.string.room), room.contentDescription)
            assertEquals(activity.getString(R.string.sleep_timer), sleep.contentDescription)
            assertTrue(room.right <= sleep.left)
            assertTrue(room.width >= 48 * density && sleep.height >= 48 * density)
            assertEquals(View.GONE, activity.findViewById<TextView>(R.id.room_status).visibility)
            assertTrue(activity.findViewById<TextView>(R.id.picks).hasOnClickListeners())
            val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(image)
            canvas.drawColor(activity.getColor(R.color.ground))
            root.draw(canvas)
            assertNotEquals(activity.getColor(R.color.ground), image.getPixel(width / 2, height / 3))
            System.getenv("RADIO_RENDER_DIR")?.let {
                File(it, "android.png").outputStream().use { out -> image.compress(Bitmap.CompressFormat.PNG, 100, out) }
            }
        } finally { controller.destroy() }
    }
}
