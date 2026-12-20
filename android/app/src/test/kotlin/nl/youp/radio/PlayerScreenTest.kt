package nl.youp.radio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.ImageButton
import android.widget.TextView
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Layout and drawing run locally. No phone, network or actual media session. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "nl-rNL-w393dp-h850dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlayerScreenTest {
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
