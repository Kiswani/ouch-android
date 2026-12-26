package dev.ouch

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import java.io.ByteArrayOutputStream

internal fun Context.dpf(v: Number) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics)
internal fun Context.dp(v: Number) = dpf(v).toInt()

/** Ouch's colours, light and dark, following the phone. */
internal class Ink(c: Context) {
    val dark = (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    private fun p(light: Long, night: Long) = (if (dark) night else light).toInt()
    val text = p(0xFF0E0E12, 0xFFF5F5F9); val quiet = p(0xFF5F5F6B, 0xFFA9A9B7); val sheet = p(0xFFFFFFFF, 0xFF1B1B21); val well = p(0xFFF1F1F5, 0xFF2B2B34)
    val field = p(0xFFF6F6F9, 0xFF121217); val line = p(0x241E1E46, 0x24FFFFFF); val link = p(0xFF3A47E0, 0xFFA0A9FF); val ring = p(0xFF4857FC, 0xFF7C88FF); val bad = p(0xFFB3261E, 0xFFFF8F85)
    val main = if (dark) intArrayOf(0xFFFFFFFF.toInt(), 0xFFDEDEE6.toInt()) else intArrayOf(0xFF34343E.toInt(), 0xFF0E0E12.toInt()); val onMain = p(0xFFFFFFFF, 0xFF0E0E12)
    val plain = if (dark) intArrayOf(0xFF383842.toInt(), 0xFF2B2B36.toInt()) else intArrayOf(0xFFFFFFFF.toInt(), 0xFFF4F4F8.toInt())
}

/** Ouch's typefaces, from the kit's own files. The system font is used if one can't be read. */
internal object Face {
    private val kept = HashMap<String, Typeface>()
    private fun get(c: Context, name: String, or: Typeface) = kept.getOrPut(name) { runCatching { Typeface.createFromAsset(c.assets, "ouch/$name.ttf") }.getOrDefault(or) }
    fun display(c: Context) = get(c, "FunnelDisplay-ExtraBold", Typeface.DEFAULT_BOLD)
    fun body(c: Context) = get(c, "FunnelSans-Regular", Typeface.DEFAULT)
    fun semi(c: Context) = get(c, "FunnelSans-SemiBold", Typeface.DEFAULT_BOLD)
    fun serif(c: Context) = get(c, "InstrumentSerif-Italic", Typeface.create(Typeface.SERIF, Typeface.ITALIC))
}

internal object Art {
    private val kept = HashMap<Int, Bitmap?>()
    fun get(c: Context, id: Int): Bitmap? = kept.getOrPut(id) { runCatching { BitmapFactory.decodeResource(c.resources, id) }.getOrNull() }
}

internal fun fill(colors: IntArray, radius: Float, stroke: Int = 0, width: Int = 0) =
    GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors).apply { cornerRadius = radius; if (width > 0) setStroke(width, stroke) }
internal fun fill(color: Int, radius: Float, stroke: Int = 0, width: Int = 0) = fill(intArrayOf(color, color), radius, stroke, width)

