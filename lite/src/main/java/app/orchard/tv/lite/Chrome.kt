package app.orchard.tv.lite

import android.content.Context
import android.app.ActivityManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.text.format.DateFormat
import android.view.View
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * The time as the full app shows it: 24- or 12-hour as chosen in Personalize, and with the setting
 * left to the TV, 24-hour unless the TV says 12 (TCL 65S515D, #15). No AM/PM, as in the full app.
 */
fun timeText(context: Context, millis: Long = System.currentTimeMillis()): String {
    val twelve = when (LiteSettings.clockHours) {
        ClockHours.H24 -> false
        ClockHours.H12 -> true
        ClockHours.System -> runCatching { android.provider.Settings.System.getString(context.contentResolver, android.provider.Settings.System.TIME_12_24) }.getOrNull() == "12"
    }
    return SimpleDateFormat(if (twelve) "h:mm" else "H:mm", Locale.getDefault()).format(Date(millis))
}

/** The date as the full app's dateText: the locale's month, day and weekday, the weekday spaced off. */
fun dateText(millis: Long = System.currentTimeMillis()): String {
    val locale = Locale.getDefault()
    val pattern = if (Build.VERSION.SDK_INT >= 18) {
        DateFormat.getBestDateTimePattern(locale, "MMMMdEEEE")
            .replace(Regex("(?<=[^\\s,，'])EEEE"), " EEEE")
            .replace(Regex("EEEE(?=[^\\s,，'])"), "EEEE ")
    } else when (locale.language) {
        "zh" -> "M月d日 EEEE"
        "en" -> "EEEE, MMMM d"
        else -> "EEEE, d MMMM"
    }
    return SimpleDateFormat(pattern, locale).format(Date(millis))
}

/** The weather beside the clock, once known: its glyph, the temperature, and the rest dimmed. */
class WeatherLine(val glyph: Glyph, val celsius: Int, val place: String?, val detail: String, val old: String? = null)

/**
 * The full app's clocks (HomeChrome): the small one, the time and the weather in one quiet line
 * level with the status pill; or the large one, as on the lock screen, the date (with the Chinese
 * calendar's in Chinese) over a big time and the weather. Every line is placed by its capitals,
 * as the full app's capBox does, so the gaps are the ones the eye sees.
 */
class ClockView(context: Context) : View(context) {
    var large = false
        set(v) { if (field != v) { field = v; requestLayout(); invalidate() } }
    var weather: WeatherLine? = null
        set(v) { field = v; requestLayout(); invalidate() }
    /** Lines flush right, for the clock on the right (Personalize). */
    var alignEnd = false
        set(v) { if (field != v) { field = v; requestLayout(); invalidate() } }
    /**
     * Room on every side, inside the view, for what reaches out of the lines: Chinese glyphs stand
     * taller than the capitals the date is placed by, the time starts left of 0, and the shadows
     * spread. Home doesn't clip its children; the screensaver's frame does, and its fade's layer is
     * the view's own size, so there the top of 星期 was cut off (TCL C3A Pro, Android 14, Lite 1.53,
     * issue #2083). Whoever places the view takes the pad off its position.
     */
    var pad = 0
        set(v) { if (field != v) { field = v; requestLayout(); invalidate() } }

    private var time = ""
    private var date = ""

    fun refresh() {
        val now = System.currentTimeMillis()
        time = timeText(context, now)
        val d = dateText(now)
        date = if (Locale.getDefault().language == "zh") Lunar.text(Calendar.getInstance())?.let { "$d  $it" } ?: d else d
        if (alignEnd && !large) requestLayout()
        invalidate()
    }

    /** The lunar part of [date], drawn dimmer. */
    private val lunarStart get() = date.indexOf("  ").takeIf { it > 0 }

    override fun hasOverlappingRendering() = false

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // The small clock beside the pill takes only its own width.
        val w = if (alignEnd && !large) smallWidth().toInt() + Ui.pxi(4f) else Ui.pxi(560f)
        setMeasuredDimension(w + 2 * pad, Ui.pxi(if (large) 200f else 34f) + 2 * pad)
    }

    private fun smallWeatherText(w: WeatherLine) =
        listOfNotNull(w.place?.takeIf { it.length <= 12 }, context.getString(R.string.weather_temperature, w.celsius)).joinToString(" ") +
            w.old?.let { " · $it" }.orEmpty()

    private fun smallWidth(): Float {
        var x = Ui.width(time, smallPaint, 0.05f)
        val w = weather ?: return x
        x += Ui.px(16f) + Ui.pxi(18f) + Ui.px(6f) + smallWeather.measureText(smallWeatherText(w))
        return x
    }

    // Large clock (ShelfClock): Type.ClockDate, Type.Clock, Type.ClockDetail; shadow 0.28 black, 2 down, 18 px blur at 1080p.
    private val datePaint = Ui.text(19f, 600, display = true).shadow(0x47000000, 9f, 1f)
    private val dateDim = Ui.text(19f, 500, 0xB8FFFFFF.toInt(), display = true).shadow(0x47000000, 9f, 1f)
    private val bigPaint = Ui.text(104f, 700, display = true).shadow(0x47000000, 9f, 1f)
    private val detailPaint = Ui.text(16f, 600).shadow(0x47000000, 9f, 1f)
    private val detailDim = Ui.text(16f, 500, 0xB8FFFFFF.toInt()).shadow(0x47000000, 9f, 1f)
    // Small clock (CornerClock): Type.SmallClock at Title size, 92% white; Type.Headline beside it.
    private val smallPaint = Ui.text(19f, 600, 0xEBFFFFFF.toInt()).shadow(0x80000000.toInt(), 4f, 0f)
    private val smallWeather = Ui.text(15f, 600, 0xEBFFFFFF.toInt()).shadow(0x80000000.toInt(), 4f, 0f)
    private val glyphPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    private fun Paint.shadow(color: Int, blur: Float, dy: Float) = apply { setShadowLayer(Ui.px(blur), 0f, Ui.px(dy), color) }

    override fun onDraw(canvas: Canvas) {
        if (pad != 0) canvas.translate(pad.toFloat(), pad.toFloat())
        if (large) drawLarge(canvas) else drawSmall(canvas)
    }

    private fun drawLarge(c: Canvas) {
        var y = 0f
        // The date: its capitals' top at the view's top.
        y += Ui.px(19f * Ui.CAP_HEIGHT)
        // Where a line of width [w] starts: the left edge, or flush right.
        fun start(w: Float) = if (alignEnd) width - 2 * pad - w else 0f
        val split = lunarStart
        if (split == null) {
            Ui.draw(c, date, start(Ui.width(date, datePaint, -0.005f)), y, datePaint, -0.005f)
        } else {
            val head = date.substring(0, split)
            val headW = Ui.width(head, datePaint, -0.005f)
            val x0 = start(headW + Ui.width(date.substring(split), dateDim, -0.005f))
            Ui.draw(c, head, x0, y, datePaint, -0.005f)
            Ui.draw(c, date.substring(split), x0 + headW, y, dateDim, -0.005f)
        }
        // The time, 16 under the date's baseline to its capitals.
        y += Ui.px(16f + 104f * Ui.CAP_HEIGHT)
        drawTime(c, if (alignEnd) start(Ui.width(time, bigPaint, -0.04f)) + Ui.px(4f) else -Ui.px(4f), y)
        val w = weather ?: return
        // The weather, 18 under the time.
        y += Ui.px(18f + 16f * Ui.CAP_HEIGHT)
        val g = Ui.pxi(18f)
        val temp = context.getString(R.string.weather_temperature, w.celsius)
        val rest = listOfNotNull(w.place?.takeIf { it.length <= 12 }, w.detail.ifEmpty { null }).joinToString(" · ")
        val restText = if (rest.isNotEmpty()) "  $rest" else ""
        val x0 = start(g + Ui.px(7f) + detailPaint.measureText(temp) + detailDim.measureText(restText))
        c.drawBitmap(Glyphs.image(w.glyph, g, Ui.WHITE), x0, y - Ui.px(16f * Ui.CAP_HEIGHT / 2) - g / 2f, glyphPaint)
        val x = x0 + g + Ui.px(7f)
        Ui.draw(c, temp, x, y, detailPaint)
        if (restText.isNotEmpty()) Ui.draw(c, restText, x + detailPaint.measureText(temp), y, detailDim)
    }

    /**
     * The big time. On a GPU with OpenGL ES 2 only it is drawn on the CPU into a picture, once a
     * minute, and the picture is what the GPU draws: the GPU's own way with glyphs this large left
     * the digits' slopes and curves jagged on ZTE W152D (Amlogic S905L4, Mali-450), in the full app
     * as in Lite (issue #1658). A software layer for the whole view would cut the shadow and the
     * date's accents, which reach outside it.
     */
    private fun drawTime(c: Canvas, x: Float, baseline: Float) {
        if (!softDigits || !c.isHardwareAccelerated) { Ui.draw(c, time, x, baseline, bigPaint, -0.04f); return }
        val pad = Ui.px(24f)
        val fm = bigPaint.fontMetrics
        if (digits == null || digitsFor != time) {
            val w = (Ui.width(time, bigPaint, -0.04f) + 2 * pad).toInt() + 1
            val h = (fm.descent - fm.ascent + 2 * pad).toInt() + 1
            digits = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
                Ui.draw(Canvas(it), time, pad, pad - fm.ascent, bigPaint, -0.04f)
            }
            digitsFor = time
        }
        c.drawBitmap(digits!!, x - pad, baseline + fm.ascent - pad, null)
    }
    private val softDigits = glesMajor(context) in 1..2
    private var digits: Bitmap? = null
    private var digitsFor = ""

    private fun drawSmall(c: Canvas) {
        val h = (height - 2 * pad).toFloat()
        fun baseline(p: Paint) = h / 2 - (p.descent() + p.ascent()) / 2
        Ui.draw(c, time, 0f, baseline(smallPaint), smallPaint, 0.05f)
        val w = weather ?: return
        var x = Ui.width(time, smallPaint, 0.05f) + Ui.px(16f)
        val g = Ui.pxi(18f)
        c.drawBitmap(Glyphs.image(w.glyph, g, 0xEBFFFFFF.toInt()), x, (h - g) / 2f, glyphPaint)
        x += g + Ui.px(6f)
        Ui.draw(c, smallWeatherText(w), x, baseline(smallWeather), smallWeather)
    }
}

