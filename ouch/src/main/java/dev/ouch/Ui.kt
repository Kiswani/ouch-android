package dev.ouch

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.sqrt

/** A button's icon, drawn, so it's crisp at any size. */
private class Glyph(c: Context, private val kind: Char, private val ink: Ink) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink.text; style = Paint.Style.STROKE; strokeWidth = c.dpf(2.2); strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    init { background = fill(ink.well, c.dpf(18)); isClickable = true; isFocusable = true }
    override fun onDraw(g: Canvas) {
        val m = width / 2f; val s = context.dpf(4.6)
        when (kind) {
            'x' -> { g.drawLine(m - s, m - s, m + s, m + s, p); g.drawLine(m + s, m - s, m - s, m + s, p) }
            '<' -> { g.drawLine(m + s * .5f, m - s, m - s * .6f, m, p); g.drawLine(m - s * .6f, m, m + s * .5f, m + s, p) }
            else -> { val t = if (kind == '^') -1 else 1; g.drawLine(m, m - s * 1.1f, m, m + s * 1.1f, p); g.drawLine(m - s, m + t * s * .15f, m, m + t * s * 1.15f, p); g.drawLine(m + s, m + t * s * .15f, m, m + t * s * 1.15f, p) }
        }
    }
}

/** The bandage on the Report button. */
private class Bandage(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(g: Canvas) {
        val u = width / 20f; g.save(); g.rotate(-45f, width / 2f, height / 2f)
        p.color = Color.WHITE; g.drawRoundRect(RectF(.6f * u, 5.6f * u, 19.4f * u, 14.4f * u), 4.4f * u, 4.4f * u, p)
        p.color = 0x290E0E12; g.drawRect(6.4f * u, 5.6f * u, 13.6f * u, 14.4f * u, p)
        p.color = 0xFF0E0E12.toInt(); for (x in listOf(8.6f, 11.4f)) for (y in listOf(8.4f, 11.6f)) g.drawCircle(x * u, y * u, .8f * u, p)
        g.restore()
    }
}

internal object Ui {
    private const val BUTTON_TAG = "ouch-button"
    private const val QUIET_MS = 5 * 60_000L
    private var draft: Draft? = null
    private var dialog: Dialog? = null
    private var picking: View? = null
    private var lastSent = 0L

    private class Draft(val shot: ByteArray?, val width: Int) { var text = ""; var picked: Picked? = null; var marked: ByteArray? = shot; var closeUp: Bitmap? = null; @Volatile var logs: List<LogLine>? = null }
    private fun Draft.mark(c: Context) { shot?.let { val (m, z) = Marker.mark(c, it, picked?.rect, width); marked = m; closeUp = z } }

