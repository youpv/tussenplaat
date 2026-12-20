package nl.youp.radio

import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.children
import kotlin.math.min
import kotlin.math.roundToInt

/** Sleeve mark and colour per station, matching the station's vector icon. */
internal fun stationMark(id: String) = when (id) {
    "npo5" -> "5"
    "klassiek" -> "K"
    "radio10" -> "10"
    "sky" -> "S"
    else -> "2"
}

internal fun stationColor(id: String) = when (id) {
    "npo5" -> R.color.station_5
    "klassiek" -> R.color.station_klassiek
    "radio10" -> R.color.station_10
    "sky" -> R.color.station_sky
    else -> R.color.logo
}

internal fun Context.dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

/** The cover takes the remaining height. On a short screen keep the
 * station names and all actions, with scrolling reserved for large text. */
internal class PlayerScreen(context: Context, attrs: AttributeSet) : ScrollView(context, attrs) {
    private var compact = false

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val available = MeasureSpec.getSize(heightMeasureSpec) - paddingTop - paddingBottom
        val short = available < context.dp(656)
        if (compact != short) {
            compact = short
            for (tile in findViewById<LinearLayout>(R.id.stations).children) {
                tile.minimumHeight = context.dp(if (short) 48 else 86)
                (tile as LinearLayout).getChildAt(0).visibility = if (short) GONE else VISIBLE
                tile.getChildAt(1).setPadding(0, if (short) 0 else context.dp(6), 0, 0)
            }
            val art = findViewById<View>(R.id.cover).parent as View
            val lp = art.layoutParams as MarginLayoutParams
            lp.topMargin = context.dp(if (short) 6 else 14)
            lp.bottomMargin = lp.topMargin
            findViewById<TextView>(R.id.title).textSize = if (short) 22f else 28f
            val play = findViewById<View>(R.id.play).layoutParams
            play.height = context.dp(if (short) 64 else 84)
            play.width = play.height
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val cover = findViewById<View>(R.id.cover)
        cover.visibility = if (cover.measuredHeight < context.dp(64)) INVISIBLE else VISIBLE
    }
}

internal class Sleeve(context: Context, attrs: AttributeSet) : ImageView(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sideLimit = (resources.displayMetrics.density * 420).roundToInt()
    private val face = Typeface.create("sans-serif-black", Typeface.ITALIC)
    var filler = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    var stationId = "npo2"
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    init {
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, width, height, 16 * resources.displayMetrics.density)
            }
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // The player measures controls first. Only the space left between them
        // belongs to the sleeve, including when a cast or skip action appears.
        val available = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED)
            0 else MeasureSpec.getSize(heightMeasureSpec)
        val side = minOf(MeasureSpec.getSize(widthMeasureSpec), sideLimit, available)
        setMeasuredDimension(side, side)
    }

    override fun onDraw(canvas: Canvas) {
        if (drawable != null) {
            super.onDraw(canvas)
            return
        }
        // An oversized record sleeve is also the artwork for shows without cover metadata.
        val w = width.toFloat()
        val color = context.getColor(stationColor(stationId))
        val mark = stationMark(stationId)
        canvas.drawColor(color)
        val cx = w * .61f
        val cy = w * .58f
        paint.style = Paint.Style.FILL
        paint.color = 0xff18191d.toInt()
        canvas.drawCircle(cx, cy, .543f * w, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w * .0024f
        for (i in 0..28) {
            paint.color = if (i % 5 == 0) 0xff58575b.toInt() else 0xff343539.toInt()
            canvas.drawCircle(cx, cy, w * (.221f + i * .011f), paint)
        }
        paint.style = Paint.Style.FILL
        paint.color = 0xfff7f7f5.toInt()
        canvas.drawCircle(cx, cy, .197f * w, paint)
        paint.typeface = face
        paint.textAlign = Paint.Align.CENTER
        paint.color = color
        paint.textSize = w * (if (!filler && mark.length > 1) .25f else .34f)
        val baseline = cy + (if (!filler && mark.length > 1) .09f else .12f) * w
        canvas.drawText(if (filler) "R" else mark, cx - .013f * w, baseline, paint)
        paint.color = 0xff18191d.toInt()
        canvas.drawCircle(cx, cy, w * .014f, paint)
    }
}

internal class TuningScale(context: Context, attrs: AttributeSet) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val density = resources.displayMetrics.density
    private var fraction = 1f
    private var rightToLeft = true

    fun update(state: NowPlaying, lookahead: Int) {
        rightToLeft = !state.filler && !state.buffering
        val next = when {
            state.filler -> state.elapsed.toFloat() / maxOf(1, state.total)
            state.buffering -> state.buffered.toFloat() / (lookahead * 1000)
            state.delay < 1000 -> 1f
            else -> 1f - state.delay.toFloat() / maxOf(60_000, ((state.delay / 60_000) + 1) * 60_000)
        }
        fraction = next.coerceIn(0f, 1f)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val ticks = ((width / density / 5).toInt() / 5 * 5).coerceAtLeast(5)
        val inset = density * 2
        val y = height / 2f
        val playhead = inset + fraction * (width - 2*inset)
        val ink = context.getColor(R.color.muted)
        val pale = context.getColor(R.color.line)
        for (i in 0..ticks) {
            val x = inset + i * (width - 2*inset) / ticks
            if (kotlin.math.abs(x - playhead) < density * 4) continue
            val h = density * (if (i % 10 == 0) 10 else if (i % 5 == 0) 7 else 4)
            paint.strokeWidth = density * 1.4f
            paint.color = if ((x >= playhead) == rightToLeft || i % 5 == 0) ink else pale
            canvas.drawLine(x, y-h, x, y+h, paint)
        }
        paint.strokeWidth = density * 3
        paint.color = context.getColor(R.color.accent)
        canvas.drawLine(playhead, y - 16*density, playhead, y + 16*density, paint)
    }
}