/**
 * The full app's StatusPill: top right, the network and Control Center's glyph, and the time once
 * Home has gone down into the grid. Up from the top row lands here; it opens Control Center.
 */
class StatusPill(context: Context) : View(context) {
    var focusedLook = false
        set(v) {
            if (field == v) return
            field = v
            invalidate()
            val s = if (v) 1.08f else 1f
            if (isHardwareAccelerated) animate().scaleX(s).scaleY(s).setDuration(160).start() else { scaleX = s; scaleY = s }
        }
    var showTime = false
        set(v) { if (field != v) { field = v; requestLayout(); invalidate() } }
    /** The network: Glyph.Wifi (with [level]), Glyph.Ethernet or Glyph.Offline. */
    var network = Glyph.Wifi
        set(v) { if (field != v) { field = v; invalidate() } }
    var level = 1f
        set(v) { if (field != v) { field = v; invalidate() } }
    /** A VPN is up: the full app's VpnBadge after the network glyph (issue #809). */
    var vpn = false
        set(v) { if (field != v) { field = v; requestLayout(); invalidate() } }
    /**
     * The battery's percent where the device runs on one and is not plugged in, else -1 (the full
     * app's BatteryBadge, issues #1426 #1671).
     */
    var battery = -1
        set(v) { if (field != v) { field = v; requestLayout(); invalidate() } }

