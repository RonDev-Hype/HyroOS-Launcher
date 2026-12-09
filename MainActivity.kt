package com.hyroos.launcher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.ActivityOptions
import android.content.BroadcastReceiver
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
                Intent.ACTION_BATTERY_CHANGED -> batt?.text = "Battery  " + bat(i) + "%"
                Intent.ACTION_USER_PRESENT -> if (!launched && Prefs.b(this@MainActivity, "unlockanim", true)) pop()
                Intent.ACTION_SCREEN_OFF -> if (!launched && Prefs.b(this@MainActivity, "autolock", false)) showLock()
            }
        }
    }

    private inner class Root(c: Context) : FrameLayout(c) {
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
                    dy = e.y; fired = false
                    zone = if (e.y < dp(70)) 1 else if (e.y > height - dp(80)) 2 else 0
                }
                MotionEvent.ACTION_MOVE -> if (!fired && zone != 0) {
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
        if (style == 0) { // tall, translucent clock (like the lock screen)
            val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
            box.addView(TextClock(this).apply {
                format12Hour = "dd MM EEEE"; format24Hour = "dd MM EEEE"; textSize = 15f; setTextColor(0xDDFFFFFF.toInt())
                typeface = Typeface.DEFAULT_BOLD; setShadowLayer(6f, 0f, 1f, 0x66000000)
            })
            box.addView(tallClock(Prefs.i(this, "hcs", 88).toFloat()), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6); bottomMargin = dp(Prefs.i(this@MainActivity, "hcs", 88) * 7 / 10) })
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

    // tall condensed digits: stretched vertically, soft see-through white
    private fun tallClock(size: Float) = TextClock(this).apply {
        format12Hour = "hhmm"; format24Hour = "HHmm"; textSize = size
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD); setTextColor(Color.WHITE)
        alpha = 0.82f; scaleY = 1.7f; pivotY = 0f; includeFontPadding = false; setShadowLayer(14f, 0f, 2f, 0x33000000)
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
        if (overlay != null) run(false) { removeOverlay() }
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

    private fun showControl() = sheet { card ->
        card.addView(tv("Control Center", 20f))
        val grid = LinearLayout(this)
        fun tile(t: String, a: (TextView) -> Unit) {
            grid.addView(TextView(this).apply {
                text = t; gravity = Gravity.CENTER; setTextColor(Color.WHITE); textSize = 11f
                background = glass(this@MainActivity, 20); setPadding(0, dp(22), 0, dp(22))
                setOnClickListener { a(this) }
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
        }
        tile("Wi-Fi") {
            startActivity(Intent(if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_WIFI_SETTINGS))
            closeSheet()
        }
        tile("Bluetooth") { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)); closeSheet() }
        tile("Torch") { t ->
            try {
                val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
                torch = !torch
                cm.setTorchMode(cm.cameraIdList[0], torch)
                t.text = if (torch) "Torch on" else "Torch"
            } catch (e: Exception) { torch = false }
        }
        tile("Airplane") { startActivity(Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)); closeSheet() }
        tile("HyroOS") { closeSheet(false); openSettings() }
        card.addView(grid)
        card.addView(tv("Brightness", 13f, 0xCCFFFFFF.toInt()))
        if (Settings.System.canWrite(this)) {
            val bp = Pill(this, false, false) { l ->
                Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, (l * 255).toInt().coerceIn(1, 255))
            }
            bp.level = Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f
            card.addView(bp, LinearLayout.LayoutParams(-1, dp(40)))
        } else {
            card.addView(Button(this).apply {
                text = "Allow brightness control"
                setOnClickListener {
                    startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + packageName)))
                    closeSheet()
                }
            })
        }
        card.addView(tv("Volume", 13f, 0xCCFFFFFF.toInt()))
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val vp = Pill(this, false, true) { l -> am.setStreamVolume(AudioManager.STREAM_MUSIC, (l * max).roundToInt(), 0) }
        vp.level = am.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
        card.addView(vp, LinearLayout.LayoutParams(-1, dp(40)))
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

    private fun showLock() {
        if (lockView != null) return
        closeSheet(false)
        val st = Prefs.i(this, "lstyle", 0) // 0 tall, 1 classic, 2 left
        val csz = Prefs.i(this, "lcs", 110).toFloat()
        val lv = FrameLayout(this).apply { setBackgroundColor(Color.argb(Prefs.i(this@MainActivity, "ldim", 35) * 255 / 100, 0, 0, 0)) }
        val g1 = Glow(this, GREEN)
        val g2 = Glow(this, 0xFF1AA0FF.toInt())
        lv.addView(g1, FrameLayout.LayoutParams(dp(380), dp(380), Gravity.TOP or Gravity.END).apply { topMargin = dp(40); rightMargin = -dp(100) })
        lv.addView(g2, FrameLayout.LayoutParams(dp(320), dp(320), Gravity.BOTTOM or Gravity.START).apply { bottomMargin = dp(60); leftMargin = -dp(100) })
        val clockBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = if (st == 2) Gravity.START else Gravity.CENTER_HORIZONTAL
            setPadding(dp(32), 0, dp(32), 0)
            addView(TextClock(context).apply {
                format12Hour = "EEEE, MMMM d"; format24Hour = "EEEE, MMMM d"; textSize = 17f
                typeface = Typeface.DEFAULT_BOLD; setTextColor(0xEEFFFFFF.toInt()); setShadowLayer(6f, 0f, 1f, 0x66000000)
            })
            if (st == 0) addView(tallClock(csz), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10); bottomMargin = (csz * 0.75f).toInt().let { dp(it) } })
            else addView(TextClock(context).apply {
                format12Hour = "h:mm"; format24Hour = "HH:mm"; textSize = csz * 0.76f
                typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL); setTextColor(Color.WHITE)
            })
        }
        lv.addView(clockBox, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply { topMargin = dp(90) })
        if (Prefs.b(this, "lnotif", true)) HyroNotif.inst?.let { ns ->
            val list = try { ns.activeNotifications.filter { it.isClearable }.sortedByDescending { it.postTime }.take(3) } catch (e: Exception) { emptyList<StatusBarNotification>() }
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            for (n in list) col.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; background = glass(this@MainActivity, 18); setPadding(dp(14), dp(6), dp(14), dp(6))
                addView(tv(lbl(n.packageName), 11f, 0xFF9DFF8A.toInt()).apply { setPadding(0, 0, 0, 0) })
                addView(tv(n.notification.extras.getCharSequence("android.title")?.toString() ?: "", 14f).apply { maxLines = 1 })
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
            lv.addView(col, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(dp(24), 0, dp(24), dp(190)) })
        }
        val fs = dp(Prefs.i(this, "fpsize", 76))
        lv.addView(FpButton(this).apply { setOnClickListener { auth { unlock() } } },
            FrameLayout.LayoutParams(fs, fs, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(80) })
        if (Prefs.b(this, "lbtn", true)) {
            val tb = RoundBtn(this, 0)
            tb.setOnClickListener { try {
                val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
                torch = !torch; cm.setTorchMode(cm.cameraIdList[0], torch); tb.on = torch; tb.invalidate()
            } catch (e: Exception) { torch = false } }
            val cb = RoundBtn(this, 1)
            cb.setOnClickListener { unlock(false); try { startActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) {} }
            lv.addView(tb, FrameLayout.LayoutParams(dp(52), dp(52), Gravity.BOTTOM or Gravity.START).apply { bottomMargin = dp(92); leftMargin = dp(40) })
            lv.addView(cb, FrameLayout.LayoutParams(dp(52), dp(52), Gravity.BOTTOM or Gravity.END).apply { bottomMargin = dp(92); rightMargin = dp(40) })
        }
        lv.addView(tv("Swipe up to unlock", 13f, 0xCCFFFFFF.toInt()).apply { gravity = Gravity.CENTER },
            FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { bottomMargin = dp(30) })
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
        lv.alpha = 0f; lv.scaleX = 1.1f; lv.scaleY = 1.1f
        lv.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(300).start()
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
            if (demo) run(false) { removeOverlay() }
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
    private fun runCenter(ov: FrameLayout, done: () -> Unit) {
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
                val t = (it.animatedValue as Float) * total
                val from: Rect; val to: Rect; val p: Float
                if (t < d1) { from = iconRect; to = mid; p = e1.getInterpolation(t / d1); bg.cornerRadius = lerp(k0, k1, p) }
                else if (t < d1 + hold) { from = mid; to = mid; p = 0f; bg.cornerRadius = k1 }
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