    private fun still(c: Context) = Settings.Global.getFloat(c.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    private fun after() = if (Ouch.reporter["email"].isNullOrEmpty()) "It’s on the list." else "You’ll hear when it’s fixed."
    private fun lp(w: Int = MATCH_PARENT, h: Int = WRAP_CONTENT, top: Int = 0, weight: Float = 0f) = LinearLayout.LayoutParams(w, h, weight).apply { topMargin = top }
    private fun Context.words(t: CharSequence, size: Float, face: Typeface, color: Int) = TextView(this).apply { text = t; textSize = size; typeface = face; setTextColor(color); includeFontPadding = false }
    private fun Context.glyph(kind: Char, ink: Ink, label: String, act: () -> Unit) = Glyph(this, kind, ink).apply { contentDescription = label; setOnClickListener { act() } }
    private fun Context.main(t: String, ink: Ink, act: () -> Unit) = words(t, 17.5f, Face.semi(this), ink.onMain).apply { gravity = Gravity.CENTER; background = fill(ink.main, dpf(18)); elevation = dpf(3); isClickable = true; isFocusable = true; setOnClickListener { act() } }
    private fun Context.plain(t: String, ink: Ink, size: Float, radius: Int, act: () -> Unit) = words(t, size, Face.semi(this), ink.text).apply { gravity = Gravity.CENTER; background = fill(ink.plain, dpf(radius), ink.line, dp(1).coerceAtLeast(1)); isClickable = true; isFocusable = true; setOnClickListener { act() } }
    private fun Context.brand(ink: Ink): View {
        if (!Ouch.branded) return words("Report a problem", 16f, Face.semi(this), ink.text)
        return LinearLayout(this).apply {
            contentDescription = "Ouch"; isBaselineAligned = false; gravity = Gravity.BOTTOM
            addView(words("Ouch", 25f, Face.display(context), ink.text).apply { letterSpacing = -.025f; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO })
            addView(ImageView(context).apply { setImageBitmap(Art.get(context, R.drawable.ouch_bang)); adjustViewBounds = true }, LinearLayout.LayoutParams(WRAP_CONTENT, dp(18)).apply { leftMargin = dp(1.5); bottomMargin = dp(5.2) })
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    fun attachButton(a: Activity) {
        val root = a.window?.decorView as? ViewGroup ?: return
        if (root.findViewWithTag<View>(BUTTON_TAG) != null) return
        val b = LinearLayout(a).apply {
            tag = BUTTON_TAG; gravity = Gravity.CENTER_VERTICAL
            addView(Bandage(a), LinearLayout.LayoutParams(a.dp(18), a.dp(18)).apply { rightMargin = a.dp(8) })
            addView(a.words("Report", 15.5f, Face.semi(a), Color.WHITE))
            background = fill(intArrayOf(0xFF34343E.toInt(), 0xFF0E0E12.toInt()), a.dpf(23), 0x2EFFFFFF, 1)
            setPadding(a.dp(16), 0, a.dp(19), 0); elevation = a.dpf(8)
            contentDescription = "Report a problem"; isFocusable = true
            setOnClickListener { showReport(a) }
        }
        val at = FrameLayout.LayoutParams(WRAP_CONTENT, a.dp(46), Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, a.dp(16), a.dp(48)) }
        var dx = 0f; var dy = 0f; var moved = false
        b.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { dx = v.x - e.rawX; dy = v.y - e.rawY; moved = false }
                MotionEvent.ACTION_MOVE -> { if (moved || kotlin.math.abs(e.rawX + dx - v.x) > a.dp(6) || kotlin.math.abs(e.rawY + dy - v.y) > a.dp(6)) { moved = true; v.x = e.rawX + dx; v.y = e.rawY + dy } }
                MotionEvent.ACTION_UP -> if (!moved) v.performClick()
            }
            true
        }
        root.addView(b, at)
    }
    private fun button(a: Activity, shown: Boolean) { (a.window?.decorView as? ViewGroup)?.findViewWithTag<View>(BUTTON_TAG)?.visibility = if (shown) View.VISIBLE else View.INVISIBLE }

    fun showReport(a: Activity) {
        if (a.isFinishing || dialog != null || picking != null || draft != null) return
        val width = a.window?.decorView?.width ?: return
        val logs = arrayOfNulls<List<LogLine>>(1); val read = Thread { logs[0] = Capture.recentLogs() }.apply { start() } // before our own window adds to the log
        draft = Draft(null, width) // taken, so a second shake waits
        Screenshot.capture(a) { shot -> read.join(400); draft = Draft(shot, width).also { it.logs = logs[0]; it.mark(a) }; openSheet(a) }
    }

    /** The app's screen was closed or turned while the sheet was up. */
    fun forget(a: Activity) { val d = dialog ?: return; if (d.ownerActivity === a) { runCatching { d.dismiss() }; dialog = null; draft = null } }