    private val text = Ui.text(15f, 600)
    private val small = Ui.text(13f, 500)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val g = Ui.pxi(17f)
    private val badge = VpnBadge(context, 10f)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val pad = Ui.px(14f)
        val gap = Ui.px(10f)
        var w = pad * 2 + g * 2 + gap
        if (vpn) w += badge.width + gap
        if (battery >= 0) w += small.measureText("$battery%") + Ui.px(4f + 22f) + gap
        if (showTime) w += text.measureText(timeText(context)) + gap
        setMeasuredDimension(w.toInt() + 1, Ui.pxi(34f))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        pivotX = width.toFloat(); pivotY = height / 2f
    }

    override fun onDraw(canvas: Canvas) {
        val fg = if (focusedLook) Ui.ON_FOCUS else 0xE6FFFFFF.toInt()
        if (focusedLook) {
            bg.color = Ui.FOCUS
            rect.set(0f, 0f, width.toFloat(), height.toFloat())
            canvas.drawRoundRect(rect, height / 2f, height / 2f, bg)
        }
        var x = Ui.px(14f)
        val top = (height - g) / 2f
        canvas.drawBitmap(Glyphs.image(network, g, fg, level), x, top, bitmapPaint)
        x += g + Ui.px(10f)
        if (vpn) x += badge.draw(canvas, x, height / 2f, fg) + Ui.px(10f)
        if (battery >= 0) x += drawBattery(canvas, x, fg) + Ui.px(10f)
        if (showTime) {
            text.color = fg
            val t = timeText(context)
            canvas.drawText(t, x, height / 2f - (text.descent() + text.ascent()) / 2, text)
            x += text.measureText(t) + Ui.px(10f)
        }
        canvas.drawBitmap(Glyphs.image(Glyph.Switches, g, fg), x, top, bitmapPaint)
    }

    /** The percent, then an outline filled to the level; red at 20% and under. Its width. */
    private fun drawBattery(canvas: Canvas, x0: Float, fg: Int): Float {
        small.color = fg
        val label = "$battery%"
        canvas.drawText(label, x0, height / 2f - (small.descent() + small.ascent()) / 2, small)
        var x = x0 + small.measureText(label) + Ui.px(4f)
        val w = Ui.px(22f - 2.5f); val h = Ui.px(11f); val y = (height - h) / 2f
        val dim = (fg and 0x00FFFFFF) or (0x8C shl 24)
        stroke.strokeWidth = Ui.px(1.2f); stroke.color = dim
        rect.set(x, y, x + w, y + h); canvas.drawRoundRect(rect, Ui.px(3f), Ui.px(3f), stroke)
        bg.color = dim
        rect.set(x + w + Ui.px(0.8f), y + h * 0.32f, x + w + Ui.px(2.5f), y + h * 0.68f); canvas.drawRoundRect(rect, Ui.px(1f), Ui.px(1f), bg)
        val inset = Ui.px(2.2f)
        bg.color = if (battery <= 20) 0xFFFF453A.toInt() else fg
        rect.set(x + inset, y + inset, x + inset + (w - 2 * inset) * battery.coerceIn(0, 100) / 100f, y + h - inset)
        canvas.drawRoundRect(rect, Ui.px(1.5f), Ui.px(1.5f), bg)
        return x + Ui.px(22f) - x0
    }
}

