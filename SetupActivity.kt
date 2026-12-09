package com.hyroos.launcher

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.*

class SetupActivity : Activity() {
    private lateinit var list: LinearLayout

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        val sc = ScrollView(this).apply { setBackgroundColor(Color.BLACK) }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(22), dp(40), dp(22), dp(30)) }
        box.addView(ImageView(this).apply { setImageResource(R.drawable.hyroos_logo) }, LinearLayout.LayoutParams(dp(150), dp(150)))
        box.addView(TextView(this).apply {
            text = "Welcome to HyroOS"; textSize = 26f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.WHITE); gravity = Gravity.CENTER; setPadding(0, dp(12), 0, dp(4))
        })
        box.addView(TextView(this).apply {
            text = "Glass. Smooth. Yours. Finish these steps once."; textSize = 14f; setTextColor(0x99FFFFFF.toInt()); gravity = Gravity.CENTER; setPadding(0, 0, 0, dp(16))
        })
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(list, LinearLayout.LayoutParams(-1, -2))
        box.addView(TextView(this).apply { text = "Pick an animation feel"; textSize = 15f; setTextColor(GREEN); setPadding(0, dp(18), 0, dp(6)) })
        Prefs.presets.keys.toList().chunked(4).forEach { grp ->
            val row = LinearLayout(this)
            grp.forEach { n -> row.addView(Button(this).apply {
                text = n; isAllCaps = false; textSize = 12f; setOnClickListener { Prefs.apply(this@SetupActivity, n); Toast.makeText(context, n + " applied", Toast.LENGTH_SHORT).show() }
            }, LinearLayout.LayoutParams(0, -2, 1f)) }
            box.addView(row)
        }
        box.addView(Button(this).apply {
            text = "Finish"; textSize = 16f
            setOnClickListener { Prefs.sp(this@SetupActivity).edit().putBoolean("setup", true).apply(); finish() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20) })
        sc.addView(box); setContentView(sc)
    }

    override fun onResume() { super.onResume(); render() }

    private fun isDefault(): Boolean {
        val ri = packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
        return ri?.activityInfo?.packageName == packageName
    }

    private fun render() {
        list.removeAllViews()
        val notif = (Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: "").contains(packageName)
        step("Set HyroOS as default launcher", isDefault()) { startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) }
        step("Notification center access", notif) { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        step("Brightness control (optional)", Settings.System.canWrite(this)) {
            startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + packageName)))
        }
        step("HyroOS Keyboard (optional)", false) { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
    }

    private fun step(t: String, done: Boolean, a: () -> Unit) {
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; background = glass(this@SetupActivity, 18, true); setPadding(dp(14), dp(8), dp(10), dp(8))
        }
        row.addView(TextView(this).apply { text = (if (done) "\u2713  " else "\u25CB  ") + t; textSize = 15f; setTextColor(if (done) GREEN else Color.WHITE) }, LinearLayout.LayoutParams(0, -2, 1f))
        if (!done) row.addView(Button(this).apply { text = "Open"; setOnClickListener { a() } })
        list.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
    }
}