/** The sheet's background: a little warmth in one corner, or the painted silk for an ending. */
internal class Backdrop(private val c: Context, private val ink: Ink, private val silk: Boolean, private val top: Float, private val bottom: Float) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val path = Path()
    override fun onBoundsChange(b: Rect) { path.reset(); path.addRoundRect(RectF(b), floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom), Path.Direction.CW) }
    override fun getOutline(o: Outline) { if (bottom > 0) o.setRoundRect(bounds, top) else o.setRoundRect(bounds.left, bounds.top, bounds.right, bounds.bottom + top.toInt(), top) }
    override fun draw(g: Canvas) {
        val b = bounds; val w = b.width().toFloat(); val h = b.height().toFloat()
        g.save(); g.translate(b.left.toFloat(), b.top.toFloat())
        paint.shader = null; paint.color = ink.sheet; g.drawPath(path, paint)
        g.clipPath(path)
        if (!silk) {
            glow(g, w * .96f, -h * .04f, w * .66f, 0xFFB378, if (ink.dark) .20f else .42f)
            glow(g, w * 1.08f, h * .24f, w * .42f, 0x707AFF, if (ink.dark) .26f else .22f)
        } else if (ink.dark) {
            val r = maxOf(w, h)
            glow(g, w * .98f, h * .12f, r * .62f, 0xFF9A50, .58f); glow(g, w * .86f, h * .56f, r * .52f, 0xF0709F, .42f); glow(g, w * 1.02f, h * .98f, r * .66f, 0x5563FF, .66f)
        } else Art.get(c, R.drawable.ouch_silk)?.let { s ->
            val k = maxOf(w / s.width, h / s.height); val sw = s.width * k; val sh = s.height * k
            paint.color = Color.BLACK; g.drawBitmap(s, null, RectF((w - sw) / 2, (h - sh) / 2, (w + sw) / 2, (h + sh) / 2), paint)
        }
        g.restore()
    }
    private fun glow(g: Canvas, x: Float, y: Float, r: Float, rgb: Int, a: Float) {
        fun at(k: Float) = ((a * k * 255).toInt() shl 24) or rgb
        paint.color = Color.BLACK; paint.shader = RadialGradient(x, y, r, intArrayOf(at(1f), at(.42f), at(0f)), floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP)
        g.drawPath(path, paint); paint.shader = null
    }
    override fun setAlpha(a: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Circles the picked spot on the screenshot, and cuts a close-up of it for the sheet. */
internal object Marker {
    fun ring(g: Canvas, r: RectF, radius: Float, line: Float, halo: Boolean) {
        val round = minOf(radius, r.width() / 2, r.height() / 2); val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        if (halo) { p.strokeWidth = line * 1.6f; p.color = 0xE6FFFFFF.toInt(); g.drawRoundRect(r, round, round, p) }
        p.strokeWidth = line; p.color = Color.BLACK
        p.shader = LinearGradient(r.left, r.top, r.right, r.bottom, intArrayOf(0xFFFF9A50.toInt(), 0xFFF0709F.toInt(), 0xFF5563FF.toInt()), floatArrayOf(0f, .48f, 1f), Shader.TileMode.CLAMP)
        g.drawRoundRect(r, round, round, p)
    }

    /** [spot] is in window pixels; [width] is the window's width. */
    fun mark(c: Context, jpeg: ByteArray, spot: RectF?, width: Int): Pair<ByteArray, Bitmap?> {
        val img = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inMutable = true }) ?: return jpeg to null
        val k = img.width.toFloat() / width; val d = c.dpf(1) * k; val out = c.dp(62)
        val r = spot?.let { RectF(it.left * k - 6 * d, it.top * k - 6 * d, it.right * k + 6 * d, it.bottom * k + 6 * d).apply { if (!intersect(3 * d, 3 * d, img.width - 3 * d, img.height - 3 * d)) setEmpty() } }?.takeIf { it.width() > 4 && it.height() > 4 }
        val side = if (r == null) minOf(img.width, img.height).toFloat() else minOf(maxOf(minOf(r.width(), 420 * d) + 36 * d, 150 * d), img.width.toFloat(), img.height.toFloat())
        val x = if (r == null) 0f else (r.left + minOf(r.width(), 420 * d) / 2 - side / 2).coerceIn(0f, img.width - side)
        val y = if (r == null) 0f else (r.centerY() - side / 2).coerceIn(0f, img.height - side)
        val close = Bitmap.createBitmap(out, out, Bitmap.Config.ARGB_8888); val f = out / side
        Canvas(close).apply {
            drawBitmap(img, Rect(x.toInt(), y.toInt(), (x + side).toInt(), (y + side).toInt()), Rect(0, 0, out, out), Paint(Paint.FILTER_BITMAP_FLAG))
            if (r != null) ring(this, RectF((r.left - x) * f, (r.top - y) * f, (r.right - x) * f, (r.bottom - y) * f), 16 * d * f, maxOf(4 * d * f, c.dpf(2.4)), true)
        }
        if (r == null) return jpeg to close
        ring(Canvas(img), r, 16 * d, 4 * d, true)
        return ByteArrayOutputStream().also { img.compress(Bitmap.CompressFormat.JPEG, 72, it) }.toByteArray() to close
    }
}