/** The full app's VpnBadge: "VPN" in a thin rounded frame, [size] its text size. */
class VpnBadge(context: Context, size: Float) {
    private val label = context.getString(R.string.net_vpn)
    private val text = Ui.text(size, 700)
    private val frame = Shapes.Tint()
    val width: Float = Ui.width(label, text, 0.04f) + Ui.px(8f)
    val height: Float = size * 1.2f * Ui.px(1f) + Ui.px(2f)

    /** Drawn from [x], centred on [centerY]; returns its width. */
    fun draw(canvas: Canvas, x: Float, centerY: Float, color: Int): Float {
        frame.draw(canvas, Shapes.band(Math.round(width), Math.round(height), Ui.px(4f), Ui.px(1.2f)), x, centerY - height / 2, color)
        text.color = color
        Ui.draw(canvas, label, x + Ui.px(4f), centerY - (text.descent() + text.ascent()) / 2, text, 0.04f)
        return width
    }
}

/** A [VpnBadge] as a plain view. */
class VpnBadgeView(context: Context, size: Float, private val color: Int) : View(context) {
    private val badge = VpnBadge(context, size)
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = setMeasuredDimension(badge.width.toInt() + 1, badge.height.toInt() + 1)
    override fun onDraw(canvas: Canvas) { badge.draw(canvas, 0f, height / 2f, color) }
}

/** The OpenGL ES major version the device declares, 0 when unknown. */
fun glesMajor(context: Context): Int =
    ((context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.deviceConfigurationInfo?.reqGlEsVersion ?: 0) shr 16
