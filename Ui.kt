package com.hyroos.launcher

import android.content.Context
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.text.TextUtils
import android.view.*
import android.widget.*
import kotlin.math.roundToInt

const val GREEN = 0xFF2BFF00.toInt()

class App(val label: String, val icon: Drawable, val intent: Intent?, val kids: List<App>? = null)

fun glass(c: Context, r: Int = 28, dark: Boolean = false): GradientDrawable {
    val k = Prefs.i(c, "gl", 40) / 40f
    fun a(v: Int) = ((v * k).toInt().coerceIn(0, 255)) shl 24
    val cols = if (dark) intArrayOf(0xCC262B35.toInt(), 0xCC101319.toInt())
    else intArrayOf(a(0x80) or 0xFFFFFF, a(0x1A) or 0xFFFFFF, a(0x4D) or 0xFFFFFF)
    return GradientDrawable(GradientDrawable.Orientation.TL_BR, cols).apply {
        cornerRadius = c.dp(r).toFloat(); setStroke(c.dp(1), if (dark) 0x44FFFFFF else (a(0xA0) or 0xFFFFFF))
    }
}

fun folderIcon(c: Context, kids: List<App>): Drawable {
    val s = c.dp(112)
    val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
    val cv = Canvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x66FFFFFF }
    cv.drawRoundRect(0f, 0f, s.toFloat(), s.toFloat(), s * 0.26f, s * 0.26f, p)
    val cell = s / 2; val pad = s / 12
    kids.take(4).forEachIndexed { i, k ->
        val d = k.icon.constantState?.newDrawable(c.resources)?.mutate() ?: k.icon
        val x = (i % 2) * cell + pad; val y = (i / 2) * cell + pad
        d.setBounds(x, y, x + cell - 2 * pad, y + cell - 2 * pad); d.draw(cv)
    }
    return BitmapDrawable(c.resources, bmp)
}

class AppAdapter(val c: Context, var items: List<App>) : BaseAdapter() {
    override fun getCount() = items.size
    override fun getItem(p: Int) = items[p]
    override fun getItemId(p: Int) = p.toLong()
    override fun getView(p: Int, v: View?, g: ViewGroup?): View {
        val sz = c.dp(Prefs.i(c, "isz", 56))
        val col = (v as? LinearLayout) ?: LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            addView(ImageView(c), LinearLayout.LayoutParams(sz, sz))
            addView(TextView(c).apply {
                setTextColor(Color.WHITE); textSize = Prefs.i(c, "lsz", 11).toFloat(); maxLines = 1
                ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.CENTER
                setShadowLayer(4f, 0f, 1f, 0x99000000.toInt())
            })
        }
        col.setOnTouchListener { vw, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> vw.animate().scaleX(0.9f).scaleY(0.9f).setDuration(90).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> vw.animate().scaleX(1f).scaleY(1f).setDuration(160).start()
            }
            false
        }
        val a = items[p]
        val iv = col.getChildAt(0) as ImageView
        iv.setImageDrawable(a.icon)
        val shape = Prefs.i(c, "ishape", 3)
        if (shape < 3 && a.kids == null) {
            iv.clipToOutline = true
            iv.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, o: Outline) {
                    o.setRoundRect(0, 0, view.width, view.height, view.width * floatArrayOf(0.5f, 0.3f, 0.12f)[shape])
                }
            }
        } else iv.clipToOutline = false
        val tv = col.getChildAt(1) as TextView
        tv.text = a.label
        tv.visibility = if (Prefs.b(c, "labels", true)) View.VISIBLE else View.GONE
        return col
    }
}

class Pill(c: Context, val vertical: Boolean, val green: Boolean, val onLevel: (Float) -> Unit) : View(c) {
    var level = 0.5f
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x55FFFFFF }
    private val fg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (green) GREEN else Color.WHITE }
    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val r = (if (vertical) w else h) / 2
        cv.drawRoundRect(0f, 0f, w, h, r, r, bg)
        val path = Path().apply { addRoundRect(0f, 0f, w, h, r, r, Path.Direction.CW) }
        cv.save(); cv.clipPath(path)
        if (vertical) cv.drawRect(0f, h * (1 - level), w, h, fg) else cv.drawRect(0f, 0f, w * level, h, fg)
        cv.restore()
    }
    override fun onTouchEvent(e: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        val l = if (vertical) 1f - e.y / height else e.x / width
        level = l.coerceIn(0f, 1f); onLevel(level); invalidate()
        return true
    }
}

class Glow(c: Context, val col: Int) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(cv: Canvas) {
        val r = minOf(width, height) / 2f
        p.shader = RadialGradient(width / 2f, height / 2f, r, (col and 0x00FFFFFF) or 0x66000000, col and 0x00FFFFFF, Shader.TileMode.CLAMP)
        cv.drawCircle(width / 2f, height / 2f, r, p)
    }
}

class FpButton(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.WHITE; strokeCap = Paint.Cap.ROUND }
    private val f = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33FFFFFF }
    override fun onDraw(cv: Canvas) {
        val cx = width / 2f; val cy = height / 2f; val r = minOf(cx, cy)
        cv.drawCircle(cx, cy, r, f)
        p.strokeWidth = r * 0.07f
        for (i in 1..4) { val rr = r * 0.16f * i; cv.drawArc(cx - rr, cy - rr, cx + rr, cy + rr, 200f, 140f, false, p) }
    }
}


// Lock screen round buttons: kind 0 = torch, 1 = camera
class RoundBtn(c: Context, val kind: Int) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.WHITE; strokeCap = Paint.Cap.ROUND }
    private val f = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x40FFFFFF }
    var on = false
    override fun onDraw(cv: Canvas) {
        val cx = width / 2f; val cy = height / 2f; val r = minOf(cx, cy)
        f.color = if (on) 0xCCFFFFFF.toInt() else 0x40FFFFFF
        cv.drawCircle(cx, cy, r, f)
        p.strokeWidth = r * 0.09f; p.color = if (on) Color.BLACK else Color.WHITE
        if (kind == 0) {
            cv.drawRoundRect(cx - r * .22f, cy - r * .45f, cx + r * .22f, cy - r * .05f, r * .08f, r * .08f, p)
            cv.drawRoundRect(cx - r * .14f, cy - r * .05f, cx + r * .14f, cy + r * .45f, r * .08f, r * .08f, p)
        } else {
            cv.drawRoundRect(cx - r * .45f, cy - r * .28f, cx + r * .45f, cy + r * .36f, r * .14f, r * .14f, p)
            cv.drawCircle(cx, cy + r * .04f, r * .2f, p)
        }
    }
}
