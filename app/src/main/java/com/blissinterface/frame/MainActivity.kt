package com.blissinterface.frame

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.media.AudioManager
import android.media.ExifInterface
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.TextView
import android.widget.Switch
import android.webkit.WebView
import android.webkit.WebViewClient
import android.window.OnBackInvokedDispatcher
import kotlin.math.roundToInt
import android.text.SpannableStringBuilder
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import java.text.SimpleDateFormat
import java.util.Date
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/** Thin rounded progress/volume bar you can drag. */
private class Bar(ctx: Context, val onChange: (Float, Boolean) -> Unit) : View(ctx) {
    var dragging = false
    var fraction = 0f
        set(v) { field = v.coerceIn(0f, 1f); invalidate() }
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x40FFFFFF }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xEEFFFFFF.toInt() }

    override fun onDraw(c: Canvas) {
        val thick = 6f * resources.displayMetrics.density
        val cy = height / 2f
        c.drawRoundRect(RectF(0f, cy - thick / 2, width.toFloat(), cy + thick / 2), thick / 2, thick / 2, track)
        c.drawRoundRect(RectF(0f, cy - thick / 2, width * fraction, cy + thick / 2), thick / 2, thick / 2, fill)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent.requestDisallowInterceptTouchEvent(true)
                dragging = true
                fraction = e.x / width
                onChange(fraction, false)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                onChange(fraction, true)
            }
        }
        return true
    }
}

class MainActivity : Activity() {

