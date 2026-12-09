package com.hyroos.launcher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.ActivityOptions
import android.content.BroadcastReceiver
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.session.MediaSessionManager
import android.net.wifi.WifiManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.service.notification.StatusBarNotification
import android.text.Editable
import android.text.TextWatcher
import android.view.*
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.widget.*
import kotlin.math.roundToInt

class MainActivity : Activity() {
    private lateinit var root: FrameLayout
    private lateinit var content: LinearLayout
    private lateinit var ad: AppAdapter
    private var dock: LinearLayout? = null
    private var batt: TextView? = null
    private var ring: BatteryRing? = null
    private var allApps = listOf<App>()
    private var rev = -1
    private var overlay: FrameLayout? = null
    private var anim: ValueAnimator? = null
    private var iconRect = Rect()
    private var sheetView: FrameLayout? = null
    private var lockView: FrameLayout? = null
    private var torch = false
    private var launched = false
    private val h = Handler(Looper.getMainLooper())
    private var sm: SensorManager? = null
    private var sl: SensorEventListener? = null

    private val rcv = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_BATTERY_CHANGED -> { batt?.text = "Battery  " + bat(i) + "%"; ring?.let { it.level = bat(i); it.invalidate() } }
                Intent.ACTION_USER_PRESENT -> if (!launched && Prefs.b(this@MainActivity, "unlockanim", true)) pop()
                Intent.ACTION_SCREEN_OFF -> if (!launched && Prefs.b(this@MainActivity, "autolock", false)) showLock()
            }
        }
    }

    private inner class Root(c: Context) : FrameLayout(c) {
        private var dx = 0f
        private var dy = 0f
        private var zone = 0
        private var fired = false
        private val gd = GestureDetector(c, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (Prefs.b(this@MainActivity, "dtl", false) && sheetView == null) showLock()
                return true
            }
        })
        override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
            if (sheetView != null || lockView != null) return false
            gd.onTouchEvent(e)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dx = e.x; dy = e.y; fired = false
                    zone = if (e.y < dp(70)) 1 else if (e.y > height - dp(80)) 2 else 0
                }
                MotionEvent.ACTION_MOVE -> if (!fired && zone == 0) {
                    val mx = e.x - dx; val my = e.y - dy
                    if (mx < -dp(70) && Math.abs(mx) > Math.abs(my) * 1.6f && Prefs.b(this@MainActivity, "lib", true)) { fired = true; showLibrary(); return true }
                } else if (!fired) {
                    val m = e.y - dy
                    if (zone == 1 && m > dp(50)) { fired = true; swipeTop(e.x / width); return true }
                    if (zone == 2 && m < -dp(60)) { fired = true; showRecents(); return true }
                }
            }
            return false
        }
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        root = Root(this)
        root.setBackgroundColor(Color.argb(Prefs.i(this, "dim", 0) * 255 / 100, 0, 0, 0))
        setContentView(root)
        root.setOnLongClickListener { openSettings(); true }
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(8), dp(14), dp(16)) }
        content.addView(View(this), LinearLayout.LayoutParams(-1, dp(36)))
        if (Prefs.b(this, "widgets", true)) addClock()
        ad = AppAdapter(this, emptyList())
        val grid = GridView(this).apply {
            numColumns = Prefs.i(this@MainActivity, "cols", 4); verticalSpacing = dp(16)
            setPadding(dp(4), dp(10), dp(4), dp(10)); clipToPadding = false
            selector = ColorDrawable(0); adapter = ad
            setOnItemClickListener { _, v, p, _ ->
                val a = ad.items[p]
                val iv = (v as ViewGroup).getChildAt(0)
                if (a.kids != null) openFolder(a, iv) else launch(a, iv)
            }
            setOnItemLongClickListener { _, _, _, _ -> openSettings(); true }
        }
        val panel = LinearLayout(this).apply {
            if (Prefs.b(this@MainActivity, "panel", false)) background = glass(this@MainActivity, 32)
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        panel.addView(grid, LinearLayout.LayoutParams(-1, -1))
        content.addView(panel, LinearLayout.LayoutParams(-1, 0, 1f))
        if (Prefs.b(this, "lib", true)) content.addView(TextView(this).apply {
            text = "\u25CF   \u25CB"; setTextColor(Color.WHITE); textSize = 9f; gravity = Gravity.CENTER
            background = glass(this@MainActivity, 14, true); setPadding(dp(14), dp(4), dp(14), dp(4)); setOnClickListener { showLibrary() }
        }, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(4) })
        if (Prefs.b(this, "search", true)) {
            content.addView(TextView(this).apply {
                text = "Search"; setTextColor(0xCCFFFFFF.toInt()); textSize = 12f; gravity = Gravity.CENTER
                background = glass(this@MainActivity, 16, true); setPadding(dp(18), dp(6), dp(18), dp(6))
                setOnClickListener { showSearch() }
            }, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(6); bottomMargin = dp(10) })
        }
        if (Prefs.b(this, "dock", true)) buildDock()
        root.addView(content, FrameLayout.LayoutParams(-1, -1))

        val f = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED); addAction(Intent.ACTION_USER_PRESENT); addAction(Intent.ACTION_SCREEN_OFF)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(rcv, f, Context.RECEIVER_EXPORTED) else registerReceiver(rcv, f)
    }

    // ---------- home screen pieces ----------
    private fun addClock() {
        val style = Prefs.i(this, "cstyle", 0)
        val showB = Prefs.b(this, "battw", true)
        if (style == 2) { addWidgets(); return }
        if (style == 0) { // tall, translucent clock (like the lock screen)
            val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
            box.addView(TextClock(this).apply {
                format12Hour = "dd MM EEEE"; format24Hour = "dd MM EEEE"; textSize = 15f; setTextColor(0xDDFFFFFF.toInt())
                typeface = Typeface.DEFAULT_BOLD; setShadowLayer(6f, 0f, 1f, 0x66000000)
            })
            box.addView(tallClock(Prefs.i(this, "hcs", 88).toFloat()), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6); bottomMargin = dp(Prefs.i(this@MainActivity, "hcs", 88) * 9 / 10) })
            if (showB) {
                batt = TextView(this).apply {
                    background = glass(this@MainActivity, 16); setPadding(dp(14), dp(5), dp(14), dp(5))
                    setTextColor(Color.WHITE); textSize = 12f; text = "Battery  " + bat() + "%"
                }
                box.addView(batt, LinearLayout.LayoutParams(-2, -2))
            }
            content.addView(box, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        } else if (style == 1) { // glass cards
            val row = LinearLayout(this).apply { setPadding(0, 0, 0, dp(10)) }
            val clock = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; background = glass(this@MainActivity, 24)
                setPadding(dp(16), dp(10), dp(16), dp(10))
                addView(TextClock(context).apply { format12Hour = "h:mm"; format24Hour = "HH:mm"; textSize = 38f; setTextColor(Color.WHITE) })
                addView(TextClock(context).apply { format12Hour = "EEE, MMM d"; format24Hour = "EEE, MMM d"; textSize = 13f; setTextColor(0xCCFFFFFF.toInt()) })
            }
            row.addView(clock, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(10) })
            if (showB) {
                batt = TextView(this).apply {
                    background = glass(this@MainActivity, 24); setPadding(dp(16), dp(10), dp(16), dp(10))
                    setTextColor(Color.WHITE); textSize = 15f; gravity = Gravity.CENTER; text = "Battery  " + bat() + "%"
                }
                row.addView(batt, LinearLayout.LayoutParams(0, -1, 1f))
            }
            content.addView(row)
        }
    }

    private fun widgetCard(title: String, v: View, first: Boolean): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(FrameLayout(context).apply { background = glass(this@MainActivity, 26); addView(v, FrameLayout.LayoutParams(-1, -1)); setPadding(dp(10), dp(8), dp(10), dp(8)) }, LinearLayout.LayoutParams(-1, dp(150)))
        addView(TextView(context).apply { text = title; textSize = 11f; setTextColor(0xDDFFFFFF.toInt()); gravity = Gravity.CENTER; setPadding(0, dp(4), 0, 0) })
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { if (first) rightMargin = dp(12) }
    }

    private fun addWidgets() {
        val row = LinearLayout(this).apply { setPadding(dp(6), 0, dp(6), dp(8)) }
        ring = BatteryRing(this).apply { level = bat() }
        row.addView(widgetCard("Batteries", ring!!, true))
        row.addView(widgetCard("Calendar", calendarView(this), false))
        content.addView(row)
    }

    // tall condensed digits: stretched vertically, soft see-through white
    private fun tallClock(size: Float) = TextClock(this).apply {
        format12Hour = "hhmm"; format24Hour = "HHmm"; textSize = size
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD); setTextColor(Color.WHITE)
        alpha = 0.82f; scaleY = 1.9f; pivotY = 0f; includeFontPadding = false; setShadowLayer(14f, 0f, 2f, 0x33000000)
    }

    private fun mk(i: Intent): App? {
        val pm = packageManager
        val ri = pm.resolveActivity(i, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY) ?: return null
        val ai = ri.activityInfo
        if (ai.packageName == "android" || ai.packageName == packageName) return null
        return App(ri.loadLabel(pm).toString(), ri.loadIcon(pm),
            Intent(i).setClassName(ai.packageName, ai.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun buildDock() {
        val list = listOfNotNull(
            mk(Intent(Intent.ACTION_DIAL)),
            mk(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MESSAGING)),
            mk(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER)),
            mk(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
        )
        val d = LinearLayout(this).apply {
            background = glass(this@MainActivity, 34); gravity = Gravity.CENTER
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        val sz = dp(Prefs.i(this, "isz", 56))
        list.forEach { a ->
            val iv = ImageView(this).apply {
                setImageDrawable(a.icon)
                setOnClickListener { launch(a, this) }
                setOnTouchListener { v, e ->
                    when (e.actionMasked) {
                        MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.88f).scaleY(0.88f).setDuration(90).start()
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f).setDuration(160).start()
                    }
                    false
                }
            }
            d.addView(iv, LinearLayout.LayoutParams(0, sz, 1f))
        }
        dock = d
        content.addView(d, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })
    }

    private fun showSearch() = sheet { card ->
        val et = EditText(this).apply {
            hint = "Search apps"; setTextColor(Color.WHITE); setHintTextColor(0x88FFFFFF.toInt()); isSingleLine = true
        }
        val res = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun fill(q: String) {
            res.removeAllViews()
            val l = if (q.isBlank()) emptyList() else allApps.filter { it.label.contains(q, true) }.take(6)
            for (a in l) res.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, dp(6))
                addView(ImageView(context).apply { setImageDrawable(a.icon) }, LinearLayout.LayoutParams(dp(40), dp(40)))
                addView(tv(a.label, 16f).apply { setPadding(dp(12), 0, 0, 0) })
                setOnClickListener { val v = getChildAt(0); closeSheet(false); launch(a, v) }
            })
        }
        et.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) { fill(s?.toString() ?: "") }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        card.addView(et); card.addView(res)
        et.requestFocus()
    }

    override fun onResume() {
        super.onResume()
        launched = false
        if (!Prefs.b(this, "setup", false)) { startActivity(Intent(this, SetupActivity::class.java)); return }
        val r = Prefs.i(this, "rev", 0)
        if (rev != -1 && r != rev) { rev = r; recreate(); return }
        rev = r
        if (allApps.isEmpty()) loadApps()
        if (Build.VERSION.SDK_INT >= 31) try {
            window.setBackgroundBlurRadius(if (Prefs.b(this, "glass", true)) dp(Prefs.i(this, "blur", 30)) else 0)
        } catch (e: Exception) {}
        closeAnim()
        if (Prefs.b(this, "test", false)) {
            Prefs.sp(this).edit().putBoolean("test", false).apply()
            root.postDelayed({ allApps.firstOrNull()?.let { launch(it, dock?.getChildAt(0) ?: root, true) } }, 350)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        try { unregisterReceiver(rcv) } catch (e: Exception) {}
        sl?.let { sm?.unregisterListener(it) }
    }

    override fun onNewIntent(i: Intent?) { super.onNewIntent(i); closeSheet(false) }

    override fun onBackPressed() { if (sheetView != null) closeSheet() }

    private fun openSettings() = startActivity(Intent(this, SettingsActivity::class.java))

    private fun bat(i: Intent? = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))): Int {
        val l = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) ?: 0
        val s = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        return l * 100 / s
    }

    // ---------- apps and folders ----------
    private fun loadApps() {
        val pm = packageManager
        val q = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val list = pm.queryIntentActivities(q, 0).filter { it.activityInfo.packageName != packageName }.map {
            val ai = it.activityInfo
            Pair(App(it.loadLabel(pm).toString(), it.loadIcon(pm),
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                    .setClassName(ai.packageName, ai.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)), ai.applicationInfo.category)
        }.sortedBy { it.first.label.lowercase() }
        allApps = list.map { it.first }
        val used = HashSet<App>()
        val folders = ArrayList<App>()
        if (Prefs.b(this, "folders", true)) {
            val cats = linkedMapOf(
                "Games" to setOf(ApplicationInfo.CATEGORY_GAME),
                "Social" to setOf(ApplicationInfo.CATEGORY_SOCIAL),
                "Media" to setOf(ApplicationInfo.CATEGORY_AUDIO, ApplicationInfo.CATEGORY_VIDEO, ApplicationInfo.CATEGORY_IMAGE),
                "Work" to setOf(ApplicationInfo.CATEGORY_PRODUCTIVITY)
            )
            for ((name, set) in cats) {
                val kids = list.filter { it.second in set }.map { it.first }
                if (kids.size >= 2) { folders.add(App(name, folderIcon(this, kids), null, kids)); used.addAll(kids) }
            }
        }
        ad.items = folders + allApps.filter { it !in used }
        ad.notifyDataSetChanged()
    }

    private fun openFolder(f: App, src: View) {
        if (sheetView != null) return
        val kids = f.kids ?: return
        val scrim = FrameLayout(this).apply { setBackgroundColor(0x88000000.toInt()); setOnClickListener { closeSheet() } }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = glass(this@MainActivity, 32, true)
            setPadding(dp(16), dp(14), dp(16), dp(14)); alpha = 0f
        }
        box.addView(tv(f.label, 18f).apply { gravity = Gravity.CENTER })
        val g = GridView(this).apply {
            numColumns = 4; verticalSpacing = dp(10); selector = ColorDrawable(0)
            adapter = AppAdapter(this@MainActivity, kids)
            setOnItemClickListener { _, v, p, _ -> launch(kids[p], (v as ViewGroup).getChildAt(0)) }
        }
        box.addView(g, LinearLayout.LayoutParams(-1, minOf(4, (kids.size + 3) / 4) * dp(92)))
        scrim.addView(box, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER).apply { setMargins(dp(24), 0, dp(24), 0) })
        root.addView(scrim, FrameLayout.LayoutParams(-1, -1))
        sheetView = scrim
        val r = Rect(); src.getGlobalVisibleRect(r)
        box.post {
            val l = IntArray(2); box.getLocationOnScreen(l)
            box.pivotX = (r.centerX() - l[0]).toFloat(); box.pivotY = (r.centerY() - l[1]).toFloat()
            box.scaleX = 0.2f; box.scaleY = 0.2f
            box.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(340).setInterpolator(OvershootInterpolator(1f)).start()
        }
    }

    // ---------- sheets ----------
    private fun tv(t: String, sz: Float = 14f, col: Int = Color.WHITE) = TextView(this).apply {
        text = t; textSize = sz; setTextColor(col); setPadding(0, dp(4), 0, dp(6))
    }

    private fun sheet(build: (LinearLayout) -> Unit) {
        if (sheetView != null || lockView != null) return
        val scrim = FrameLayout(this).apply { setBackgroundColor(0x88000000.toInt()); setOnClickListener { closeSheet() } }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = glass(this@MainActivity, 30, true)
            setPadding(dp(16), dp(16), dp(16), dp(16)); setOnClickListener { }
        }
        build(card)
        scrim.addView(card, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply { setMargins(dp(12), dp(40), dp(12), 0) })
        root.addView(scrim, FrameLayout.LayoutParams(-1, -1))
        sheetView = scrim
        card.translationY = -dp(500).toFloat(); card.alpha = 0f
        card.animate().translationY(0f).alpha(1f).setDuration(280).setInterpolator(DecelerateInterpolator()).start()
    }

    private fun closeSheet(animate: Boolean = true) {
        val s = sheetView ?: return
        sheetView = null
        content.animate().cancel(); content.scaleX = 1f; content.scaleY = 1f; content.alpha = 1f
        if (animate) s.animate().alpha(0f).setDuration(180).withEndAction { root.removeView(s) }.start()
        else root.removeView(s)
    }

    private fun swipeTop(f: Float) {
        if (f < 0.33f) showNotifs() else if (f > 0.66f) showControl() else showLock()
    }

    private fun lbl(p: String) = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(p, 0)).toString()
    } catch (e: Exception) { p }

    private fun showNotifs() = sheet { card ->
        card.addView(tv("Notification Center", 20f))
        val ns = HyroNotif.inst
        if (ns == null) {
            card.addView(tv("Turn on notification access to see your notifications here.", 14f, 0xCCFFFFFF.toInt()))
            card.addView(Button(this).apply {
                text = "Enable access"
                setOnClickListener { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            })
        } else {
            val list = try {
                ns.activeNotifications.filter { it.isClearable }.sortedByDescending { it.postTime }
            } catch (e: Exception) { emptyList<StatusBarNotification>() }
            if (list.isEmpty()) card.addView(tv("No notifications", 14f, 0xCCFFFFFF.toInt()))
            else {
                val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                for (n in list) {
                    val e = n.notification.extras
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL; background = glass(this@MainActivity, 18)
                        setPadding(dp(14), dp(8), dp(14), dp(8))
                        setOnClickListener {
                            try { n.notification.contentIntent?.send() } catch (x: Exception) {}
                            ns.cancelNotification(n.key); closeSheet()
                        }
                    }
                    row.addView(tv(lbl(n.packageName), 11f, 0xFF9DFF8A.toInt()))
                    row.addView(tv(e.getCharSequence("android.title")?.toString() ?: "", 15f))
                    row.addView(tv(e.getCharSequence("android.text")?.toString() ?: "", 13f, 0xCCFFFFFF.toInt()))
                    col.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
                }
                card.addView(ScrollView(this).apply { addView(col) }, LinearLayout.LayoutParams(-1, dp(380)))
                card.addView(Button(this).apply {
                    text = "Clear all"
                    setOnClickListener { try { ns.cancelAllNotifications() } catch (x: Exception) {}; closeSheet() }
                })
            }
        }
    }

    private fun tile(txt: String, sub: String, g: String, on: Boolean, a: () -> Unit): View {
        val fg = if (on) Color.BLACK else Color.WHITE
        return LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), dp(8), dp(10), dp(8))
            background = if (on) GradientDrawable().apply { setColor(0xF2FFFFFF.toInt()); cornerRadius = dp(26).toFloat() } else glass(this@MainActivity, 26, true)
            addView(TextView(context).apply { text = g; textSize = 19f; gravity = Gravity.CENTER; setTextColor(if (on) 0xFF1A73E8.toInt() else fg) }, LinearLayout.LayoutParams(dp(28), -2))
            val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), 0, 0, 0) }
            col.addView(TextView(context).apply { text = txt; textSize = 12.5f; setTextColor(fg); typeface = Typeface.DEFAULT_BOLD; maxLines = 2 })
            if (sub.isNotEmpty()) col.addView(TextView(context).apply { text = sub; textSize = 10.5f; setTextColor(if (on) 0x99000000.toInt() else 0x99FFFFFF.toInt()) })
            addView(col)
            setOnClickListener { a() }
        }
    }

    private fun showControl(): Unit = sheet { card ->
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val air = Settings.Global.getInt(contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
        val wifi = try { (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).isWifiEnabled } catch (e: Exception) { false }
        val dnd = nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
        val saver = (getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isPowerSaveMode
        fun go(a: String) { try { startActivity(Intent(a).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) {}; closeSheet() }
        fun onoff(b: Boolean) = if (b) "On" else "Off"
        fun row(vararg v: View) = LinearLayout(this).apply { v.forEach { addView(it, LinearLayout.LayoutParams(0, dp(58), 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }) } }
        card.addView(row(
            tile("Wi-Fi", onoff(wifi), "\u2248", wifi) { go(if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_WIFI_SETTINGS) },
            tile("Mobile data", "", "\u21C5", false) { go(Settings.ACTION_DATA_ROAMING_SETTINGS) }))
        card.addView(row(
            tile("Personal hotspot", "", "\u221E", false) { go("android.settings.TETHER_SETTINGS") },
            tile("Bluetooth", "", "\u2731", false) { go(Settings.ACTION_BLUETOOTH_SETTINGS) }))
        val mid = LinearLayout(this).apply { gravity = Gravity.CENTER }
        val canW = Settings.System.canWrite(this)
        val bp = Pill(this, true, false) { l ->
            if (canW) Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, (l * 255).toInt().coerceIn(1, 255))
            else if (sheetView != null) { closeSheet(false); startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + packageName))) }
        }
        bp.level = Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val vp = Pill(this, true, false) { l -> am.setStreamVolume(AudioManager.STREAM_MUSIC, (l * max).roundToInt(), 0) }
        vp.level = am.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
        val ctl = try { (getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager).getActiveSessions(ComponentName(this, HyroNotif::class.java)).firstOrNull() } catch (e: Exception) { null }
        val music = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = glass(this@MainActivity, 26, true); setPadding(dp(12), dp(10), dp(12), dp(8))
            addView(tv(ctl?.metadata?.getString(android.media.MediaMetadata.METADATA_KEY_TITLE) ?: "Not Playing", 13f).apply { maxLines = 1; typeface = Typeface.DEFAULT_BOLD })
            val c = LinearLayout(context).apply { gravity = Gravity.CENTER }
            fun b(t: String, a: () -> Unit) = c.addView(tv(t, 20f).apply { gravity = Gravity.CENTER; setOnClickListener { a() } }, LinearLayout.LayoutParams(0, -2, 1f))
            b("\u25C0\u25C0") { ctl?.transportControls?.skipToPrevious() }
            b("\u25B6") { if (ctl?.playbackState?.state == 3) ctl?.transportControls?.pause() else ctl?.transportControls?.play() }
            b("\u25B6\u25B6") { ctl?.transportControls?.skipToNext() }
            addView(c)
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(music, LinearLayout.LayoutParams(-1, dp(96)).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
        col.addView(tile("Do Not Disturb", onoff(dnd), "\u263E", dnd) { go("android.settings.ZEN_MODE_SETTINGS") }, LinearLayout.LayoutParams(-1, dp(58)).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
        col.addView(tile("Airplane mode", onoff(air), "\u2708", air) { go(Settings.ACTION_AIRPLANE_MODE_SETTINGS) }, LinearLayout.LayoutParams(-1, dp(58)).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
        mid.addView(bp, LinearLayout.LayoutParams(dp(64), dp(236)).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
        mid.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        mid.addView(vp, LinearLayout.LayoutParams(dp(64), dp(236)).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
        card.addView(mid)
        card.addView(row(
            tile("Low Power Mode", onoff(saver), "\u26A1", saver) { go(Settings.ACTION_BATTERY_SAVER_SETTINGS) },
            tile("Display", "Dark, Eye comfort", "\u2600", false) { go(Settings.ACTION_DISPLAY_SETTINGS) }))
        card.addView(row(
            tile("Flashlight", onoff(torch), "\u2726", torch) {
                try { val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager; torch = !torch; cm.setTorchMode(cm.cameraIdList[0], torch) } catch (e: Exception) { torch = false }
                closeSheet(false); showControl()
            },
            tile("HyroOS", "Settings", "\u2699", false) { closeSheet(false); openSettings() }))
    }

    // ---------- app library (swipe left) ----------
    private fun showLibrary() {
        if (sheetView != null || lockView != null) return
        val scrim = SwipeFrame(this) { closeSheet() }.apply { setBackgroundColor(0x99000000.toInt()) }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(56), dp(14), dp(18)) }
        val adp = AppAdapter(this, allApps)
        val et = EditText(this).apply {
            hint = "App Library"; setTextColor(Color.WHITE); setHintTextColor(0x99FFFFFF.toInt()); isSingleLine = true
            background = glass(this@MainActivity, 20, true); setPadding(dp(18), dp(10), dp(18), dp(10))
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) { val q = s?.toString() ?: ""; adp.items = allApps.filter { it.label.contains(q, true) }; adp.notifyDataSetChanged() }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        val g = GridView(this).apply {
            numColumns = Prefs.i(this@MainActivity, "cols", 4); verticalSpacing = dp(16); selector = ColorDrawable(0); adapter = adp
            setPadding(0, dp(14), 0, dp(14)); clipToPadding = false
            setOnItemClickListener { _, v, p, _ -> val a = adp.items[p]; closeSheet(false); launch(a, (v as ViewGroup).getChildAt(0)) }
        }
        col.addView(et); col.addView(g, LinearLayout.LayoutParams(-1, 0, 1f))
        col.addView(TextView(this).apply { text = "\u25CB   \u25CF"; setTextColor(Color.WHITE); textSize = 9f; gravity = Gravity.CENTER })
        scrim.addView(col, FrameLayout.LayoutParams(-1, -1))
        root.addView(scrim, FrameLayout.LayoutParams(-1, -1))
        sheetView = scrim
        scrim.alpha = 0f; col.translationX = root.width * 0.18f
        scrim.animate().alpha(1f).setDuration(300).start()
        col.animate().translationX(0f).setDuration(340).setInterpolator(DecelerateInterpolator()).start()
        content.animate().scaleX(0.94f).scaleY(0.94f).alpha(0.35f).setDuration(300).start()
    }

    // ---------- recents ----------
    private fun addRecent(a: App) {
        val k = a.intent?.component?.flattenToString() ?: return
        val l = (Prefs.sp(this).getString("recents", "") ?: "").split("|").filter { it.isNotEmpty() && it != k }
        Prefs.sp(this).edit().putString("recents", (listOf(k) + l).take(8).joinToString("|")).apply()
    }

    private fun showRecents() {
        if (sheetView != null || lockView != null) return
        val keys = (Prefs.sp(this).getString("recents", "") ?: "").split("|").filter { it.isNotEmpty() }
        val list = keys.mapNotNull { k -> allApps.firstOrNull { it.intent?.component?.flattenToString() == k } }
        val stack = Prefs.i(this, "rstyle", 0) == 0
        val scrim = FrameLayout(this).apply { setBackgroundColor(0xAA000000.toInt()); setOnClickListener { closeSheet() } }
        if (list.isEmpty()) {
            scrim.addView(tv("No recent apps", 18f), FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        } else {
            val sc = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
            val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(40), 0, dp(40), 0) }
            list.forEachIndexed { i, a ->
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                    background = glass(this@MainActivity, 28, true)
                    addView(ImageView(context).apply { setImageDrawable(a.icon) }, LinearLayout.LayoutParams(dp(84), dp(84)))
                    addView(tv(a.label, 14f).apply { gravity = Gravity.CENTER })
                    if (stack) rotation = (i % 3 - 1) * 4f
                    setOnClickListener { launch(a, getChildAt(0)) }
                }
                row.addView(card, LinearLayout.LayoutParams(dp(190), dp(300)).apply {
                    if (i > 0) leftMargin = if (stack) -dp(110) else dp(16)
                })
            }
            sc.addView(row)
            scrim.addView(sc, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        }
        scrim.addView(Button(this).apply {
            text = "Clear all"
            setOnClickListener { Prefs.sp(this@MainActivity).edit().remove("recents").apply(); closeSheet() }
        }, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(60) })
        root.addView(scrim, FrameLayout.LayoutParams(-1, -1))
        sheetView = scrim
        scrim.alpha = 0f; scrim.animate().alpha(1f).setDuration(220).start()
    }

    // ---------- lock screen ----------
    private fun auth(ok: () -> Unit) {
        if (Build.VERSION.SDK_INT < 28) { ok(); return }
        try {
            val ex = mainExecutor
            val bp = android.hardware.biometrics.BiometricPrompt.Builder(this)
                .setTitle("HyroOS").setSubtitle("Unlock with fingerprint")
                .setNegativeButton("Cancel", ex) { _, _ -> }.build()
            bp.authenticate(CancellationSignal(), ex, object : android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(r: android.hardware.biometrics.BiometricPrompt.AuthenticationResult?) { ok() }
            })
        } catch (e: Exception) { ok() }
    }

    private fun sayHello(lv: FrameLayout) {
        val t = Prefs.sp(this).getString("hello", "hello") ?: "hello"
        if (t.isBlank()) return
        val tx = TextView(this).apply {
            text = t; textSize = 56f; typeface = Typeface.create("cursive", Typeface.ITALIC); setTextColor(Color.WHITE)
            setShadowLayer(12f, 0f, 2f, 0x66000000); clipBounds = Rect(0, 0, 0, 1)
        }
        lv.addView(tx, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER).apply { topMargin = dp(130) })
        tx.post {
            val w = tx.width; val hh = tx.height
            ValueAnimator.ofInt(0, w).apply {
                duration = 1000; interpolator = DecelerateInterpolator(1.3f)
                addUpdateListener { tx.clipBounds = Rect(0, 0, it.animatedValue as Int, hh) }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(an: Animator) { tx.animate().alpha(0f).setStartDelay(600).setDuration(500).withEndAction { lv.removeView(tx) }.start() }
                })
                start()
            }
        }
    }

    private fun showLock() {
        if (lockView != null) return
        closeSheet(false)
        val st = Prefs.i(this, "lstyle", 0) // 0 tall, 1 classic, 2 left
        val csz = Prefs.i(this, "lcs", 110).toFloat()
        val dimA = Prefs.i(this, "ldim", 35) * 255 / 100
        val intro = Prefs.b(this, "intro", true)
        val lv = FrameLayout(this).apply { setBackgroundColor(if (intro) Color.BLACK else Color.argb(dimA, 0, 0, 0)) }
        val rest = FrameLayout(this)   // fades in after the clock when the intro is on
        val g1 = Glow(this, GREEN)
        val g2 = Glow(this, 0xFF1AA0FF.toInt())
        rest.addView(g1, FrameLayout.LayoutParams(dp(380), dp(380), Gravity.TOP or Gravity.END).apply { topMargin = dp(40); rightMargin = -dp(100) })
        rest.addView(g2, FrameLayout.LayoutParams(dp(320), dp(320), Gravity.BOTTOM or Gravity.START).apply { bottomMargin = dp(60); leftMargin = -dp(100) })
        lv.addView(rest, FrameLayout.LayoutParams(-1, -1))
        val pill = TextView(this).apply {
            text = Build.MODEL.uppercase() + "   " + bat() + "%"; textSize = 11f; setTextColor(Color.WHITE)
            background = glass(this@MainActivity, 18); setPadding(dp(14), dp(6), dp(14), dp(6)); alpha = if (intro) 0f else 1f
        }
        val clockBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = if (st == 2) Gravity.START else Gravity.CENTER_HORIZONTAL
            setPadding(dp(32), 0, dp(32), 0)
            addView(TextClock(context).apply {
                format12Hour = "EEEE, MMMM d"; format24Hour = "EEEE, MMMM d"; textSize = 17f
                typeface = Typeface.DEFAULT_BOLD; setTextColor(0xEEFFFFFF.toInt()); setShadowLayer(6f, 0f, 1f, 0x66000000)
            })
            if (st == 0) addView(tallClock(csz), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10); bottomMargin = dp((csz * 0.95f).toInt()) })
            else addView(TextClock(context).apply {
                format12Hour = "h:mm"; format24Hour = "HH:mm"; textSize = csz * 0.76f
                typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL); setTextColor(Color.WHITE)
            })
            addView(pill)
        }
        lv.addView(clockBox, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply { topMargin = dp(80) })
        val ns = HyroNotif.inst
        val all = try { ns?.activeNotifications?.filter { it.isClearable }?.sortedByDescending { it.postTime } ?: emptyList() } catch (e: Exception) { emptyList<StatusBarNotification>() }
        if (Prefs.b(this, "lnotif", true) && all.isNotEmpty()) {
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            for (n in all.take(3)) col.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; background = glass(this@MainActivity, 18); setPadding(dp(14), dp(6), dp(14), dp(6))
                addView(tv(lbl(n.packageName), 11f, 0xFF9DFF8A.toInt()).apply { setPadding(0, 0, 0, 0) })
                addView(tv(n.notification.extras.getCharSequence("android.title")?.toString() ?: "", 14f).apply { maxLines = 1 })
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
            rest.addView(col, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(dp(24), 0, dp(24), dp(190)) })
        }
        val fs = dp(Prefs.i(this, "fpsize", 76))
        rest.addView(FpButton(this).apply { setOnClickListener { auth { unlock() } } },
            FrameLayout.LayoutParams(fs, fs, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(84) })
        if (Prefs.b(this, "lbtn", true)) {
            val tb = RoundBtn(this, 0)
            tb.setOnClickListener { try {
                val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
                torch = !torch; cm.setTorchMode(cm.cameraIdList[0], torch); tb.on = torch; tb.invalidate()
            } catch (e: Exception) { torch = false } }
            val cb = RoundBtn(this, 1)
            cb.setOnClickListener { unlock(false); try { startActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) {} }
            rest.addView(tb, FrameLayout.LayoutParams(dp(52), dp(52), Gravity.BOTTOM or Gravity.START).apply { bottomMargin = dp(40); leftMargin = dp(26) })
            rest.addView(cb, FrameLayout.LayoutParams(dp(52), dp(52), Gravity.BOTTOM or Gravity.END).apply { bottomMargin = dp(40); rightMargin = dp(26) })
        }
        rest.addView(tv("\u2022  " + all.size + " Notification", 12f, 0xCCFFFFFF.toInt()).apply { gravity = Gravity.CENTER },
            FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { bottomMargin = dp(52) })
        rest.addView(View(this).apply { background = GradientDrawable().apply { setColor(0xCCFFFFFF.toInt()); cornerRadius = dp(3).toFloat() } },
            FrameLayout.LayoutParams(dp(140), dp(5), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(10) })
        var y0 = 0f
        lv.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> y0 = e.rawY
                MotionEvent.ACTION_MOVE -> { val d = (e.rawY - y0).coerceAtMost(0f); lv.translationY = d; lv.alpha = 1f + d / (lv.height * 1.3f) }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    if (lv.translationY < -dp(140)) unlock() else lv.animate().translationY(0f).alpha(1f).setDuration(220).start()
            }
            true
        }
        root.addView(lv, FrameLayout.LayoutParams(-1, -1))
        lockView = lv
        if (intro) {
            // 1) clock alone on black  2) wallpaper and widgets fade in  3) greeting writes itself
            rest.alpha = 0f
            lv.postDelayed({
                if (lockView !== lv) return@postDelayed
                ValueAnimator.ofInt(255, dimA).apply {
                    duration = 700; addUpdateListener { lv.setBackgroundColor(Color.argb(it.animatedValue as Int, 0, 0, 0)) }; start()
                }
                rest.animate().alpha(1f).setDuration(700).start(); pill.animate().alpha(1f).setDuration(700).start()
                sayHello(lv)
            }, 350)
        } else {
            lv.alpha = 0f; lv.scaleX = 1.1f; lv.scaleY = 1.1f
            lv.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(300).start()
        }
        val m = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val l = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                val x = -e.values[0]; val y = e.values[1]
                g1.translationX = x * dp(6); g1.translationY = y * dp(6)
                g2.translationX = -x * dp(4); g2.translationY = -y * dp(4)
                clockBox.translationX = x * dp(2); clockBox.translationY = y * dp(2)
            }
            override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        }
        sm = m; sl = l
        m.registerListener(l, m.getDefaultSensor(Sensor.TYPE_ACCELEROMETER), SensorManager.SENSOR_DELAY_UI)
    }

    private fun pop() {
        content.scaleX = 0.92f; content.scaleY = 0.92f; content.alpha = 0.5f
        content.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(380).setInterpolator(DecelerateInterpolator()).start()
    }

    private fun unlock(animate: Boolean = true) {
        val lv = lockView ?: return
        lockView = null
        sl?.let { sm?.unregisterListener(it) }
        if (animate && Prefs.b(this, "unlockanim", true)) {
            val a = lv.animate().setDuration(320).withEndAction { root.removeView(lv) }
            when (Prefs.i(this, "ustyle", 0)) {
                0 -> a.alpha(0f).scaleX(1.25f).scaleY(1.25f)
                1 -> a.translationY(-lv.height.toFloat()).alpha(0f)
                else -> a.alpha(0f)
            }
            a.start(); pop()
        } else root.removeView(lv)
    }

    // ---------- app open / close animation ----------
    private fun closeAnim() {
        val ov = overlay ?: return
        if (Prefs.i(this, "astyle", 1) == 1 && Prefs.b(this, "cclose", true)) runCenter(ov, { removeOverlay() }, true)
        else run(false) { removeOverlay() }
    }

    private fun removeOverlay() { overlay?.let { root.removeView(it) }; overlay = null }

    private fun launch(a: App, icon: View, demo: Boolean = false) {
        val intent = a.intent
        if (intent == null && !demo) return
        anim?.cancel(); removeOverlay()
        val r = Rect(); icon.getGlobalVisibleRect(r)
        val loc = IntArray(2); root.getLocationOnScreen(loc); r.offset(-loc[0], -loc[1])
        if (r.isEmpty) r.set(root.width / 2 - dp(28), root.height - dp(120), root.width / 2 + dp(28), root.height - dp(64))
        iconRect = r
        closeSheet(false)
        if (!demo) { addRecent(a); launched = true }
        if (Prefs.b(this, "haptic", true)) icon.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        val isz = dp(Prefs.i(this, "isz", 56))
        val ov = FrameLayout(this).apply {
            background = GradientDrawable().apply { setColor(0xFF14181F.toInt()); cornerRadius = dp(15).toFloat() }
            addView(ImageView(context).apply { setImageDrawable(a.icon) }, FrameLayout.LayoutParams(isz, isz, Gravity.CENTER))
        }
        overlay = ov
        root.addView(ov, FrameLayout.LayoutParams(r.width(), r.height()).apply { leftMargin = r.left; topMargin = r.top })
        // the app opens with NO system animation: our overlay is already full screen
        val start = {
            if (demo) closeAnim()
            else try {
                startActivity(intent, ActivityOptions.makeCustomAnimation(this, 0, 0).toBundle()); overridePendingTransition(0, 0)
            } catch (e: Exception) { removeOverlay() }
        }
        if (Prefs.i(this, "astyle", 1) == 1) runCenter(ov, start)
        else if (Prefs.b(this, "par", true) && !demo) { start(); run(true) } else run(true) { start() }
    }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

    private fun easing(r: Float, s: Float): TimeInterpolator = when (Prefs.i(this, "ease", 0)) {
        1 -> OvershootInterpolator(1.1f)
        2 -> PathInterpolator(0.2f, 0f, 0f, 1f)
        3 -> LinearInterpolator()
        else -> PathInterpolator(0.3f - 0.2f * r, 0f, 1f - 0.8f * s, 1f)
    }

    // stage 1: icon slowly grows and glides to the screen center. stage 2: it fills the screen. then the app starts.
    private fun runCenter(ov: FrameLayout, done: () -> Unit, reverse: Boolean = false) {
        anim?.cancel()
        val W = root.width; val H = root.height
        val cs = dp(Prefs.i(this, "cs", 120))
        val mid = Rect(W / 2 - cs / 2, H / 2 - cs / 2, W / 2 + cs / 2, H / 2 + cs / 2)
        val full = Rect(0, 0, W, H)
        val d1 = Prefs.i(this, "d1", 380).coerceAtLeast(1); val hold = Prefs.i(this, "hold", 60); val d2 = Prefs.i(this, "d2", 320).coerceAtLeast(1)
        val total = d1 + hold + d2
        val e1 = easing(Prefs.i(this, "resp", 60) / 100f, Prefs.i(this, "smooth", 6) / 10f)
        val e2 = PathInterpolator(0.3f, 0f, 0.2f, 1f)
        val k0 = dp(Prefs.i(this, "c0", 15)).toFloat(); val k1 = dp(Prefs.i(this, "c1", 40)).toFloat(); val k2 = dp(Prefs.i(this, "ce", 36)).toFloat()
        val fade = Prefs.b(this, "ifade", true)
        val bg = ov.background as GradientDrawable
        val lp = ov.layoutParams as FrameLayout.LayoutParams
        val ic = ov.getChildAt(0)
        val ilp = ic.layoutParams as FrameLayout.LayoutParams
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = total.toLong(); interpolator = LinearInterpolator()
            addUpdateListener {
                var t = (it.animatedValue as Float) * total
                if (reverse) t = total - t
                val from: Rect; val to: Rect; val p: Float
                if (t < d1) { from = iconRect; to = mid; p = e1.getInterpolation(t / d1); bg.cornerRadius = lerp(k0, k1, p); ic.alpha = 1f }
                else if (t < d1 + hold) { from = mid; to = mid; p = 0f; bg.cornerRadius = k1; ic.alpha = 1f }
                else { from = mid; to = full; p = e2.getInterpolation((t - d1 - hold) / d2); bg.cornerRadius = lerp(k1, k2, p)
                    if (fade) ic.alpha = 1f - p }
                lp.leftMargin = lerp(from.left.toFloat(), to.left.toFloat(), p).toInt()
                lp.topMargin = lerp(from.top.toFloat(), to.top.toFloat(), p).toInt()
                lp.width = lerp(from.width().toFloat(), to.width().toFloat(), p).toInt()
                lp.height = lerp(from.height().toFloat(), to.height().toFloat(), p).toInt()
                val s = (minOf(lp.width, lp.height) * 0.62f).toInt()
                ilp.width = s; ilp.height = s
                ov.layoutParams = lp
            }
            addListener(object : AnimatorListenerAdapter() {
                var cancelled = false
                override fun onAnimationCancel(an: Animator) { cancelled = true }
                override fun onAnimationEnd(an: Animator) { if (!cancelled) done() }
            })
            start()
        }
    }

    private fun run(forward: Boolean, done: (() -> Unit)? = null) {
        val ov = overlay ?: return
        anim?.cancel()
        val full = Rect(0, 0, root.width, root.height)
        val from = if (forward) iconRect else full
        val to = if (forward) full else iconRect
        val a = dp(Prefs.i(this, if (forward) "c0" else "c2", if (forward) 15 else 280)).toFloat()
        val m = dp(Prefs.i(this, "c1", 40)).toFloat()
        val z = dp(Prefs.i(this, if (forward) "c2" else "cc", if (forward) 280 else 20)).toFloat()
        val r = Prefs.i(this, "resp", 60) / 100f
        val s = Prefs.i(this, "smooth", 6) / 10f
        val ms = Prefs.i(this, "dur", 400).coerceAtLeast(1).toLong()
        val bg = ov.background as GradientDrawable
        val lp = ov.layoutParams as FrameLayout.LayoutParams
        val ic = ov.getChildAt(0)
        val ilp = ic.layoutParams as FrameLayout.LayoutParams
        val isz = dp(Prefs.i(this, "isz", 56))
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ms
            interpolator = PathInterpolator(0.3f - 0.2f * r, 0f, 1f - 0.8f * s, 1f)
            addUpdateListener {
                val p = it.animatedValue as Float
                lp.leftMargin = lerp(from.left.toFloat(), to.left.toFloat(), p).toInt()
                lp.topMargin = lerp(from.top.toFloat(), to.top.toFloat(), p).toInt()
                lp.width = lerp(from.width().toFloat(), to.width().toFloat(), p).toInt()
                lp.height = lerp(from.height().toFloat(), to.height().toFloat(), p).toInt()
                ov.layoutParams = lp
                if (Prefs.i(this@MainActivity, "astyle", 1) == 1) { ilp.width = isz; ilp.height = isz; ic.alpha = 1f }
                bg.cornerRadius = if (p < 0.5f) lerp(a, m, p * 2) else lerp(m, z, (p - 0.5f) * 2)
            }
            addListener(object : AnimatorListenerAdapter() {
                var cancelled = false
                override fun onAnimationCancel(an: Animator) { cancelled = true }
                override fun onAnimationEnd(an: Animator) { if (!cancelled) done?.invoke() }
            })
            start()
        }
    }
}