    private fun openSheet(a: Activity) {
        val s = draft ?: return
        if (a.isFinishing) { draft = null; return }
        val d = Dialog(a, android.R.style.Theme_Translucent_NoTitleBar); d.setOwnerActivity(a); dialog = d
        val ink = Ink(a)
        val sheet = FrameLayout(a).apply { isClickable = true; clipToOutline = true }
        val root = FrameLayout(a).apply { setOnClickListener { d.cancel() } }
        val wide = minOf(a.resources.displayMetrics.widthPixels, a.dp(480))
        root.addView(sheet, FrameLayout.LayoutParams(wide, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        var bottom = 0
        root.setOnApplyWindowInsetsListener { _, i ->
            val top: Int
            if (Build.VERSION.SDK_INT >= 30) { bottom = maxOf(i.getInsets(WindowInsets.Type.ime()).bottom, i.getInsets(WindowInsets.Type.systemBars()).bottom); top = i.getInsets(WindowInsets.Type.systemBars()).top }
            else @Suppress("DEPRECATION") { bottom = i.systemWindowInsetBottom; top = i.systemWindowInsetTop }
            sheet.setPadding(0, 0, 0, bottom); root.setPadding(0, top + a.dp(8), 0, 0)
            i
        }
        d.window?.apply {
            setLayout(MATCH_PARENT, MATCH_PARENT); setBackgroundDrawableResource(android.R.color.transparent)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND); setDimAmount(.36f)
            @Suppress("DEPRECATION") setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            if (Build.VERSION.SDK_INT >= 30) setDecorFitsSystemWindows(false)
            else @Suppress("DEPRECATION") { decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION }
            addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS); @Suppress("DEPRECATION") run { statusBarColor = Color.TRANSPARENT; navigationBarColor = Color.TRANSPARENT }
        }
        val page = Page(a, d, sheet, ink, s)
        d.setOnCancelListener { draft = null }
        d.setOnDismissListener { if (dialog === d) dialog = null; if (picking == null) button(a, true) }
        d.setOnKeyListener { _, code, e -> if (code == android.view.KeyEvent.KEYCODE_BACK && page.inside) { if (e.action == android.view.KeyEvent.ACTION_UP) page.write(); true } else false }
        d.setContentView(root); button(a, false); page.write()
        d.show()
        if (!still(a)) { sheet.translationY = a.dpf(360); sheet.animate().translationY(0f).setDuration(320).setInterpolator(DecelerateInterpolator(2f)).start() }
    }

    private class Page(val a: Activity, val d: Dialog, val sheet: FrameLayout, val ink: Ink, val s: Draft) {
        var inside = false
        private fun turn(v: View, silk: Boolean = false) { sheet.removeAllViews(); sheet.background = Backdrop(a, ink, silk, a.dpf(30), 0f); sheet.addView(v) }
        private fun column() = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; clipToPadding = false; clipChildren = false; setPadding(a.dp(20), a.dp(22), a.dp(20), a.dp(16)) }
        private fun title(t: String, size: Float) = a.words(t, size, Face.display(a), ink.text).apply { letterSpacing = -.025f; if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true }
        private fun keys(v: View, up: Boolean) { val m = a.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager; if (up) m.showSoftInput(v, InputMethodManager.SHOW_IMPLICIT) else m.hideSoftInputFromWindow(v.windowToken, 0) }

        fun write() {
            inside = false
            val col = column()
            col.addView(LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; addView(a.brand(ink)); addView(View(a), lp(0, 1, weight = 1f)); addView(a.glyph('x', ink, "Close") { d.cancel() }, LinearLayout.LayoutParams(a.dp(36), a.dp(36))) })
            col.addView(title(if (Ouch.branded) "Where does it hurt?" else "What went wrong?", 33f).apply { maxLines = 1; if (Build.VERSION.SDK_INT >= 26) setAutoSizeTextTypeUniformWithConfiguration(20, 33, 1, android.util.TypedValue.COMPLEX_UNIT_SP) }, lp(h = a.dp(42), top = a.dp(12)))