    // Material 3 (dark) tonal palette
    private val cBg = 0xFF141218.toInt()
    private val cSurface = 0xFF211F26.toInt()
    private val cSurfaceHigh = 0xFF2B2930.toInt()
    private val cPrimary = 0xFF9CCBFF.toInt()
    private val cPrimaryContainer = 0xFF24496B.toInt()
    private val cOnPrimaryContainer = 0xFFD3E8FF.toInt()
    private val cOnSurface = 0xFFE6E0E9.toInt()
    private val cOnSurfaceVar = 0xFFCAC4D0.toInt()
    private val medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    private val h = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("frame", MODE_PRIVATE) }
    private val audio by lazy { getSystemService(AudioManager::class.java) }

    private lateinit var views: List<View>
    private lateinit var dock: LinearLayout
    private lateinit var displayPanel: FrameDisplayPanel
    private val navIcons = mutableListOf<ImageView>()
    private var section = 0

    // Home
    private lateinit var photo: ImageView
    private lateinit var homeHint: TextView
    private lateinit var homeClock: TextView
    private lateinit var liveTitle: TextView
    private lateinit var liveArtist: TextView
    private lateinit var liveArt: ImageView
    private lateinit var livePlay: ImageView
    private lateinit var liveCard: View
    private lateinit var weatherSummary: TextView
    private lateinit var homeWeatherSummary: TextView
    private var weatherRequestId = 0
    private var notificationAccessCard: View? = null
    private lateinit var homeWeatherCard: View
    private lateinit var homeLiveLayoutParams: FrameLayout.LayoutParams
    private var pendingWebAppName: String? = null
    private var pendingWebAppUrl: String? = null
    private var pendingWebAppOriginal: String? = null
    private val webAppIconRequest = 42
    private var photos: List<Uri> = emptyList()
    private var idx = 0

    // Apps
    private lateinit var grid: GridLayout

    // Media
    private lateinit var mediaBg: FrameLayout
    private lateinit var mediaRoot: LinearLayout
    private lateinit var rightCol: LinearLayout
    private lateinit var art: ImageView
    private lateinit var mTitle: TextView
    private lateinit var mArtist: TextView
    private lateinit var elapsed: TextView
    private lateinit var remaining: TextView
    private lateinit var seek: Bar
    private lateinit var vol: Bar
    private lateinit var playIcon: ImageView
    private var controller: MediaController? = null
    private var mediaError: String? = null
    private var macPlayback: MacPlayback? = null
    private var macArtwork: Bitmap? = null
    private var macPlaybackUpdatedAt = 0L
    private var lastMacPollAt = 0L
    private var macRequestRunning = false
    private var macConnectionCard: View? = null
    private var pendingMacVolume = 0f
    private var macVolumeUpdate: Runnable? = null

    private data class MacPlayback(
        val source: String,
        val title: String,
        val artist: String,
        val album: String,
        val artworkKey: String,
        val durationMs: Long,
        val positionMs: Long,
        val isPlaying: Boolean,
        val volume: Int
    )

    private val slide = object : Runnable {
        override fun run() { nextPhoto(); h.postDelayed(this, 20000) }
    }
    private val tick = object : Runnable {
        override fun run() {
            pollMacPlayback()
            if (macPlayback != null && SystemClock.elapsedRealtime() - macPlaybackUpdatedAt > 5_000L) {
                macPlayback = null
                macPlaybackUpdatedAt = 0L
                renderMedia()
            }
            updateProgress(); renderLiveActivity(); updateClockDisplay(); h.postDelayed(this, 1000)
        }
    }
    private val mediaCb = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = renderMedia()
        override fun onPlaybackStateChanged(state: PlaybackState?) = renderMedia()
    }
    private val sessionsListener =
        MediaSessionManager.OnActiveSessionsChangedListener { pickController(it) }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    // ---------- small UI helpers ----------

    private fun shape(color: Int, radiusDp: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
    }

    private fun ripple(color: Int, radiusDp: Int) =
        RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), shape(color, radiusDp), shape(Color.WHITE, radiusDp))

    private fun round(v: View, radiusDp: Int) {
        v.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, o: Outline) {
                o.setRoundRect(0, 0, view.width, view.height, dp(radiusDp).toFloat())
            }
        }
        v.clipToOutline = true
    }

    private fun icon(res: Int, sizeDp: Int, tint: Int, onClick: (() -> Unit)? = null) =
        ImageView(this).apply {
            setImageResource(res)
            setColorFilter(tint)
            if (onClick != null) setOnClickListener { onClick() }
            setPadding(dp(sizeDp / 6), dp(sizeDp / 6), dp(sizeDp / 6), dp(sizeDp / 6))
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        }

    private fun card(label: String, sub: String?, color: Int, textColor: Int, onClick: () -> Unit): View {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(28), dp(20), dp(28), dp(20))
            background = ripple(color, 24)
            isClickable = true
            setOnClickListener { onClick() }
        }
        c.addView(TextView(this).apply {
            text = label; textSize = 20f; typeface = medium; setTextColor(textColor)
        })
        if (sub != null) c.addView(TextView(this).apply {
            text = sub; textSize = 14f; setTextColor(textColor and 0x00FFFFFF or 0xB3000000.toInt())
        })
        return c
    }

    private fun updateHomeLivePosition(weatherVisible: Boolean) {
        val weatherParams = homeWeatherCard.layoutParams as FrameLayout.LayoutParams
        homeLiveLayoutParams.bottomMargin = if (weatherVisible) {
            weatherParams.bottomMargin + homeWeatherCard.height + dp(16)
        } else {
            dp(84)
        }
        liveCard.layoutParams = homeLiveLayoutParams
    }

    // ---------- lifecycle ----------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this).apply { setBackgroundColor(cBg) }
        val content = FrameLayout(this)
        root.addView(content, FrameLayout.LayoutParams(-1, -1))

        displayPanel = FrameDisplayPanel(this)
        displayPanel.onImmersiveModeChanged = { immersive ->
            if (::dock.isInitialized && section == 3) {
                dock.visibility = if (immersive) View.GONE else View.VISIBLE
            }
        }
        views = listOf(buildHome(), buildApps(), buildMedia(), displayPanel, buildSettings())
        views.forEach { content.addView(it, FrameLayout.LayoutParams(-1, -1)) }

        dock = buildDock()
        updateDisplayNavigationVisibility()
        root.addView(dock, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
            .apply { topMargin = dp(20) })
        setContentView(root)
        applyMediaLayout()
        show(0)

        onBackInvokedDispatcher.registerOnBackInvokedCallback(
            OnBackInvokedDispatcher.PRIORITY_DEFAULT
        ) {
            if (section == 3 && displayPanel.isConnected) {
                if (dock.visibility != View.VISIBLE) dock.visibility = View.VISIBLE
                else show(0)
            } else {
                show(0)
            }
        }

        if (checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.READ_MEDIA_IMAGES), 1)
        }
    }

    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(code, p, r)
        loadPhotos()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyMediaLayout()
        refreshApps()
    }

    override fun onResume() {
        super.onResume()
        loadPhotos()
        h.removeCallbacks(slide); h.postDelayed(slide, 20000)
        h.removeCallbacks(tick); h.post(tick)
        connectMedia()
        pollMacPlayback(force = true)
        refreshApps()
        renderLiveActivity()
        refreshWeather()
        syncVolume()
        if (isNotificationAccessEnabled()) notificationAccessCard?.visibility = View.GONE
    }

    override fun onPause() {
        super.onPause()
        h.removeCallbacks(slide)
        h.removeCallbacks(tick)
    }

    override fun onDestroy() {
        if (::displayPanel.isInitialized) displayPanel.dispose()
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.hasCategory(Intent.CATEGORY_HOME)) show(0)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    // ---------- DOCK (top navigation) ----------

    private fun buildDock(): LinearLayout {
        val d = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = shape(0xE62B2930.toInt(), 40)
            setPadding(dp(8), dp(10), dp(8), dp(10))
            clipChildren = false
            clipToPadding = false
            elevation = dp(8).toFloat()
        }
        val icons = listOf(R.drawable.ic_home, R.drawable.ic_apps, R.drawable.ic_media, R.drawable.ic_display, R.drawable.ic_settings)
        icons.forEachIndexed { i, res ->
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                clipChildren = false
                clipToPadding = false
                setOnClickListener { show(i) }
            }
            val img = ImageView(this).apply {
                setImageResource(res)
                scaleType = ImageView.ScaleType.FIT_CENTER
                setPadding(dp(12), dp(12), dp(12), dp(12))
            }
            col.addView(img, LinearLayout.LayoutParams(dp(48), dp(48)))
            navIcons.add(img)
            d.addView(col, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(5); marginEnd = dp(5) })
        }
        return d
    }

    private fun show(i: Int) {
        if (i == 3 && !prefs.getBoolean("show_mac_display", true)) return
        val previousSection = section
        if (previousSection == 3 && i != 3) displayPanel.onHidden()
        section = i
        views.forEachIndexed { j, v -> v.visibility = if (j == i) View.VISIBLE else View.GONE }
        navIcons.forEachIndexed { j, img ->
            val sel = j == i
            // Keep the selected tab highlight static; avoid the tap ripple animation.
            img.background = if (sel) shape(cPrimaryContainer, 40) else null
            img.setColorFilter(if (sel) cOnPrimaryContainer else cOnSurfaceVar)
            val s = if (sel) 1.04f else 1f
            img.animate().scaleX(s).scaleY(s).setDuration(200).start()
        }
        dock.visibility = View.VISIBLE
        if (i == 2) { connectMedia(); renderMedia(); syncVolume() }
        if (i == 3) displayPanel.onShown()
    }

    private fun updateDisplayNavigationVisibility() {
        navIcons.getOrNull(3)?.parent?.let { parent ->
            (parent as? View)?.visibility = if (prefs.getBoolean("show_mac_display", true)) View.VISIBLE else View.GONE
        }
    }

    // ---------- HOME ----------

    private fun buildHome(): View {
        val f = FrameLayout(this)
        photo = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        f.addView(photo, FrameLayout.LayoutParams(-1, -1))
        f.addView(
            View(this).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(0x00000000, 0xCC000000.toInt())
                )
            },
            FrameLayout.LayoutParams(-1, dp(360), Gravity.BOTTOM)
        )
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(56), 0, dp(56), dp(64))
        }
        homeClock = TextView(this).apply {
            textSize = 96f
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        }
        updateClockDisplay()
        box.addView(homeClock)
        box.addView(TextClock(this).apply {
            format24Hour = "EEEE d MMMM"; format12Hour = "EEEE d MMMM"
            textSize = 26f
            setTextColor(0xE6FFFFFF.toInt())
        })
        val bottomRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM; setPadding(0, 0, dp(356), 0) }
        bottomRow.addView(box, LinearLayout.LayoutParams(0, -2, 1f))
        val live = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10)); background = ripple(0xAA211F26.toInt(), 22); isClickable = true
            setOnClickListener { show(2) }
        }
        liveArt = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; background = shape(cSurfaceHigh, 12); round(this, 12) }
        live.addView(liveArt, LinearLayout.LayoutParams(dp(44), dp(44)))
        val liveTexts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(12), 0) }
        liveTitle = TextView(this).apply { textSize = 14f; typeface = medium; setTextColor(Color.WHITE); maxLines = 1 }
        liveArtist = TextView(this).apply { textSize = 12f; setTextColor(0xBFFFFFFF.toInt()); maxLines = 1 }
        liveTexts.addView(liveTitle); liveTexts.addView(liveArtist); live.addView(liveTexts, LinearLayout.LayoutParams(dp(180), -2))
        livePlay = icon(R.drawable.ic_play, 40, Color.WHITE) { sendMediaCommand("playPause") }
        live.addView(livePlay); liveCard = live
        val weatherCard = card("Weather", "Set a location in Settings", 0x66333F50, Color.WHITE) { openPixelWeather() } as LinearLayout
        homeWeatherCard = weatherCard
        homeWeatherSummary = weatherCard.getChildAt(1) as TextView
        homeWeatherSummary.maxLines = 2
        homeWeatherCard.visibility = if (prefs.getBoolean("show_weather", true)) View.VISIBLE else View.GONE
        f.addView(bottomRow, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        homeWeatherCard.layoutParams = FrameLayout.LayoutParams(dp(300), -2, Gravity.BOTTOM or Gravity.END).apply { rightMargin = dp(56); bottomMargin = dp(67) }
        f.addView(homeWeatherCard)
        homeLiveLayoutParams = FrameLayout.LayoutParams(dp(300), -2, Gravity.BOTTOM or Gravity.END).apply { rightMargin = dp(56); bottomMargin = dp(if (prefs.getBoolean("show_weather", true)) 200 else 84) }
        f.addView(live, homeLiveLayoutParams)
        homeWeatherCard.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (top != oldTop || bottom != oldBottom) {
                updateHomeLivePosition(prefs.getBoolean("show_weather", true))
            }
        }
        refreshWeather()
        renderLiveActivity()
        homeHint = TextView(this).apply {
            text = "Add photos to Pictures/Frame"
            textSize = 20f
            setTextColor(0x99FFFFFF.toInt())
            visibility = View.GONE
        }
        f.addView(homeHint, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        f.setOnClickListener { dock.visibility = View.VISIBLE }
        return f
    }

    private fun loadPhotos() {
        if (checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) != PackageManager.PERMISSION_GRANTED) return
        Thread {
            val out = mutableListOf<Uri>()
            contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Images.Media._ID),
                "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
                arrayOf("Pictures/Frame%"),
                null
            )?.use { c ->
                while (c.moveToNext()) {
                    out.add(ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0)))
                }
            }
            out.shuffle()
            runOnUiThread {
                val first = photos.isEmpty()
                photos = out
                homeHint.visibility = if (out.isEmpty()) View.VISIBLE else View.GONE
                if (first) nextPhoto()
            }
        }.start()
    }

    private fun nextPhoto() {
        if (photos.isEmpty()) return
        val uri = photos[idx % photos.size]
        idx++
        Thread {
            val bmp = decode(uri)
            runOnUiThread {
                if (bmp != null) {
                    if (photos.size == 1 || photo.drawable == null) {
                        photo.setImageBitmap(bmp)
                        photo.alpha = 1f
                    } else {
                        photo.animate().alpha(0f).setDuration(600).withEndAction {
                            photo.setImageBitmap(bmp)
                            photo.animate().alpha(1f).setDuration(600).start()
                        }.start()
                    }
                }
            }
        }.start()
    }

    private fun decode(uri: Uri): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var s = 1
        while (bounds.outWidth / s > 2400 || bounds.outHeight / s > 2400) s *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = s }
        val bmp = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        val orient = contentResolver.openInputStream(uri)?.use {
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)
        } ?: 1
        val deg = when (orient) { 6 -> 90f; 3 -> 180f; 8 -> 270f; else -> 0f }
        if (bmp != null && deg != 0f) {
            Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(deg) }, true)
        } else bmp
    } catch (e: Exception) {
        null
    }

    // ---------- APPS ----------

    private fun buildApps(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(40), dp(124), dp(40), dp(40))
        }
        col.addView(TextView(this).apply {
            text = "Apps"; textSize = 40f; typeface = medium; setTextColor(cOnSurface)
            setPadding(0, 0, 0, dp(20))
        })
        grid = GridLayout(this)
        col.addView(ScrollView(this).apply { addView(grid) }, LinearLayout.LayoutParams(-1, 0, 1f))
        return col
    }

    private fun launchables(): List<ResolveInfo> {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return packageManager.queryIntentActivities(i, PackageManager.ResolveInfoFlags.of(0))
            .filter { it.activityInfo.packageName != packageName }
            .distinctBy { it.activityInfo.packageName }
            .sortedBy { it.loadLabel(packageManager).toString().lowercase() }
    }

    private fun refreshApps() {
        grid.removeAllViews()
        val chosen = prefs.getStringSet("apps", emptySet()) ?: emptySet()
        val pm = packageManager
        val list = launchables().filter { it.activityInfo.packageName in chosen }
        val webApps = prefs.getStringSet("web_apps", emptySet()) ?: emptySet()
        if (list.isEmpty() && webApps.isEmpty()) {
            grid.columnCount = 1
            grid.addView(TextView(this).apply {
                text = "No apps yet. Go to Settings to choose apps or add a web app."
                textSize = 20f
                setTextColor(cOnSurfaceVar)
            })
            return
        }
        val widthDp = resources.displayMetrics.widthPixels / resources.displayMetrics.density
        grid.columnCount = maxOf(3, ((widthDp - 80) / 170).toInt())
        for (ri in list) {
            val pkg = ri.activityInfo.packageName
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(20), dp(12), dp(16))
                background = ripple(cSurface, 24)
                isClickable = true
                addView(ImageView(context).apply { setImageDrawable(ri.loadIcon(pm)) },
                    LinearLayout.LayoutParams(dp(72), dp(72)))
                addView(TextView(context).apply {
                    text = ri.loadLabel(pm)
                    maxLines = 1
                    textSize = 15f
                    gravity = Gravity.CENTER
                    setTextColor(cOnSurface)
                    setPadding(0, dp(10), 0, 0)
                })
                setOnClickListener { pm.getLaunchIntentForPackage(pkg)?.let { startActivity(it) } }
                setOnLongClickListener {
                    AlertDialog.Builder(this@MainActivity, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                        .setTitle(ri.loadLabel(pm))
                        .setItems(arrayOf("Remove from Apps")) { _, _ ->
                            val updated = (prefs.getStringSet("apps", emptySet()) ?: emptySet()).toMutableSet()
                            updated.remove(pkg); prefs.edit().putStringSet("apps", updated).apply(); refreshApps()
                        }.show()
                    true
                }
            }
            grid.addView(tile, GridLayout.LayoutParams().apply {
                width = dp(160); height = dp(150); setMargins(dp(6), dp(6), dp(6), dp(6))
            })
        }
        webApps.forEach { entry ->
            val parts = entry.split("|", limit = 3)
            if (parts.size >= 2) {
                val (name, url) = parts
                val tile = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                    setPadding(dp(12), dp(20), dp(12), dp(16)); background = ripple(cSurface, 24); isClickable = true
                    addView(createWebAppIcon(url, parts.getOrNull(2)), LinearLayout.LayoutParams(dp(72), dp(72)))
                    addView(TextView(context).apply { text = name; maxLines = 1; textSize = 15f; gravity = Gravity.CENTER; setTextColor(cOnSurface); setPadding(0, dp(10), 0, 0) })
                    setOnClickListener { openWebApp(name, url) }
                    setOnLongClickListener { showWebAppOptions(entry, name, url, parts.getOrNull(2)); true }
                }
                grid.addView(tile, GridLayout.LayoutParams().apply { width = dp(160); height = dp(150); setMargins(dp(6), dp(6), dp(6), dp(6)) })
            }
        }
    }

    private fun editApps() {
        val all = launchables()
        val chosen = prefs.getStringSet("apps", emptySet()) ?: emptySet()
        val names = all.map { it.loadLabel(packageManager).toString() }.toTypedArray()
        val checked = BooleanArray(all.size) { all[it].activityInfo.packageName in chosen }
        AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
            .setTitle("Choose apps")
            .setMultiChoiceItems(names, checked) { _, i, c -> checked[i] = c }
            .setPositiveButton("Save") { _, _ ->
                val set = all.indices.filter { checked[it] }.map { all[it].activityInfo.packageName }.toSet()
                prefs.edit().putStringSet("apps", set).apply()
                refreshApps()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---------- MEDIA: Now Playing ----------

    private fun buildMedia(): View {
        mediaBg = FrameLayout(this).apply { setBackgroundColor(cBg) }
        mediaRoot = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            setPadding(dp(56), dp(110), dp(56), dp(40))
        }
        art = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = shape(cSurfaceHigh, 22)
        }
        round(art, 22)
        mediaRoot.addView(art)

        rightCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        mTitle = TextView(this).apply {
            textSize = 34f; typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setTextColor(Color.WHITE); maxLines = 1
        }
        mArtist = TextView(this).apply {
            textSize = 28f; setTextColor(0x99FFFFFF.toInt()); maxLines = 1
        }
        rightCol.addView(mTitle)
        rightCol.addView(mArtist)

        seek = Bar(this) { f, done ->
            if (done) {
                val mac = currentMacPlayback()
                val dur = mac?.durationMs ?: (controller?.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L)
                if (dur > 0 && mac != null) sendMacCommand("seek", (f * dur).toLong())
                else if (dur > 0) controller?.transportControls?.seekTo((f * dur).toLong())
            }
        }
        rightCol.addView(seek, LinearLayout.LayoutParams(-1, dp(28)).apply { topMargin = dp(28) })

        val times = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        elapsed = TextView(this).apply { textSize = 16f; setTextColor(0x80FFFFFF.toInt()) }
        remaining = TextView(this).apply {
            textSize = 16f; setTextColor(0x80FFFFFF.toInt()); gravity = Gravity.END
        }
        times.addView(elapsed, LinearLayout.LayoutParams(0, -2, 1f))
        times.addView(remaining, LinearLayout.LayoutParams(0, -2, 1f))
        rightCol.addView(times)

        // transport controls
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun slot(v: View) = controls.addView(
            FrameLayout(this).apply {
                addView(v, FrameLayout.LayoutParams(v.layoutParams.width, v.layoutParams.height, Gravity.CENTER))
            },
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        slot(icon(R.drawable.ic_prev, 72, Color.WHITE) { sendMediaCommand("previous") })
        playIcon = icon(R.drawable.ic_play, 104, Color.WHITE) {
            sendMediaCommand("playPause")
        }
        slot(playIcon)
        slot(icon(R.drawable.ic_next, 72, Color.WHITE) { sendMediaCommand("next") })
        rightCol.addView(controls, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })

        // volume
        val volRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        volRow.addView(icon(R.drawable.ic_vol_down, 40, 0x99FFFFFF.toInt()))
        vol = Bar(this) { f, _ ->
            if (shouldControlMacAudio()) {
                queueMacVolume(f)
            } else {
                val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, (f * max).roundToInt(), 0)
            }
        }
        volRow.addView(vol, LinearLayout.LayoutParams(0, dp(28), 1f).apply { marginStart = dp(8); marginEnd = dp(8) })
        volRow.addView(icon(R.drawable.ic_vol_up, 40, 0x99FFFFFF.toInt()))
        rightCol.addView(volRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })

        mediaRoot.addView(rightCol)

        mediaBg.addView(ScrollView(this).apply {
            isFillViewport = true
            addView(mediaRoot, FrameLayout.LayoutParams(-1, -2))
        }, FrameLayout.LayoutParams(-1, -1))
        return mediaBg
    }

    /** Landscape: art on the left, controls on the right (Apple Music style). Portrait: stacked. */
    private fun applyMediaLayout() {
        val m = resources.displayMetrics
        val land = m.widthPixels > m.heightPixels
        mediaRoot.orientation = if (land) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        val size = if (land) minOf((m.heightPixels * 0.58).toInt(), (m.widthPixels * 0.40).toInt())
        else minOf((m.widthPixels * 0.8).toInt(), (m.heightPixels * 0.36).toInt())
        art.layoutParams = LinearLayout.LayoutParams(size, size).apply {
            if (land) marginEnd = dp(64) else bottomMargin = dp(28)
        }
        rightCol.layoutParams =
            if (land) LinearLayout.LayoutParams(0, -2, 1f) else LinearLayout.LayoutParams(-1, -2)
    }

    private fun applyArtColors(bmp: Bitmap?) {
        var base = 0xFF4A4642.toInt()
        if (bmp != null) {
            try {
                base = Bitmap.createScaledBitmap(bmp, 1, 1, true).getPixel(0, 0)
            } catch (e: Exception) { }
        }
        val hsv = FloatArray(3)
        Color.colorToHSV(base, hsv)
        hsv[1] = hsv[1] * 0.6f
        val top = hsv.copyOf().also { it[2] = 0.50f }
        val bottom = hsv.copyOf().also { it[2] = 0.18f }
        mediaBg.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.HSVToColor(top), Color.HSVToColor(bottom))
        )
    }

    private fun connectMedia() {
        try {
            val msm = getSystemService(MediaSessionManager::class.java)
            val cn = ComponentName(this, MediaListener::class.java)
            msm.removeOnActiveSessionsChangedListener(sessionsListener)
            msm.addOnActiveSessionsChangedListener(sessionsListener, cn)
            mediaError = null
            pickController(msm.getActiveSessions(cn))
        } catch (e: SecurityException) {
            mediaError = "Allow notification access for Frame (Settings)"
            pickController(null)
        }
    }

    private fun pickController(list: List<MediaController>?) {
        controller?.unregisterCallback(mediaCb)
        controller = list?.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: list?.firstOrNull()
        controller?.registerCallback(mediaCb)
        renderMedia()
    }

    private fun renderMedia() {
        val mac = currentMacPlayback()
        if (mac != null) {
            mTitle.text = mac.title
            mArtist.text = listOf(mac.artist, mac.album).filter { it.isNotBlank() }.joinToString(" · ")
            art.setImageBitmap(macArtwork)
            applyArtColors(macArtwork)
            playIcon.setImageResource(if (mac.isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
            if (!vol.dragging) syncVolume()
            updateProgress()
            return
        }
        val c = controller
        if (c == null) {
            mTitle.text = mediaError ?: "Nothing playing"
            mArtist.text = ""
            art.setImageDrawable(null)
            applyArtColors(null)
            playIcon.setImageResource(R.drawable.ic_play)
            elapsed.text = ""; remaining.text = ""; seek.fraction = 0f
            return
        }
        val m = c.metadata
        mTitle.text = m?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: ""
        mArtist.text = m?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""
        val bmp = m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m?.getBitmap(MediaMetadata.METADATA_KEY_ART)
        art.setImageBitmap(bmp)
        applyArtColors(bmp)
        playIcon.setImageResource(
            if (c.playbackState?.state == PlaybackState.STATE_PLAYING) R.drawable.ic_pause else R.drawable.ic_play
        )
        updateProgress()
    }

    private fun fmt(ms: Long): String {
        val s = ms / 1000
        return String.format("%d:%02d", s / 60, s % 60)
    }

    private fun updateProgress() {
        val mac = currentMacPlayback()
        if (mac != null) {
            val duration = mac.durationMs
            val elapsedMs = mac.positionMs + if (mac.isPlaying) SystemClock.elapsedRealtime() - macPlaybackUpdatedAt else 0L
            val position = elapsedMs.coerceIn(0L, duration.coerceAtLeast(0L))
            if (duration > 0) {
                if (!seek.dragging) seek.fraction = position / duration.toFloat()
                elapsed.text = fmt(position)
                remaining.text = "-" + fmt((duration - position).coerceAtLeast(0L))
            } else {
                elapsed.text = fmt(position)
                remaining.text = ""
            }
            return
        }
        val c = controller ?: return
        val st = c.playbackState ?: return
        val dur = c.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        var pos = st.position
        if (st.state == PlaybackState.STATE_PLAYING) {
            pos += ((SystemClock.elapsedRealtime() - st.lastPositionUpdateTime) * st.playbackSpeed).toLong()
        }
        if (dur > 0) {
            pos = pos.coerceIn(0L, dur)
            if (!seek.dragging) seek.fraction = pos / dur.toFloat()
            elapsed.text = fmt(pos)
            remaining.text = "-" + fmt(dur - pos)
        } else {
            elapsed.text = fmt(pos)
            remaining.text = ""
        }
    }

    private fun currentMacPlayback(): MacPlayback? {
        if (SystemClock.elapsedRealtime() - macPlaybackUpdatedAt > 5_000L) return null
        val remote = macPlayback?.takeIf { it.title.isNotBlank() } ?: return null
        val androidPlaying = controller?.playbackState?.state == PlaybackState.STATE_PLAYING
        return remote.takeUnless { androidPlaying && !it.isPlaying }
    }

    private fun shouldControlMacAudio(): Boolean =
        prefs.getBoolean("mac_audio", true) && currentMacPlayback() != null

    private fun macConnectionSummary(): String = prefs.getString("mac_host", null)
        ?.takeIf { it.isNotBlank() }
        ?.let { "Paired with $it" }
        ?: "Enter the Mac address and pairing code"

    private fun editMacConnection() {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
        }
        val host = android.widget.EditText(this).apply {
            hint = "Mac address (for example, MacBook.local:49780)"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            setText(prefs.getString("mac_host", ""))
        }
        val token = android.widget.EditText(this).apply {
            hint = "Pairing token from the Mac menu bar"
            setSingleLine(true)
            setText(prefs.getString("mac_token", ""))
        }
        form.addView(host)
        form.addView(token)
        AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
            .setTitle("Mac companion connection")
            .setMessage("Copy the address and pairing code from the Frame Mac companion menu bar. Keep both devices on the same Wi-Fi. This connection supports Mac music controls and the virtual display.")
            .setView(form)
            .setPositiveButton("Connect") { _, _ ->
                val address = host.text.toString().trim()
                val pairingToken = token.text.toString().trim()
                if (address.isNotEmpty() && pairingToken.isNotEmpty()) {
                    prefs.edit().putString("mac_host", address).putString("mac_token", pairingToken).apply()
                    (macConnectionCard as? LinearLayout)?.let {
                        (it.getChildAt(1) as? TextView)?.text = "Connecting to $address…"
                    }
                    macPlayback = null
                    macPlaybackUpdatedAt = 0L
                    if (android.os.Build.VERSION.SDK_INT >= 37 &&
                        checkSelfPermission("android.permission.ACCESS_LOCAL_NETWORK") != PackageManager.PERMISSION_GRANTED
                    ) {
                        requestPermissions(arrayOf("android.permission.ACCESS_LOCAL_NETWORK"), 37)
                    }
                    pollMacPlayback(force = true)
                }
            }
            .setNeutralButton("Disconnect") { _, _ ->
                prefs.edit().remove("mac_host").remove("mac_token").apply()
                (macConnectionCard as? LinearLayout)?.let {
                    (it.getChildAt(1) as? TextView)?.text = macConnectionSummary()
                }
                macPlayback = null
                macPlaybackUpdatedAt = 0L
                renderMedia()
                renderLiveActivity()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun macEndpoint(path: String): URL? {
        val configured = prefs.getString("mac_host", null)?.trim().orEmpty()
        if (configured.isBlank()) return null
        val host = configured.removePrefix("http://").removePrefix("https://")
            .substringBefore('/').removeSuffix(":49780")
        if (host.isBlank() || host.any { it.isWhitespace() || it == ':' }) return null
        return try { URL("http://$host:49780$path") } catch (_: Exception) { null }
    }

    private fun pollMacPlayback(force: Boolean = false) {
        if (macRequestRunning) return
        val configuredHost = prefs.getString("mac_host", null)?.trim().orEmpty()
        val endpoint = macEndpoint("/now-playing") ?: return
        val pairingToken = prefs.getString("mac_token", null)?.takeIf { it.isNotBlank() } ?: return
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastMacPollAt < 1_500L) return
        lastMacPollAt = now
        macRequestRunning = true
        Thread {
            var reachedMac = false
            var connectionIssue = "Can't reach Mac · check helper and Wi-Fi"
            val result = try {
                val connection = (endpoint.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 900
                    readTimeout = 900
                    requestMethod = "GET"
                    setRequestProperty("Authorization", "Bearer $pairingToken")
                    setRequestProperty("Cache-Control", "no-cache")
                }
                try {
                    val responseCode = connection.responseCode
                    if (responseCode == 401) {
                        connectionIssue = "Mac rejected the pairing token"
                        throw IllegalStateException("Pairing token rejected")
                    }
                    if (responseCode !in 200..299) {
                        connectionIssue = "Mac bridge returned HTTP $responseCode"
                        throw IllegalStateException("Mac bridge request failed")
                    }
                    reachedMac = true
                    val json = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                    MacPlayback(
                        source = json.optString("source", "Mac"),
                        title = json.optString("title"),
                        artist = json.optString("artist"),
                        album = json.optString("album"),
                        artworkKey = json.optString("artworkKey"),
                        durationMs = json.optLong("durationMs").coerceAtLeast(0L),
                        positionMs = json.optLong("positionMs").coerceAtLeast(0L),
                        isPlaying = json.optBoolean("isPlaying"),
                        volume = json.optInt("volume", 0).coerceIn(0, 100)
                    )
                } finally { connection.disconnect() }
            } catch (error: Exception) {
                if (!reachedMac && connectionIssue.startsWith("Can't reach")) {
                    connectionIssue = when (error) {
                        is java.net.UnknownHostException -> "Mac address not found · check its .local name"
                        is java.net.ConnectException -> "Mac not reachable · check Wi-Fi and firewall"
                        is SecurityException -> "Allow local network access for Frame"
                        else -> "Connection failed · ${error.message?.take(48) ?: "check Wi-Fi"}"
                    }
                }
                null
            }
            runOnUiThread {
                macRequestRunning = false
                if (prefs.getString("mac_host", null)?.trim() != configuredHost) return@runOnUiThread
                (macConnectionCard as? LinearLayout)?.let {
                    (it.getChildAt(1) as? TextView)?.text = when {
                        !reachedMac -> connectionIssue
                        result?.title?.isNotBlank() == true -> "Connected · ${result.source} playing"
                        else -> "Connected to Mac · nothing playing"
                    }
                }
                if (result != null) {
                    val artworkChanged = macPlayback?.artworkKey != result.artworkKey
                    macPlayback = result
                    macPlaybackUpdatedAt = SystemClock.elapsedRealtime()
                    if (artworkChanged) {
                        macArtwork = null
                        if (result.artworkKey.isNotBlank()) loadMacArtwork(result.artworkKey)
                    }
                    renderMedia()
                    renderLiveActivity()
                }
            }
        }.start()
    }

    private fun loadMacArtwork(requestedKey: String) {
        val endpoint = macEndpoint("/artwork") ?: return
        val pairingToken = prefs.getString("mac_token", null)?.takeIf { it.isNotBlank() } ?: return
        Thread {
            val bitmap = try {
                val connection = (endpoint.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 4000
                    readTimeout = 4000
                    requestMethod = "GET"
                    setRequestProperty("Authorization", "Bearer $pairingToken")
                    setRequestProperty("Cache-Control", "no-cache")
                }
                try {
                    if (connection.responseCode !in 200..299) return@Thread
                    val json = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                    if (json.optString("artworkKey") != requestedKey) return@Thread
                    val bytes = android.util.Base64.decode(json.getString("image"), android.util.Base64.DEFAULT)
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                } finally { connection.disconnect() }
            } catch (_: Exception) { null }
            if (bitmap != null) runOnUiThread {
                if (currentMacPlayback()?.artworkKey == requestedKey) {
                    macArtwork = bitmap
                    if (::art.isInitialized) {
                        art.setImageBitmap(bitmap)
                        applyArtColors(bitmap)
                    }
                    if (::liveArt.isInitialized) liveArt.setImageBitmap(bitmap)
                }
            }
        }.start()
    }

    private fun sendMediaCommand(action: String) {
        if (currentMacPlayback() != null) {
            sendMacCommand(action)
            return
        }
        val controls = controller?.transportControls ?: return
        when (action) {
            "playPause" -> if (controller?.playbackState?.state == PlaybackState.STATE_PLAYING) controls.pause() else controls.play()
            "previous" -> controls.skipToPrevious()
            "next" -> controls.skipToNext()
        }
    }

    private fun sendMacCommand(action: String, positionMs: Long? = null, volumePercent: Int? = null) {
        val endpoint = macEndpoint("/command") ?: return
        val pairingToken = prefs.getString("mac_token", null)?.takeIf { it.isNotBlank() } ?: return
        if (action == "playPause") {
            macPlayback?.let { current ->
                macPlayback = current.copy(isPlaying = !current.isPlaying)
                macPlaybackUpdatedAt = SystemClock.elapsedRealtime()
                renderMedia()
                renderLiveActivity()
            }
        }
        Thread {
            val connection = endpoint.openConnection() as? HttpURLConnection ?: return@Thread
            try {
                connection.connectTimeout = 900
                connection.readTimeout = 900
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Authorization", "Bearer $pairingToken")
                connection.setRequestProperty("Content-Type", "application/json")
                val payload = JSONObject().put("action", action).apply {
                    put("source", currentMacPlayback()?.source ?: "")
                    if (positionMs != null) put("positionMs", positionMs)
                    if (volumePercent != null) put("volume", volumePercent)
                }.toString().toByteArray(Charsets.UTF_8)
                connection.outputStream.use { it.write(payload) }
                val responseCode = connection.responseCode
                if (responseCode in 200..299) runOnUiThread { pollMacPlayback(force = true) }
            } catch (_: Exception) {
                // The next metadata poll will naturally fall back to Android playback if disconnected.
            } finally { connection.disconnect() }
        }.start()
    }

    private fun queueMacVolume(fraction: Float) {
        pendingMacVolume = fraction.coerceIn(0f, 1f)
        macVolumeUpdate?.let(h::removeCallbacks)
        val update = Runnable {
            if (shouldControlMacAudio()) {
                sendMacCommand("volume", volumePercent = (pendingMacVolume * 100).roundToInt())
            }
        }
        macVolumeUpdate = update
        h.postDelayed(update, if (vol.dragging) 120L else 0L)
    }

    private fun syncVolume() {
        (currentMacPlayback()?.takeIf { prefs.getBoolean("mac_audio", true) })?.let {
            if (!vol.dragging) vol.fraction = it.volume / 100f
            return
        }
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (max > 0 && !vol.dragging) vol.fraction = audio.getStreamVolume(AudioManager.STREAM_MUSIC) / max.toFloat()
    }

    // ---------- SETTINGS ----------

    private fun buildSettings(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(40), dp(124), dp(40), dp(48))
        }
        col.addView(TextView(this).apply {
            text = "Settings"; textSize = 40f; typeface = medium; setTextColor(cOnSurface)
            setPadding(0, 0, 0, dp(20))
        })
        fun add(v: View) = col.addView(v, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        add(card("Choose apps", "Pick what shows on the Apps tab", cPrimaryContainer, cOnPrimaryContainer) { editApps() })
        add(card("Add web app", "Add a website shortcut to Apps", cSurfaceHigh, cOnSurface) { addWebApp() })
        add(card("Mac companion help", "Pairing, permissions and display setup", cSurfaceHigh, cOnSurface) {
            AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle("Mac companion help")
                .setMessage("1. Install and open the Frame Mac companion on your Mac.\n\n2. Tap Mac connection below and enter the address and pairing code shown in the Mac companion menu bar. Keep both devices on the same Wi-Fi.\n\n3. Mac music controls use this connection. To use the virtual display, allow Screen Recording and Accessibility access on the Mac, then open the display tab and tap Connect to Mac.\n\nTurn off Show display below if you don’t need the virtual monitor tab.")
                .setPositiveButton("OK", null)
                .show()
        })
        macConnectionCard = card("Mac connection", macConnectionSummary(), cSurfaceHigh, cOnSurface) { editMacConnection() }
        add(macConnectionCard!!)
        fun macSwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit): View {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(24), dp(16), dp(16), dp(16)); background = ripple(cSurfaceHigh, 24)
            }
            val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            labels.addView(TextView(this).apply {
                text = title; textSize = 18f; typeface = medium; setTextColor(cOnSurface)
            })
            labels.addView(TextView(this).apply {
                text = subtitle; textSize = 14f; setTextColor(cOnSurfaceVar)
            })
            row.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(Switch(this).apply {
                isChecked = checked
                setOnCheckedChangeListener { _, enabled -> onChange(enabled) }
            })
            return row
        }
        add(macSwitchRow(
            "Mac audio",
            "Use the player volume control for Mac audio",
            prefs.getBoolean("mac_audio", true)
        ) { enabled ->
            prefs.edit().putBoolean("mac_audio", enabled).apply()
            syncVolume()
        })
        add(macSwitchRow(
            "Show display",
            "Show the virtual monitor tab in navigation",
            prefs.getBoolean("show_mac_display", true)
        ) { enabled ->
            prefs.edit().putBoolean("show_mac_display", enabled).apply()
            updateDisplayNavigationVisibility()
            if (!enabled && section == 3) show(0)
        })
        val clockRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(24), dp(8), dp(16), dp(8)); background = ripple(cSurfaceHigh, 24)
        }
        clockRow.setPadding(dp(24), dp(16), dp(16), dp(16))
        clockRow.addView(TextView(this).apply { text = "Use 12-hour time"; textSize = 18f; typeface = medium; setTextColor(cOnSurface) }, LinearLayout.LayoutParams(0, -2, 1f))
        clockRow.addView(Switch(this).apply {
            isChecked = prefs.getBoolean("use_12_hour", false)
            setOnCheckedChangeListener { _, enabled -> prefs.edit().putBoolean("use_12_hour", enabled).apply(); updateClockDisplay() }
        })
        add(clockRow)
        val weatherRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(24), dp(16), dp(16), dp(16)); background = ripple(cSurfaceHigh, 24)
        }
        val weatherLocation = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; isClickable = true; setOnClickListener { editWeatherLocation() } }
        weatherLocation.addView(TextView(this).apply { text = "Weather location"; textSize = 18f; typeface = medium; setTextColor(cOnSurface) })
        weatherSummary = TextView(this).apply {
            text = prefs.getString("weather_location", "").takeUnless { it.isNullOrBlank() }?.let { "Location: $it" } ?: "Choose a city"
            textSize = 14f; setTextColor(cOnSurfaceVar)
        }
        weatherLocation.addView(weatherSummary)
        weatherRow.addView(weatherLocation, LinearLayout.LayoutParams(0, -2, 1f))
        weatherRow.addView(Switch(this).apply {
            isChecked = prefs.getBoolean("show_weather", true)
            setOnCheckedChangeListener { _, enabled ->
                prefs.edit().putBoolean("show_weather", enabled).apply()
                homeWeatherCard.visibility = if (enabled) View.VISIBLE else View.GONE
                if (enabled) {
                    homeWeatherCard.post { updateHomeLivePosition(true) }
                } else {
                    updateHomeLivePosition(false)
                }
                if (enabled) refreshWeather() else weatherRequestId++
            }
        })
        add(weatherRow)
        if (!isNotificationAccessEnabled()) {
            notificationAccessCard = card("Notification access (needed for Media)", null, cSurfaceHigh, cOnSurface) { open(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) }
            add(notificationAccessCard!!)
        }
        listOf(
            "Wi-Fi" to Settings.ACTION_WIFI_SETTINGS,
            "Bluetooth" to Settings.ACTION_BLUETOOTH_SETTINGS,
            "Display" to Settings.ACTION_DISPLAY_SETTINGS,
            "Sound" to Settings.ACTION_SOUND_SETTINGS,
            "All settings" to Settings.ACTION_SETTINGS
        ).forEach { (label, action) -> add(card(label, null, cSurfaceHigh, cOnSurface) { open(action) }) }
        return ScrollView(this).apply { addView(col) }
    }

    private fun updateClockDisplay() {
        if (!::homeClock.isInitialized) return
        val now = Date()
        if (prefs.getBoolean("use_12_hour", false)) {
            val time = SimpleDateFormat("h:mm", Locale.getDefault()).format(now)
            val meridiem = SimpleDateFormat("a", Locale.getDefault()).format(now).lowercase(Locale.getDefault())
            homeClock.text = SpannableStringBuilder(time).append("\u200A").append(meridiem).apply {
                setSpan(RelativeSizeSpan(0.32f), time.length + 1, length, 0)
                setSpan(StyleSpan(Typeface.BOLD), time.length + 1, length, 0)
            }
        } else {
            homeClock.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(now)
        }
    }

    private fun isNotificationAccessEnabled(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        val expected = ComponentName(this, MediaListener::class.java).flattenToString()
        return enabled.split(':').contains(expected)
    }

    private fun openWebApp(name: String, url: String) {
        startActivity(Intent(this, WebAppActivity::class.java).apply {
            putExtra(WebAppActivity.EXTRA_NAME, name)
            putExtra(WebAppActivity.EXTRA_URL, url)
        })
    }

    private fun showWebAppOptions(entry: String, name: String, url: String, icon: String?) {
        AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
            .setTitle(name)
            .setItems(arrayOf("Edit", "Remove from Apps")) { _, which ->
                if (which == 0) editWebApp(entry, name, url, icon)
                else {
                    val apps = (prefs.getStringSet("web_apps", emptySet()) ?: emptySet()).toMutableSet()
                    apps.remove(entry); prefs.edit().putStringSet("web_apps", apps).apply(); refreshApps()
                }
            }.show()
    }

    private fun editWebApp(original: String, initialName: String, initialUrl: String, initialIcon: String?) {
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), 0) }
        val name = android.widget.EditText(this).apply { hint = "App name"; setSingleLine(true); setText(initialName) }
        val url = android.widget.EditText(this).apply { hint = "Website URL"; setSingleLine(true); inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI; setText(initialUrl) }
        val chooseIcon = Button(this).apply { text = if (initialIcon.isNullOrBlank()) "Upload custom icon…" else "Change custom icon…" }
        form.addView(name); form.addView(url); form.addView(chooseIcon)
        var dialog: AlertDialog? = null
        chooseIcon.setOnClickListener {
            val label = name.text.toString().trim().replace("|", "")
            var address = url.text.toString().trim()
            if (label.isEmpty() || address.isEmpty()) return@setOnClickListener
            if (!address.startsWith("https://") && !address.startsWith("http://")) address = "https://$address"
            pendingWebAppName = label; pendingWebAppUrl = address; pendingWebAppOriginal = original
            dialog?.dismiss()
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "image/*" }, webAppIconRequest)
        }
        dialog = AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK).setTitle("Edit web app").setView(form)
            .setPositiveButton("Save") { _, _ -> replaceWebApp(original, name.text.toString(), url.text.toString(), initialIcon) }
            .setNegativeButton("Cancel", null).create()
        dialog.show()
    }

    private fun replaceWebApp(original: String, rawName: String, rawUrl: String, icon: String?) {
        val name = rawName.trim().replace("|", "")
        var url = rawUrl.trim()
        if (name.isEmpty() || url.isEmpty()) return
        if (!url.startsWith("https://") && !url.startsWith("http://")) url = "https://$url"
        val apps = (prefs.getStringSet("web_apps", emptySet()) ?: emptySet()).toMutableSet()
        apps.remove(original)
        apps.add(listOfNotNull(name, url, icon).joinToString("|"))
        prefs.edit().putStringSet("web_apps", apps).apply(); refreshApps()
    }

    private fun addWebApp() {
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), 0) }
        val name = android.widget.EditText(this).apply { hint = "App name"; setSingleLine(true) }
        val url = android.widget.EditText(this).apply { hint = "Website URL"; setSingleLine(true); inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI }
        val chooseIcon = Button(this).apply { text = "Upload custom icon…" }
        form.addView(name); form.addView(url); form.addView(chooseIcon)
        var dialog: AlertDialog? = null
        chooseIcon.setOnClickListener {
            val label = name.text.toString().trim().replace("|", "")
            var address = url.text.toString().trim()
            if (label.isEmpty() || address.isEmpty()) {
                name.error = if (label.isEmpty()) "Enter an app name" else null
                url.error = if (address.isEmpty()) "Enter a website URL" else null
                return@setOnClickListener
            }
            if (!address.startsWith("https://") && !address.startsWith("http://")) address = "https://$address"
            pendingWebAppName = label; pendingWebAppUrl = address; pendingWebAppOriginal = null
            dialog?.dismiss()
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "image/*" }, webAppIconRequest)
        }
        dialog = AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK).setTitle("Add web app").setView(form)
            .setPositiveButton("Add") { _, _ -> saveWebApp(name.text.toString().trim(), url.text.toString().trim(), null) }
            .setNegativeButton("Cancel", null).create()
        dialog.show()
    }

    private fun saveWebApp(rawName: String, rawUrl: String, iconUri: Uri?) {
        val name = rawName.trim().replace("|", "")
        var url = rawUrl.trim()
        if (name.isEmpty() || url.isEmpty()) return
        if (!url.startsWith("https://") && !url.startsWith("http://")) url = "https://$url"
        val value = listOfNotNull(name, url, iconUri?.toString()).joinToString("|")
        val set = (prefs.getStringSet("web_apps", emptySet()) ?: emptySet()).toMutableSet()
        set.add(value); prefs.edit().putStringSet("web_apps", set).apply(); refreshApps()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != webAppIconRequest) return
        if (resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
            val original = pendingWebAppOriginal
            if (original == null) saveWebApp(pendingWebAppName.orEmpty(), pendingWebAppUrl.orEmpty(), uri)
            else replaceWebApp(original, pendingWebAppName.orEmpty(), pendingWebAppUrl.orEmpty(), uri.toString())
        }
        pendingWebAppName = null; pendingWebAppUrl = null; pendingWebAppOriginal = null
    }

    private fun createWebAppIcon(url: String, customIcon: String?): ImageView {
        val image = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = shape(cSurfaceHigh, 24)
            round(this, 24)
            tag = url
            setImageResource(R.drawable.ic_web)
            setColorFilter(cPrimary)
        }
        if (!customIcon.isNullOrBlank()) {
            try {
                image.setImageURI(Uri.parse(customIcon)); image.clearColorFilter()
                return image
            } catch (_: Exception) { }
        }
        Thread {
            val bitmap = try {
                val origin = Uri.parse(url)
                val faviconUrl = origin.buildUpon().path("/favicon.ico").clearQuery().fragment(null).build().toString()
                val connection = (URL(faviconUrl).openConnection() as HttpURLConnection).apply { connectTimeout = 5000; readTimeout = 5000; instanceFollowRedirects = true }
                try { if (connection.responseCode in 200..299) BitmapFactory.decodeStream(connection.inputStream) else null } finally { connection.disconnect() }
            } catch (_: Exception) { null }
            if (bitmap != null) runOnUiThread { if (image.tag == url) { image.setImageBitmap(bitmap); image.clearColorFilter() } }
        }.start()
        return image
    }

    private fun renderLiveActivity() {
        if (!::liveTitle.isInitialized) return
        val mac = currentMacPlayback()
        if (mac != null) {
            liveTitle.text = mac.title
            liveArtist.text = listOf(mac.artist, mac.album).filter { it.isNotBlank() }.joinToString(" · ")
            liveCard.visibility = View.VISIBLE
            liveArt.setImageBitmap(macArtwork)
            livePlay.setImageResource(if (mac.isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
            return
        }
        val c = controller
        val metadata = c?.metadata
        val title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
        val active = !title.isNullOrBlank()
        liveTitle.text = title ?: ""
        liveArtist.text = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty()
        liveCard.visibility = if (active) View.VISIBLE else View.GONE
        liveArt.setImageBitmap(metadata?.getBitmap(MediaMetadata.METADATA_KEY_ART) ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART))
        livePlay.setImageResource(if (c?.playbackState?.state == PlaybackState.STATE_PLAYING) R.drawable.ic_pause else R.drawable.ic_play)
    }

    private fun refreshWeather() {
        if (!::homeWeatherSummary.isInitialized) return
        val city = prefs.getString("weather_location", "")?.trim().orEmpty()
        if (city.isEmpty()) { homeWeatherSummary.text = "Set a location in Settings"; return }
        if (!prefs.getBoolean("show_weather", true)) return
        val request = ++weatherRequestId
        homeWeatherSummary.text = "Loading current conditions…"
        Thread {
            val result = try {
                val encoded = URLEncoder.encode(city, "UTF-8")
                val placeResponse = requestJson("https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=1&language=en&format=json")
                val places = placeResponse.optJSONArray("results")
                if (places == null || places.length() == 0) throw IllegalArgumentException("Location not found")
                val place = places.getJSONObject(0)
                val latitude = place.getDouble("latitude")
                val longitude = place.getDouble("longitude")
                val fahrenheit = Locale.getDefault().country in setOf("US", "BS", "BZ", "KY", "PW")
                val units = if (fahrenheit) "fahrenheit" else "celsius"
                val forecast = requestJson("https://api.open-meteo.com/v1/forecast?latitude=$latitude&longitude=$longitude&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code&daily=temperature_2m_max,temperature_2m_min&temperature_unit=$units&forecast_days=1&timezone=auto")
                val current = forecast.getJSONObject("current")
                val daily = forecast.getJSONObject("daily")
                val unit = if (fahrenheit) "°F" else "°C"
                val temperature = current.getDouble("temperature_2m").toInt()
                val feelsLike = current.getDouble("apparent_temperature").toInt()
                val humidity = current.getInt("relative_humidity_2m")
                val code = current.getInt("weather_code")
                val high = daily.getJSONArray("temperature_2m_max").getDouble(0).toInt()
                val low = daily.getJSONArray("temperature_2m_min").getDouble(0).toInt()
                val condition = weatherDescription(code)
                WeatherResult("Weather · $temperature$unit", "$condition · Feels like $feelsLike$unit · H $high° L $low° · $humidity% humidity")
            } catch (_: Exception) { null }
            runOnUiThread {
                if (request != weatherRequestId || prefs.getString("weather_location", "")?.trim() != city) return@runOnUiThread
                if (result == null) {
                    homeWeatherSummary.text = "Weather unavailable · check location or connection"
                } else {
                    homeWeatherSummary.text = result.detail
                    (homeWeatherSummary.parent as? LinearLayout)?.let { card -> (card.getChildAt(0) as? TextView)?.text = result.title }
                }
            }
        }.start()
    }

    private data class WeatherResult(val title: String, val detail: String)

    private fun requestJson(address: String): JSONObject {
        val connection = (URL(address).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "FrameAndroid/1.0")
        }
        return try {
            if (connection.responseCode !in 200..299) throw IllegalStateException("Weather request failed")
            JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
        } finally { connection.disconnect() }
    }

    private fun weatherDescription(code: Int): String = when (code) {
        0 -> "Clear sky"
        1 -> "Mostly clear"
        2 -> "Partly cloudy"
        3 -> "Overcast"
        45, 48 -> "Foggy"
        51, 53, 55, 56, 57 -> "Drizzle"
        61, 63, 65, 66, 67 -> "Rain"
        71, 73, 75, 77 -> "Snow"
        80, 81, 82 -> "Rain showers"
        85, 86 -> "Snow showers"
        95, 96, 99 -> "Thunderstorms"
        else -> "Current conditions"
    }

    private fun clearWeatherLocation() {
        prefs.edit().remove("weather_location").apply()
        weatherSummary.text = "Choose a city"
        homeWeatherSummary.text = "Set a location in Settings"
        weatherRequestId++
    }

    private fun openPixelWeather() {
        val intent = packageManager.getLaunchIntentForPackage("com.google.android.apps.weather")
        if (intent != null) {
            startActivity(intent)
        } else {
            android.widget.Toast.makeText(this, "Install Pixel Weather to open it here", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private fun editWeatherLocation() {
        val input = android.widget.EditText(this).apply { hint = "City or town"; setSingleLine(true); setText(prefs.getString("weather_location", "")) }
        AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
            .setTitle("Weather location")
            .setMessage("Save a city to use for local weather.")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val city = input.text.toString().trim()
                prefs.edit().putString("weather_location", city).apply()
                weatherSummary.text = city.takeIf { it.isNotBlank() }?.let { "Location: $it" } ?: "Choose a city"
                homeWeatherSummary.text = city.ifBlank { "Set a location in Settings" }
                refreshWeather()
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun open(action: String) {
        try { startActivity(Intent(action)) } catch (e: Exception) { }
    }
}

class WebAppActivity : Activity() {
    private lateinit var browser: WebView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent.getStringExtra(EXTRA_URL)
        if (url.isNullOrBlank()) { finish(); return }
        browser = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = WebViewClient()
            loadUrl(url)
        }
        setContentView(browser)
        onBackInvokedDispatcher.registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT
        ) {
            if (browser.canGoBack()) browser.goBack() else finish()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    companion object {
        const val EXTRA_NAME = "web_app_name"
        const val EXTRA_URL = "web_app_url"
    }
}
