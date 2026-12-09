package com.hyroos.launcher

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.text.InputType
import android.view.inputmethod.InputMethodManager
import android.widget.*

class SettingsActivity : Activity() {
    private lateinit var box: LinearLayout
    private lateinit var cur: LinearLayout

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(40), dp(14), dp(40)) }
        setContentView(ScrollView(this).apply { setBackgroundColor(0x99000000.toInt()); addView(box) })
        if (Build.VERSION.SDK_INT >= 31) try { window.setBackgroundBlurRadius(dp(45)) } catch (e: Exception) {}
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, dp(8)) }
        top.addView(TextView(this).apply {
            text = "\u2039"; textSize = 28f; gravity = Gravity.CENTER; setTextColor(Color.WHITE); background = glass(this@SettingsActivity, 24)
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        top.addView(TextView(this).apply { text = "HyroOS Settings"; textSize = 22f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.WHITE); setPadding(dp(14), 0, 0, 0) })
        box.addView(top)
        box.addView(TextView(this).apply { text = "Tap any number to type an exact value"; textSize = 13f; setTextColor(0x99FFFFFF.toInt()); setPadding(dp(6), 0, 0, dp(6)) })

        head("Home screen")
        slider("Columns", "cols", 3, 6, 4)
        slider("Icon size", "isz", 36, 84, 56)
        slider("Name size", "lsz", 8, 15, 11)
        choice("Icon shape", "ishape", listOf("Circle", "Squircle", "Square", "Original"), 3)
        toggle("Show app names", "labels", true)
        toggle("Auto folders", "folders", true)
        toggle("Glass panel behind icons", "panel", false)
        toggle("Dock (Phone, Messages, Browser, Camera)", "dock", true)
        toggle("Search pill", "search", true)
        toggle("Widgets", "widgets", true)
        choice("Clock widget", "cstyle", listOf("Tall", "Glass", "Widgets", "Off"), 0)
        slider("Tall clock size", "hcs", 50, 130, 88)
        toggle("Battery widget", "battw", true)
        toggle("Haptic feedback", "haptic", true)
        toggle("App Library (swipe left)", "lib", true)
        toggle("Double tap to lock", "dtl", false)

        head("Wallpaper and glass")
        slider("Dim", "dim", 0, 80, 0)
        slider("Blur", "blur", 0, 100, 30)
        slider("Glass strength", "gl", 5, 100, 40)
        toggle("Liquid glass blur", "glass", true)
        btn("Change wallpaper") { startActivity(Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), "Wallpaper")) }

        head("App open / close animation")
        choice("Open style", "astyle", listOf("Classic", "Center zoom"), 1)
        val names = Prefs.presets.keys.toList()
        names.chunked(4).forEach { grp ->
            val row = LinearLayout(this)
            grp.forEach { n -> row.addView(pill(n, true) { Prefs.apply(this, n); recreate() }, LinearLayout.LayoutParams(0, -2, 1f)) }
            cur.addView(row)
        }
        choice("Easing", "ease", listOf("Smooth", "Spring", "Snappy", "Linear"), 0)
        slider("Center zoom: to center (ms)", "d1", 1, 2000, 380)
        slider("Center zoom: pause (ms)", "hold", 0, 2000, 60)
        slider("Center zoom: fill screen (ms)", "d2", 1, 2000, 320)
        slider("Center zoom: icon size (dp)", "cs", 40, 360, 120)
        slider("Center zoom: final corner", "ce", 0, 120, 36)
        toggle("Fade icon while filling", "ifade", true)
        toggle("Close with reverse center zoom", "cclose", true)
        slider("Duration (ms) / close", "dur", 1, 2000, 400)
        slider("Response", "resp", 0, 100, 60)
        slider("Smoothness", "smooth", 0, 10, 6)
        slider("Corner round start", "c0", 0, 300, 15)
        slider("Corner round mid", "c1", 0, 300, 40)
        slider("Corner almost opened", "c2", 0, 300, 280)
        slider("Corner round close", "cc", 0, 300, 20)
        toggle("Parallel animation (Classic)", "par", true)
        btn("Preview animation") { Prefs.sp(this).edit().putBoolean("test", true).apply(); finish() }

        head("Lock screen")
        choice("Clock", "lstyle", listOf("Tall", "Classic", "Left"), 0)
        slider("Clock size", "lcs", 60, 170, 110)
        slider("Background dim", "ldim", 0, 90, 35)
        toggle("Intro: clock on black, then reveal", "intro", true)
        btn("Greeting text (empty = off)") {
            val et = EditText(this).apply { setText(Prefs.sp(this@SettingsActivity).getString("hello", "hello")) }
            AlertDialog.Builder(this).setTitle("Handwritten greeting").setView(et)
                .setPositiveButton("OK") { _, _ -> Prefs.sp(this).edit().putString("hello", et.text.toString()).apply() }.setNegativeButton("Cancel", null).show()
        }
        toggle("Notifications on lock screen", "lnotif", true)
        toggle("Torch and camera buttons", "lbtn", true)
        slider("Fingerprint button size", "fpsize", 48, 120, 76)
        toggle("Lock on screen off", "autolock", false)
        toggle("Unlock animation", "unlockanim", true)
        choice("Unlock style", "ustyle", listOf("Zoom", "Slide", "Fade"), 0)

        head("Recents")
        choice("Style", "rstyle", listOf("Stack", "Carousel"), 0)

        head("Turn on system features")
        btn("Notification center: allow notification access") { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        btn("Keyboard: enable HyroOS Keyboard") { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
        btn("Keyboard: choose HyroOS Keyboard") {
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
        }
        btn("Control center: allow brightness control") {
            startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + packageName)))
        }
        btn("Set as default launcher") { startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) }

        head("Gestures")
        cur.addView(label("Swipe down from top-left: Notification Center\nSwipe down from top-right: Control Center\nSwipe down from top-middle: Lock Screen\nSwipe up from the bottom: Recents\nDouble tap (optional): Lock Screen\nHold the home screen: this Settings page", 14f))

        head("About")
        cur.addView(label("HyroOS Launcher 4.0\nGlass home, App Library, control center, reveal lock screen.", 14f))

        head("Reset")
        btn("Reset all settings") {
            AlertDialog.Builder(this).setTitle("Reset HyroOS?").setMessage("Every setting goes back to default.")
                .setPositiveButton("Reset") { _, _ -> Prefs.reset(this); recreate() }.setNegativeButton("Cancel", null).show()
        }
    }

    override fun onPause() {
        super.onPause()
        Prefs.sp(this).edit().putInt("rev", Prefs.i(this, "rev", 0) + 1).apply()
    }

    private fun label(t: String, size: Float) = TextView(this).apply {
        text = t; textSize = size; setTextColor(Color.WHITE); setPadding(0, dp(8), 0, dp(4))
    }

    private fun pill(t: String, on: Boolean, a: () -> Unit) = Button(this).apply {
        text = t; isAllCaps = false; textSize = 12f; setTextColor(Color.WHITE); minHeight = 0; minimumHeight = dp(40)
        background = glass(this@SettingsActivity, 14, on).apply { if (!on) setColor(0x00000000) }
        setOnClickListener { a() }
    }

    // each section is its own glass card
    private fun head(t: String) {
        box.addView(label(t, 18f).apply { setTextColor(GREEN); typeface = Typeface.DEFAULT_BOLD; setPadding(dp(6), dp(22), 0, dp(6)) })
        cur = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = glass(this@SettingsActivity, 22, true); setPadding(dp(14), dp(8), dp(14), dp(10)) }
        box.addView(cur)
    }

    private fun btn(t: String, a: () -> Unit) = cur.addView(pill(t, true, a), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })

    private fun toggle(name: String, key: String, def: Boolean) {
        cur.addView(Switch(this).apply {
            text = name; setTextColor(Color.WHITE); setPadding(0, dp(8), 0, dp(8)); isChecked = Prefs.b(this@SettingsActivity, key, def)
            setOnCheckedChangeListener { _, on -> Prefs.sp(this@SettingsActivity).edit().putBoolean(key, on).apply() }
        })
    }

    private fun choice(name: String, key: String, opts: List<String>, def: Int) {
        cur.addView(label(name, 15f))
        val row = LinearLayout(this)
        val c = Prefs.i(this, key, def)
        opts.forEachIndexed { i, o ->
            row.addView(pill(o, i == c) { Prefs.sp(this).edit().putInt(key, i).apply(); recreate() }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        cur.addView(row)
    }

    private fun slider(name: String, key: String, min: Int, max: Int, def: Int) {
        val v = Prefs.i(this, key, def)
        val t = label("$name: $v", 14f)
        val sb = SeekBar(this)
        fun set(x: Int, fromBar: Boolean) {
            val n = x.coerceIn(min, max)
            Prefs.sp(this).edit().putInt(key, n).apply()
            t.text = "$name: $n"
            if (!fromBar) sb.progress = n - min
        }
        sb.max = max - min; sb.progress = v - min
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(b: SeekBar?, p: Int, u: Boolean) { if (u) set(p + min, true) }
            override fun onStartTrackingTouch(b: SeekBar?) {}
            override fun onStopTrackingTouch(b: SeekBar?) {}
        })
        t.setOnClickListener {
            val et = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; setText(Prefs.i(this@SettingsActivity, key, def).toString()) }
            AlertDialog.Builder(this).setTitle("$name ($min to $max)").setView(et)
                .setPositiveButton("OK") { _, _ -> et.text.toString().toIntOrNull()?.let { set(it, false) } }
                .setNegativeButton("Cancel", null).show()
        }
        cur.addView(t); cur.addView(sb)
    }
}