            // What it's about: a close-up with the tapped thing circled, its own words, and where it is.
            val row = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; background = fill(ink.well, a.dpf(20)); setPadding(a.dp(9), a.dp(9), a.dp(10), a.dp(9)); minimumHeight = a.dp(80) }
            s.closeUp?.let { z -> row.addView(ImageView(a).apply { setImageBitmap(z); scaleType = ImageView.ScaleType.CENTER_CROP; background = fill(ink.well, a.dpf(13)); clipToOutline = true; foreground(ink) }, LinearLayout.LayoutParams(a.dp(62), a.dp(62)).apply { rightMargin = a.dp(13) }) }
            row.addView(LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                addView(a.words(s.picked?.label ?: if (s.picked == null) "The whole screen" else "This spot", 17f, Face.semi(a), ink.text).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                addView(a.words(Device.screenTitle(a)?.let { "On $it" } ?: "In ${Device.appName(a)}", 14.5f, Face.body(a), ink.quiet).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, lp(top = a.dp(4)))
            }, lp(0, weight = 1f))
            row.addView(a.plain(if (s.picked == null) "Point at it" else "Change", ink, 15f, 13) { keys(sheet, false); d.dismiss(); pick(a) }.apply { setPadding(a.dp(15), 0, a.dp(15), 0) }, LinearLayout.LayoutParams(WRAP_CONTENT, a.dp(38)).apply { leftMargin = a.dp(8) })
            col.addView(row, lp(top = a.dp(12)))

            val field = EditText(a).apply {
                setText(s.text); setSelection(s.text.length); hint = "Say it in your own words"; textSize = 18f; typeface = Face.body(a); setTextColor(ink.text); setHintTextColor(ink.quiet); gravity = Gravity.TOP; id = View.generateViewId()
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                setPadding(a.dp(16), a.dp(14), a.dp(16), a.dp(12))
                val dress = { on: Boolean -> background = fill(ink.field, a.dpf(20), if (on) ink.ring else ink.line, if (on) a.dp(2) else a.dp(1)) }
                dress(true); setOnFocusChangeListener { _, on -> dress(on) }
            }
            col.addView(field, lp(h = a.dp(96), top = a.dp(12)))

            val lead = if (s.shot == null) "With the logs. " else "With the screenshot and the logs. "; val link = "See what’s sent"
            col.addView(a.words(SpannableString(lead + link).apply { setSpan(ForegroundColorSpan(ink.link), lead.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); setSpan(Heavy(Face.semi(a)), lead.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }, 14f, Face.body(a), ink.quiet).apply { setPadding(0, a.dp(14), 0, a.dp(13)); isClickable = true; setOnClickListener { keys(field, false); contents() } })
            val status = a.words("", 14f, Face.body(a), ink.bad).apply { visibility = View.GONE; setPadding(0, 0, 0, a.dp(10)); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
            col.addView(status)

            val label = a.words("Send it", 17.5f, Face.semi(a), ink.onMain)
            val spin = ProgressBar(a).apply { visibility = View.GONE; indeterminateTintList = android.content.res.ColorStateList.valueOf(ink.onMain) }
            val send = LinearLayout(a).apply { gravity = Gravity.CENTER; background = fill(ink.main, a.dpf(18)); isFocusable = true; addView(spin, LinearLayout.LayoutParams(a.dp(18), a.dp(18)).apply { rightMargin = a.dp(9) }); addView(label) }
            fun ready(on: Boolean) { send.isEnabled = on; send.alpha = if (on) 1f else .35f; send.elevation = if (on) a.dpf(3) else 0f }
            ready(s.text.trim().length >= 3)
            field.addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(e: Editable) { s.text = e.toString(); if (spin.visibility == View.GONE) ready(s.text.trim().length >= 3) }
                override fun beforeTextChanged(c: CharSequence?, x: Int, y: Int, z: Int) {}
                override fun onTextChanged(c: CharSequence?, x: Int, y: Int, z: Int) {}
            })
            send.setOnClickListener {
                send.isEnabled = false; spin.visibility = View.VISIBLE; label.text = "Sending"; status.visibility = View.GONE
                Sender.send(s.text.trim(), s.picked, s.marked, s.logs) { r ->
                    r.onSuccess { sent ->
                        val now = System.currentTimeMillis(); val again = now - lastSent < QUIET_MS; lastSent = now
                        if (dialog !== d) return@onSuccess // closed while it was on its way: it still arrived
                        keys(field, false); draft = null
                        if (again) { d.dismiss(); banner(a, sent.ref) } else ending(sent.ref)
                    }.onFailure { e -> spin.visibility = View.GONE; label.text = "Try again"; ready(true); status.text = e.message?.takeIf { it.isNotBlank() && !it.contains("ouch.dev") } ?: "That didn’t go through. Check your connection."; status.visibility = View.VISIBLE }
                }
            }
            col.addView(send, lp(h = a.dp(54)))
            turn(ScrollView(a).apply { isVerticalScrollBarEnabled = false; addView(col) })
            field.requestFocus(); field.postDelayed({ keys(field, true) }, 220)
        }

        private fun ImageView.foreground(ink: Ink) { if (Build.VERSION.SDK_INT >= 23) foreground = fill(Color.TRANSPARENT, a.dpf(13), ink.line, a.dp(1).coerceAtLeast(1)) }

        /** Everything the report carries, in words anyone can follow. */
        fun contents() {
            inside = true
            val col = column()
            col.addView(LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; addView(a.glyph('<', ink, "Back") { write() }, LinearLayout.LayoutParams(a.dp(36), a.dp(36)).apply { rightMargin = a.dp(10) }); addView(title("What’s sent", 25f)) })
            val list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(0, a.dp(12), 0, a.dp(12)) }
            fun part(t: String, note: String?, body: View, bh: Int = WRAP_CONTENT, bw: Int = MATCH_PARENT) {
                list.addView(a.words(t, 17f, Face.semi(a), ink.text), lp(top = if (list.childCount == 0) 0 else a.dp(24)))
                note?.let { list.addView(a.words(it, 14.5f, Face.body(a), ink.quiet), lp(top = a.dp(4))) }
                list.addView(body, lp(bw, bh, a.dp(9)))
            }
            fun lines(l: List<String>) = a.words(l.joinToString("\n") { it.lineSequence().first().take(160) }, 12f, Typeface.MONOSPACE, ink.text).apply { setLineSpacing(a.dpf(4), 1f); background = fill(ink.well, a.dpf(16)); setPadding(a.dp(13), a.dp(13), a.dp(13), a.dp(13)) }
            s.marked?.let { m -> BitmapFactory.decodeByteArray(m, 0, m.size)?.let { b -> val h = minOf(a.dp(300), a.dp(330) * b.height / b.width); part("The screenshot", "Passwords and private parts are blacked out.", ImageView(a).apply { setImageBitmap(b); scaleType = ImageView.ScaleType.FIT_XY; background = fill(ink.well, a.dpf(16)); clipToOutline = true; foreground(ink) }, h, h * b.width / b.height) } }
            part("This device", null, a.words(listOfNotNull("${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}", "Android ${Build.VERSION.RELEASE}", Device.version(a)?.let { v -> "${Device.appName(a)} $v" + (Device.build(a)?.let { " ($it)" } ?: "") }).joinToString(", "), 15f, Face.body(a), ink.text))
            val calls = Capture.network.all().takeLast(60).asReversed()
            if (calls.isNotEmpty()) part(if (calls.size == 1) "The last request" else "The last ${calls.size} requests", "The address, the result and how long it took. Never what was in it.", lines(calls.map { "${it.method} ${it.url}  ${if (it.status == 0) "failed" else it.status}" }))
            val logs = (s.logs ?: Capture.recentLogs()).asReversed()
            if (logs.isNotEmpty()) part(if (logs.size == 1) "The last log line" else "The last ${logs.size} log lines", "What the app wrote to its log.", lines(logs.map { it.message }))
            col.addView(ScrollView(a).apply { isVerticalScrollBarEnabled = false; addView(list) }, lp(h = (a.resources.displayMetrics.heightPixels * .68f).toInt()))
            turn(col)
        }

        /** The ending: he felt that one. */
        fun ending(ref: String) {
            inside = false
            val box = FrameLayout(a).apply { minimumHeight = a.dp(if (Ouch.branded) 452 else 280) }
            if (Ouch.branded) Art.get(a, R.drawable.ouch_philosopher)?.let { b ->
                val he = ImageView(a).apply { setImageBitmap(b); scaleType = ImageView.ScaleType.FIT_XY; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
                box.clipChildren = false; sheet.clipChildren = false; sheet.clipToPadding = false
                box.addView(he, FrameLayout.LayoutParams(a.dp(372), a.dp(465), Gravity.TOP or Gravity.END).apply { topMargin = a.dp(28); rightMargin = -a.dp(78) })
                if (!still(a)) { he.alpha = 0f; he.translationX = a.dpf(46); he.animate().alpha(1f).translationX(0f).setDuration(520).setInterpolator(DecelerateInterpolator(1.8f)).start() }
                box.addView(View(a).apply { background = fill(intArrayOf(ink.sheet and 0xFFFFFF, ink.sheet and 0xFFFFFF or (0xE6 shl 24), ink.sheet, ink.sheet, ink.sheet), 0f) }, FrameLayout.LayoutParams(MATCH_PARENT, a.dp(240), Gravity.BOTTOM).apply { bottomMargin = -a.dp(60) })
            }
            box.addView(column().apply {
                addView(a.brand(ink)); addView(title("Noted.", 48f), lp(top = a.dp(20)))
                if (Ouch.branded) addView(a.words("He felt\nthat one.", 25f, Face.serif(a), ink.text), lp(top = a.dp(10)))
                addView(View(a), lp(h = 0, weight = 1f))
                addView(a.words(SpannableString("$ref. ${after()}").apply { setSpan(Heavy(Face.semi(a)), 0, ref.length + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }, 16.5f, Face.body(a), ink.text).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE })
                addView(LinearLayout(a).apply {
                    clipChildren = false
                    addView(a.plain("Report another", ink, 16.5f, 18) { d.dismiss(); Ouch.main.postDelayed({ showReport(a) }, 260) }, lp(0, a.dp(54), weight = 1f).apply { rightMargin = a.dp(10) })
                    addView(a.main("Done", ink) { d.dismiss() }, lp(0, a.dp(54), weight = 1f))
                }, lp(top = a.dp(14)))
            }, FrameLayout.LayoutParams(MATCH_PARENT, a.dp(if (Ouch.branded) 452 else 280)))
            turn(box, silk = true)
        }
    }

    /** The short ending, for a second report a few minutes after the first. Touches pass through it, and it leaves by itself. */
    private fun banner(a: Activity, ref: String) {
        val root = a.window?.decorView as? ViewGroup ?: return
        val ink = Ink(a); val wide = minOf(root.width - a.dp(24), a.dp(420))
        val b = FrameLayout(a).apply { background = Backdrop(a, ink, true, a.dpf(26), a.dpf(26)); clipToOutline = true; elevation = a.dpf(14) }
        if (Ouch.branded) Art.get(a, R.drawable.ouch_philosopher)?.let { b.addView(ImageView(a).apply { setImageBitmap(it); scaleType = ImageView.ScaleType.FIT_XY }, FrameLayout.LayoutParams(a.dp(158), a.dp(197), Gravity.TOP or Gravity.END).apply { rightMargin = -a.dp(40); topMargin = -a.dp(5) }) }
        b.addView(LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; setPadding(a.dp(19), a.dp(17), a.dp(if (Ouch.branded) 116 else 19), a.dp(17))
            addView(a.words("Noted.", 26f, Face.display(a), ink.text).apply { letterSpacing = -.025f })
            addView(a.words(SpannableString("$ref. ${after()}").apply { setSpan(Heavy(Face.semi(a)), 0, ref.length + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }, 15f, Face.body(a), ink.text), lp(top = a.dp(6)))
        })
        val bar = if (Build.VERSION.SDK_INT >= 30) root.rootWindowInsets?.getInsets(WindowInsets.Type.systemBars())?.top ?: 0 else @Suppress("DEPRECATION") (root.rootWindowInsets?.systemWindowInsetTop ?: a.dp(24))
        // As tall as its words: the statue is cropped by it, and never makes it taller.
        val words = b.getChildAt(b.childCount - 1); words.measure(View.MeasureSpec.makeMeasureSpec(wide, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        root.addView(b, FrameLayout.LayoutParams(wide, words.measuredHeight, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = bar + a.dp(6) })
        b.announceForAccessibility("Noted. $ref. ${after()}")
        if (!still(a)) { b.translationY = -a.dpf(170); b.animate().translationY(0f).setDuration(460).setInterpolator(OvershootInterpolator(.9f)).start() }
        b.postDelayed({ b.animate().alpha(0f).translationY(-a.dpf(14)).setDuration(260).withEndAction { root.removeView(b) }.start() }, 4300)
    }

    /** Let the tester tap the thing that's wrong, then bring the sheet back with it circled. */
    @SuppressLint("ClickableViewAccessibility")
    private fun pick(a: Activity) {
        val root = a.window?.decorView as? ViewGroup ?: return
        val ink = Ink(a)
        val layer = object : FrameLayout(a) {
            var hole: RectF? = null
            val cut = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
            init { setWillNotDraw(false); setLayerType(LAYER_TYPE_HARDWARE, null); isClickable = true }
            override fun onDraw(g: Canvas) {
                g.drawColor(0x570E0E14)
                hole?.let { val r = a.dpf(16).coerceAtMost(minOf(it.width(), it.height()) / 2); g.drawRoundRect(it, r, r, cut); Marker.ring(g, it, a.dpf(16), a.dpf(4), false) }
            }
        }
        val card = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; background = Backdrop(a, ink, false, a.dpf(26), a.dpf(26)); elevation = a.dpf(16); setPadding(a.dp(18), a.dp(18), a.dp(18), a.dp(18)); isClickable = true }
        fun leave(change: Boolean, p: Picked?) { root.removeView(layer); picking = null; if (change) draft?.let { it.picked = p; it.mark(a) }; openSheet(a) }
        val bars = if (Build.VERSION.SDK_INT >= 30) root.rootWindowInsets?.getInsets(WindowInsets.Type.systemBars())?.let { it.top to it.bottom } else @Suppress("DEPRECATION") root.rootWindowInsets?.let { it.systemWindowInsetTop to it.systemWindowInsetBottom }
        var top = false
        fun place() { card.layoutParams = FrameLayout.LayoutParams(minOf(root.width - a.dp(32), a.dp(420)), WRAP_CONTENT, (if (top) Gravity.TOP else Gravity.BOTTOM) or Gravity.CENTER_HORIZONTAL).apply { topMargin = (bars?.first ?: 0) + a.dp(8); bottomMargin = (bars?.second ?: 0) + a.dp(10) } }
        val head = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL }
        fun fillHead() {
            head.removeAllViews()
            head.addView(a.words(if (Ouch.branded) "Tap what hurts." else "Tap what’s wrong.", 24f, Face.display(a), ink.text).apply { letterSpacing = -.025f }, lp(0, weight = 1f))
            head.addView(a.glyph(if (top) 'v' else '^', ink, if (top) "Move this to the bottom" else "Move this to the top") { top = !top; place(); fillHead() }, LinearLayout.LayoutParams(a.dp(36), a.dp(36)).apply { rightMargin = a.dp(8) })
            head.addView(a.glyph('x', ink, "Close") { leave(false, null) }, LinearLayout.LayoutParams(a.dp(36), a.dp(36)))
        }
        fillHead(); card.addView(head)
        card.addView(a.words("We’ll circle it for whoever fixes it.", 15.5f, Face.body(a), ink.quiet), lp(top = a.dp(5)))
        card.addView(a.plain("It’s the whole screen", ink, 16f, 16) { leave(true, null) }, lp(h = a.dp(48), top = a.dp(14)))
        place(); layer.addView(card)
        layer.setOnTouchListener { v, e ->
            if (e.actionMasked == MotionEvent.ACTION_UP) {
                v.setOnTouchListener(null)
                val me = IntArray(2); root.getLocationOnScreen(me)
                val p = Element.at(root, e.rawX, e.rawY, me, exclude = v)
                p?.rect?.let { layer.hole = RectF(it).apply { inset(-a.dpf(6), -a.dpf(6)) }; layer.invalidate(); v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }
                Ouch.main.postDelayed({ leave(p != null, p) }, 480)
            }
            true
        }
        picking = layer; button(a, false)
        root.addView(layer, ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }
}

