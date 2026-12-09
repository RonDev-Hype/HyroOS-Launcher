package com.hyroos.launcher

import android.content.Context

fun Context.dp(v: Int) = (v * resources.displayMetrics.density).toInt()

object Prefs {
    fun sp(c: Context) = c.getSharedPreferences("hyroos", Context.MODE_PRIVATE)
    fun i(c: Context, k: String, d: Int) = sp(c).getInt(k, d)
    fun b(c: Context, k: String, d: Boolean) = sp(c).getBoolean(k, d)

    // duration, response, smoothness, corner start, mid, open, close, stage1 ms, hold ms, stage2 ms, center size dp
    val keys = listOf("dur", "resp", "smooth", "c0", "c1", "c2", "cc", "d1", "hold", "d2", "cs")
    val presets = linkedMapOf(
        "HyperOS" to intArrayOf(400, 60, 6, 15, 40, 280, 20, 380, 60, 320, 120),
        "iOS" to intArrayOf(480, 70, 8, 20, 50, 300, 24, 450, 80, 380, 130),
        "OneUI" to intArrayOf(330, 50, 5, 12, 30, 200, 16, 300, 40, 260, 110),
        "OriginOS" to intArrayOf(380, 65, 7, 18, 45, 260, 22, 400, 70, 330, 120),
        "ColorOS" to intArrayOf(350, 55, 6, 16, 38, 240, 18, 340, 50, 290, 115),
        "Cinematic" to intArrayOf(700, 70, 9, 20, 50, 300, 26, 1000, 200, 800, 150),
        "Instant" to intArrayOf(150, 50, 5, 12, 30, 200, 16, 120, 0, 120, 100)
    )

    fun apply(c: Context, name: String) {
        val p = presets[name] ?: return
        val e = sp(c).edit()
        keys.forEachIndexed { i, k -> e.putInt(k, p[i]) }
        e.apply()
    }

    fun reset(c: Context) {
        sp(c).edit().clear().putBoolean("setup", true).putInt("rev", i(c, "rev", 0) + 1).apply()
    }
}
