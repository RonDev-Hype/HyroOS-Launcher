package com.hyroos.launcher

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

class HyroNotif : NotificationListenerService() {
    companion object {
        var inst: HyroNotif? = null
    }
    override fun onListenerConnected() { inst = this }
    override fun onListenerDisconnected() { inst = null }
}

class HyroIME : InputMethodService() {
    private var shift = false
    private var nums = false
    private var kb: LinearLayout? = null

    override fun onCreateInputView(): View {
        val v = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFFD1D3D9.toInt())
            setPadding(dp(3), dp(6), dp(3), dp(8))
        }
        kb = v; render()
        return v
    }

    private fun key(t: String, w: Float, light: Boolean, a: () -> Unit) = TextView(this).apply {
        text = t; gravity = Gravity.CENTER; textSize = 19f; setTextColor(Color.BLACK)
        background = GradientDrawable().apply { setColor(if (light) Color.WHITE else 0xFFACB0BA.toInt()); cornerRadius = dp(6).toFloat() }
        layoutParams = LinearLayout.LayoutParams(0, dp(46), w).apply { setMargins(dp(3), dp(4), dp(3), dp(4)) }
        setOnClickListener { a() }
    }

    private fun type(t: String) {
        currentInputConnection?.commitText(t, 1)
        if (shift) { shift = false; render() }
    }

    private fun render() {
        val v = kb ?: return
        v.removeAllViews()
        val rows = if (nums) listOf("1234567890", "-/:;()\$&@\"", ".,?!'") else listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
        rows.forEachIndexed { i, r ->
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER
                if (i == 1 && !nums) setPadding(dp(16), 0, dp(16), 0)
            }
            if (i == 2 && !nums) row.addView(key(if (shift) "SHIFT" else "Shift", 1.5f, false) { shift = !shift; render() })
            for (ch in r) {
                val t = if (shift && !nums) ch.uppercase() else ch.toString()
                row.addView(key(t, 1f, true) { type(t) })
            }
            if (i == 2) row.addView(key("Del", 1.5f, false) { currentInputConnection?.deleteSurroundingText(1, 0) })
            v.addView(row)
        }
        val bottom = LinearLayout(this).apply { gravity = Gravity.CENTER }
        bottom.addView(key(if (nums) "ABC" else "123", 1.5f, false) { nums = !nums; render() })
        bottom.addView(key("space", 5f, true) { type(" ") })
        bottom.addView(key("return", 2f, false) {
            if (!sendDefaultEditorAction(true)) currentInputConnection?.commitText("\n", 1)
        })
        v.addView(bottom)
    }
}