/** A heavier face for part of a line. */
private class Heavy(private val face: Typeface) : android.text.style.MetricAffectingSpan() {
    override fun updateDrawState(p: android.text.TextPaint) { p.typeface = face }
    override fun updateMeasureState(p: android.text.TextPaint) { p.typeface = face }
}

internal object Element {
    fun at(root: View, rawX: Float, rawY: Float, origin: IntArray, exclude: View): Picked? {
        val hit = find(root, rawX.toInt(), rawY.toInt(), origin, exclude) ?: return null
        val x = rawX - origin[0]; val y = rawY - origin[1]
        runCatching { ComposeText.at(hit, x, y) }.getOrNull()?.let { return it }
        val p = describe(hit, origin)
        // Something that fills the screen isn't what they meant: circle the spot under the finger instead.
        val big = p.rect!!.width() * p.rect.height() > root.width * root.height * .3f
        val c = root.context
        return if (big) Picked(p.selector, null, RectF(x - c.dpf(66), y - c.dpf(24), x + c.dpf(66), y + c.dpf(24))) else p
    }
    private fun find(v: View, x: Int, y: Int, origin: IntArray, exclude: View): View? {
        if (v === exclude || v.visibility != View.VISIBLE || v.tag == "ouch-button") return null
        val l = IntArray(2); v.getLocationOnScreen(l); val r = Rect(l[0], l[1], l[0] + v.width, l[1] + v.height)
        if (!r.contains(x, y)) return null
        if (v is ViewGroup) for (i in v.childCount - 1 downTo 0) find(v.getChildAt(i), x, y, origin, exclude)?.let { return it }
        return v
    }
    fun describe(v: View, origin: IntArray = IntArray(2)): Picked {
        var name = v.javaClass.simpleName.ifEmpty { "View" }
        if (v.id != View.NO_ID) runCatching { name += "#" + v.resources.getResourceEntryName(v.id) }
        val l = IntArray(2); v.getLocationOnScreen(l); val x = (l[0] - origin[0]).toFloat(); val y = (l[1] - origin[1]).toFloat()
        return Picked(name, text(v, 0), RectF(x, y, x + v.width, y + v.height))
    }
    private fun text(v: View, depth: Int): String? {
        if (v is EditText) return v.hint?.toString()?.takeIf { it.isNotBlank() } ?: v.contentDescription?.toString() // never what was typed
        if (v is TextView && !v.text.isNullOrBlank()) return v.text.toString()
        v.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let { return it }
        if (v is ViewGroup && depth < 3) for (i in 0 until v.childCount) text(v.getChildAt(i), depth + 1)?.let { return it }
        return null
    }
}

internal object Shake : SensorEventListener {
    private var sm: SensorManager? = null
    private var last = 0L
    fun start(a: Activity) {
        if (sm != null) return
        sm = (a.getSystemService(Context.SENSOR_SERVICE) as? SensorManager)?.also { m ->
            m.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { m.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
        }
    }
    fun stop() { sm?.unregisterListener(this); sm = null }
    override fun onSensorChanged(e: SensorEvent) {
        val (x, y, z) = Triple(e.values[0], e.values[1], e.values[2])
        val g = sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH
        val now = System.currentTimeMillis()
        if (g > 2.7f && now - last > 2000) { last = now; Ouch.showReport() }
    }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
}
