package app.vynl

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.*
import android.widget.*
import app.vynl.Core.tr
import kotlin.math.roundToInt

const val BG = 0xFF121212.toInt()
const val DARK = 0xFF090909.toInt()
const val SURFACE = 0xFF292929.toInt()
const val GREEN = 0xFF1ED760.toInt()
const val SECONDARY = 0xFFB7B7B7.toInt()
const val WHITE = Color.WHITE
const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun Context.dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()
fun View.inset(x: Int, y: Int = 0) { setPadding(context.dp(x), context.dp(y), context.dp(x), context.dp(y)) }
fun View.surface(color: Int, radius: Int = 0) {
    background = GradientDrawable().apply {
        setColor(color)
        cornerRadius = context.dp(radius).toFloat()
    }
    clipToOutline = radius > 0
}
fun View.tap(action: () -> Unit) {
    foreground = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), null, android.graphics.drawable.ColorDrawable(WHITE))
    isFocusable = true
    setOnClickListener { action() }
}
fun LinearLayout.put(view: View, width: Int = MATCH, height: Int = WRAP, weight: Float = 0f, margin: Int = 0) {
    fun px(v: Int) = if (v < 0) v else context.dp(v)
    val gap = context.dp(margin)
    addView(view, LinearLayout.LayoutParams(px(width), px(height), weight).apply { setMargins(gap,gap,gap,gap) })
}
fun Context.row() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
fun Context.column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
fun Context.label(value: String, size: Int, color: Int = WHITE, bold: Boolean = false, lines: Int = 1) =
    TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif", Typeface.BOLD)
        maxLines = lines
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_VERTICAL
        includeFontPadding = false
    }

fun Context.art(song: Song, radius: Int = 4, ready: (Bitmap) -> Unit = {}) = ImageView(this).apply {
    scaleType = ImageView.ScaleType.CENTER_CROP
    surface(0xFF373737.toInt(), radius)
    setImageResource(android.R.drawable.ic_media_play)
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    Covers.show(this, song, ready)
}

fun Bitmap.shade(): Int {
    var r = 0; var g = 0; var b = 0
    for (i in 1..4) for (j in 1..4) {
        val c = getPixel(i * width / 5, j * height / 5)
        r += Color.red(c); g += Color.green(c); b += Color.blue(c)
    }
    return Color.rgb(20 + r / 36, 20 + g / 36, 20 + b / 36)
}

fun Activity.icon(key: String, color: Int = WHITE, size: Int = 24, action: (() -> Unit)? = null) =
    Symbol(this, key, color, size).apply {
        contentDescription = tr(key)
        if (action != null) tap(action)
        else importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

// A single 24-unit grid keeps transport and navigation icons aligned at any density.
class Symbol(context: Context, val key: String, private val tint: Int, private val size: Int) : View(context) {
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = tint
        style = Paint.Style.STROKE
        strokeWidth = 1.9f
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    override fun getAccessibilityClassName(): CharSequence = android.widget.Button::class.java.name
    override fun onDraw(c: Canvas) {
        val edge = context.dp(size).toFloat()
        c.translate((width - edge) / 2, (height - edge) / 2)
        c.scale(edge / 24, edge / 24)
        fun line(vararg points: Int) {
            val path = Path()
            path.moveTo(points[0].toFloat(), points[1].toFloat())
            for (i in 2 until points.size step 2) path.lineTo(points[i].toFloat(),points[i+1].toFloat())
            c.drawPath(path,pen)
        }
        fun solid() { pen.style = Paint.Style.FILL_AND_STROKE }
        pen.style = Paint.Style.STROKE
        when (key) {
            "home" -> {
                if (tint == WHITE) solid()
                line(3,10,12,3,21,10,21,21,15,21,15,13,9,13,9,21,3,21,3,10)
            }
            "library" -> { line(3,4,3,20); line(9,4,9,20); line(15,5,21,20) }
            "search" -> { c.drawCircle(10f,10f,7f,pen); line(15,15,21,21) }
            "pause" -> { solid(); c.drawRect(6f,5f,9f,19f,pen); c.drawRect(15f,5f,18f,19f,pen) }
            "play" -> { solid(); line(7,4,20,12,7,20,7,4) }
            "previous", "next" -> {
                if (key == "previous") c.scale(-1f,1f,12f,12f)
                solid(); line(5,5,16,12,5,19,5,5); line(19,5,19,19)
            }
            "like" -> { c.drawCircle(12f,12f,9f,pen); line(8,12,16,12); line(12,8,12,16) }
            "unlike" -> { solid(); c.drawCircle(12f,12f,9f,pen); pen.style = Paint.Style.STROKE
                pen.color = DARK; line(8,12,11,15,16,9); pen.color = tint }
            "close","clear" -> { line(6,6,18,18); line(6,18,18,6) }
            "back" -> line(4,9,12,17,20,9)
            "settings" -> {
                c.drawCircle(12f,12f,7.5f,pen)
                c.drawCircle(12f,12f,3f,pen)
                repeat(8) { line(12,2,12,4); c.rotate(45f,12f,12f) }
            }
            "more" -> { solid(); for (y in listOf(5f,12f,19f)) c.drawCircle(12f,y,0.7f,pen) }
            "queue" -> { line(3,5,21,5); line(3,12,21,12); line(3,19,14,19) }
            "shuffle" -> { line(3,6,6,6,16,18,21,18); line(18,15,21,18,18,21)
                line(3,18,6,18,9,14); line(14,9,16,6,21,6); line(18,3,21,6,18,9) }
            "repeat","repeat-one","repeat-all","repeat-off" -> {
                line(3,12,3,8,5,6,20,6); line(17,3,20,6,17,9)
                line(21,12,21,16,19,18,4,18); line(7,15,4,18,7,21)
                if (key == "repeat-one") line(10,11,12,10,12,14)
            }
            "share" -> { line(8,11,16,6); line(8,13,16,18)
                c.drawCircle(5f,12f,2.5f,pen); c.drawCircle(18f,5f,2.5f,pen); c.drawCircle(18f,19f,2.5f,pen) }
            "timer" -> { c.drawCircle(12f,12f,9f,pen); line(12,7,12,12,16,14) }
            "device" -> { c.drawRoundRect(6f,2f,18f,22f,2f,2f,pen); line(11,18,13,18) }
        }
    }
}
