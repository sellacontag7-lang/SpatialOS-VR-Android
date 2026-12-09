package com.spatialos.vr

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.*
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.spatialos.vr.apps.InstalledAppLauncher
import com.spatialos.vr.apps.SpatialItem
import com.spatialos.vr.render.DisplayMode
import com.spatialos.vr.render.EnvTheme
import com.spatialos.vr.render.SpatialRendererView
import com.spatialos.vr.sensors.HeadTracker
import com.spatialos.vr.spatial.SpatialWindow
import com.spatialos.vr.tracking.HandTrackerEngine
import org.json.JSONArray
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var rootContainer: FrameLayout
    private lateinit var cameraPreview: PreviewView
    private lateinit var rendererView: SpatialRendererView
    private lateinit var windowsLayer: FrameLayout
    private lateinit var notificationBanner: TextView
    private lateinit var virtualKeyboardPanel: LinearLayout
    private lateinit var keyboardPreviewInput: EditText
    private lateinit var drawerOverlay: FrameLayout
    private lateinit var drawerContent: LinearLayout
    private lateinit var telemetryText: TextView
    private lateinit var btnToggleDot: Button

    private var headTracker: HeadTracker? = null
    private var handTracker: HandTrackerEngine? = null

    private val activeWindows = mutableListOf<SpatialWindow>()
    private val windowViews = mutableMapOf<String, View>()
    private val windowWebViews = mutableMapOf<String, WebView>()
    private var focusedWindowId: String? = null
    private var installedAppsCache: List<SpatialItem> = emptyList()

    private var isArabic = true
    private var globalVrScale = 1.0f
    private var vrNotificationsEnabled = true
    private var wasPinchTrigger = false
    private var draggedWindowId: String? = null
    private var lastTwoFingerSpread = 0f
    private var lastNotifiedGesture = ""

    private val uiHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor()

    private val cameraPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            handTracker?.cameraEnabled = true
            rendererView.displayMode = DisplayMode.CAMERA_PASSTHROUGH
            cameraPreview.visibility = View.VISIBLE
            handTracker?.startCamera(this, cameraPreview)
            notifyVr(if (isArabic) "📷 تم تفعيل الكاميرا وهيكل تتبع اليد" else "📷 Camera & Hand Tracking Active")
        } else {
            handTracker?.cameraEnabled = false
            notifyVr(if (isArabic) "⚠️ تم رفض إذن الكاميرا - يعمل الوضع الافتراضي" else "⚠️ Camera denied - Virtual Env active")
        }
    }

    private val imagePickerLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                contentResolver.openInputStream(uri)?.use { stream ->
                    val bmp = BitmapFactory.decodeStream(stream)
                    if (bmp != null) {
                        rendererView.customBackground = bmp
                        rendererView.envTheme = EnvTheme.CUSTOM_360
                        rendererView.displayMode = DisplayMode.VIRTUAL_ENV
                        notifyVr(if (isArabic) "🖼️ تم تعيين خلفية 360° من الهاتف" else "🖼️ 360° Custom Background Applied")
                    }
                }
            } catch (e: Throwable) {
                notifyVr("Image Error: ${e.message}")
            }
        }
    }

    private val videoPickerLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            openSpatialWindow(
                SpatialWindow(
                    id = "video_${System.currentTimeMillis()}",
                    title = if (isArabic) "🎬 مشغل السينما VR" else "🎬 VR Cinema Player",
                    url = uri.toString(),
                    isLocalVideo = true,
                    worldX = 0f,
                    worldY = 0f,
                    worldZ = 1.45f,
                    cinemaMode = true
                )
            )
            notifyVr(if (isArabic) "🎬 تم تشغيل الفيديو في وضع السينما" else "🎬 Video launched in Cinema Mode")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installCrashRecorder()
        super.onCreate(savedInstanceState)

        try {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } catch (_: Throwable) {
        }

        val previousCrash = getSharedPreferences("spatial_os_prefs", Context.MODE_PRIVATE)
            .getString("last_crash_log", null)
        if (!previousCrash.isNullOrBlank()) {
            showCrashRecoveryScreen(previousCrash)
            return
        }

        try {
            bootSpatialOS()
        } catch (t: Throwable) {
            val stack = Log.getStackTraceString(t)
            getSharedPreferences("spatial_os_prefs", Context.MODE_PRIVATE)
                .edit()
                .putString("last_crash_log", stack)
                .apply()
            showCrashRecoveryScreen(stack)
        }
    }

    private fun installCrashRecorder() {
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val stack = Log.getStackTraceString(throwable)
                getSharedPreferences("spatial_os_prefs", Context.MODE_PRIVATE)
                    .edit()
                    .putString("last_crash_log", stack)
                    .commit()
            } catch (_: Throwable) {
            }
            defaultHandler?.uncaughtException(thread, throwable)
        }
    }

    private fun showCrashRecoveryScreen(stackTrace: String) {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF050814.toInt())
            setPadding(28, 28, 28, 28)
        }

        val header = TextView(this).apply {
            text = "⚠️ تقرير التشخيص التلقائي - SpatialOS VR"
            setTextColor(Color.parseColor("#FF5252"))
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
        }
        container.addView(header)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 12, 0, 12)
        }

        btnRow.addView(makeHudButton("🚀 تشغيل آمن الآن (Safe Launch)", 0xFF0284C7.toInt()) {
            getSharedPreferences("spatial_os_prefs", Context.MODE_PRIVATE)
                .edit()
                .remove("last_crash_log")
                .remove("last_session")
                .apply()
            try {
                bootSpatialOS()
            } catch (e: Throwable) {
                Toast.makeText(this, "Error: ${e.message}", Toast.LENGTH_LONG).show()
            }
        })

        btnRow.addView(makeHudButton("📋 نسخ تفاصيل الخطأ") {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("SpatialOS_Crash", stackTrace))
            Toast.makeText(this, "تم نسخ التقرير", Toast.LENGTH_SHORT).show()
        })

        container.addView(btnRow)

        val scroll = ScrollView(this)
        val logText = TextView(this).apply {
            text = stackTrace
            setTextColor(Color.LTGRAY)
            textSize = 11f
            typeface = Typeface.MONOSPACE
        }
        scroll.addView(logText)
        container.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        setContentView(container)
    }

    private fun bootSpatialOS() {
        headTracker = HeadTracker(this)
        handTracker = HandTrackerEngine(this).apply {
            onStatusUpdate = { status ->
                notifyVr("✋ $status")
            }
        }

        buildSpatialUI()
        hideSystemBarsSafely()

        // Defer session / WebView boot slightly so the 360 VR UI renders immediately on frame 1
        uiHandler.postDelayed({
            try {
                restoreSession("last_session")
                if (activeWindows.isEmpty()) {
                    openSpatialWindow(
                        SpatialWindow(
                            id = "welcome_yt",
                            title = "YouTube VR",
                            url = "https://www.youtube.com",
                            worldX = 0f,
                            worldY = 0f,
                            worldZ = 1.6f
                        )
                    )
                }
            } catch (t: Throwable) {
                notifyVr("⚠️ WebView Notice: ${t.message}")
            }
        }, 450L)

        if (headTracker?.isHardwareSupported == false) {
            notifyVr(if (isArabic) "ℹ️ وضع التتبع باللمس واليد نشط" else "ℹ️ Touch & Hand tracking active")
        }

        ioExecutor.execute {
            try {
                installedAppsCache = InstalledAppLauncher.loadInstalledApps(this)
            } catch (_: Throwable) {
                installedAppsCache = emptyList()
            }
        }

        startSpatialLoop()
    }

    private fun hideSystemBarsSafely() {
        rootContainer.post {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    window.setDecorFitsSystemWindows(false)
                    window.insetsController?.let { controller ->
                        controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                        controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    }
                } else {
                    @Suppress("DEPRECATION")
                    window.decorView.systemUiVisibility = (
                        View.SYSTEM_UI_FLAG_FULLSCREEN
                            or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    )
                }
            } catch (_: Throwable) {
            }
        }
    }

    private fun buildSpatialUI() {
        rootContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }

        cameraPreview = PreviewView(this).apply {
            visibility = View.GONE
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
        rootContainer.addView(cameraPreview, FrameLayout.LayoutParams(-1, -1))

        rendererView = SpatialRendererView(this)
        rootContainer.addView(rendererView, FrameLayout.LayoutParams(-1, -1))

        windowsLayer = FrameLayout(this)
        rootContainer.addView(windowsLayer, FrameLayout.LayoutParams(-1, -1))

        // Top HUD Bar
        val topHud = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(16, 8, 16, 8)
            background = glassBg(0xAA0A0F1E.toInt(), 24f)
        }

        telemetryText = TextView(this).apply {
            setTextColor(Color.parseColor("#00E5FF"))
            textSize = 11f
            typeface = Typeface.MONOSPACE
            text = "RAM: -- | BAT: --% | 60 FPS"
        }
        topHud.addView(telemetryText, LinearLayout.LayoutParams(0, -2, 1f))

        btnToggleDot = makeHudButton(if (isArabic) "👁️ إخفاء النقطة" else "👁️ Hide Dot") {
            rendererView.showCenterDot = !rendererView.showCenterDot
            btnToggleDot.text = if (rendererView.showCenterDot) {
                if (isArabic) "👁️ إخفاء النقطة" else "👁️ Hide Dot"
            } else {
                if (isArabic) "⭕ إظهار النقطة" else "⭕ Show Dot"
            }
        }
        topHud.addView(btnToggleDot)

        topHud.addView(makeHudButton(if (isArabic) "🎯 توسيط" else "🎯 Recenter") {
            headTracker?.recenter()
            notifyVr(if (isArabic) "🎯 تمت معايرة نقطة المنتصف" else "🎯 VR Center Calibrated")
        })

        topHud.addView(makeHudButton(if (isArabic) "⌨️ كيبورد" else "⌨️ Keyboard") {
            virtualKeyboardPanel.visibility =
                if (virtualKeyboardPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        })

        topHud.addView(makeHudButton(if (isArabic) "🌐 EN" else "🌐 عربي") {
            isArabic = !isArabic
            recreate()
        })

        topHud.addView(makeHudButton(if (isArabic) "⛔ إيقاف الكل" else "⛔ Stop All", 0xAA7F1D1D.toInt()) {
            emergencyStopAll()
        })

        val topParams = FrameLayout.LayoutParams(-1, -2).apply {
            gravity = Gravity.TOP
            setMargins(14, 10, 14, 0)
        }
        rootContainer.addView(topHud, topParams)

        // Floating In-VR Notification Banner
        notificationBanner = TextView(this).apply {
            visibility = View.GONE
            setTextColor(Color.WHITE)
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            background = glassBg(0xDD0F172A.toInt(), 20f)
            setPadding(24, 10, 24, 10)
        }
        val notifParams = FrameLayout.LayoutParams(-2, -2).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            setMargins(0, 74, 0, 0)
        }
        rootContainer.addView(notificationBanner, notifParams)

        // Floating Virtual VR Keyboard
        buildVirtualKeyboard()

        // Bottom Dock
        val bottomDock = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(14, 6, 14, 6)
            background = glassBg(0xCC0A0F1E.toInt(), 30f)
        }

        bottomDock.addView(makeHudButton(if (isArabic) "📱 التطبيقات والسوشيال" else "📱 Apps & Social") {
            openDrawer("APPS")
        })
        bottomDock.addView(makeHudButton(if (isArabic) "🌌 البيئات 360°" else "🌌 Environments") {
            openDrawer("ENVS")
        })
        bottomDock.addView(makeHudButton(if (isArabic) "🪟 النوافذ والمساحات" else "🪟 Workspaces") {
            openDrawer("WINDOWS")
        })
        bottomDock.addView(makeHudButton(if (isArabic) "🎛️ مركز التحكم" else "🎛️ Control Center") {
            openDrawer("SETTINGS")
        })

        val bottomParams = FrameLayout.LayoutParams(-2, -2).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            setMargins(14, 0, 14, 12)
        }
        rootContainer.addView(bottomDock, bottomParams)

        // Slide-over Drawer
        drawerOverlay = FrameLayout(this).apply {
            visibility = View.GONE
            setBackgroundColor(0x99000000.toInt())
            setOnClickListener { visibility = View.GONE }
        }

        val drawerCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glassBg(0xF20B1120.toInt(), 28f)
            setPadding(22, 18, 22, 18)
            isClickable = true
        }

        val scroll = ScrollView(this)
        drawerContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(drawerContent)
        drawerCard.addView(scroll, LinearLayout.LayoutParams(-1, -1))

        val cardParams = FrameLayout.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.75f).toInt(),
            (resources.displayMetrics.heightPixels * 0.82f).toInt()
        ).apply {
            gravity = Gravity.CENTER
        }
        drawerOverlay.addView(drawerCard, cardParams)
        rootContainer.addView(drawerOverlay, FrameLayout.LayoutParams(-1, -1))

        setContentView(rootContainer)
    }

    private fun buildVirtualKeyboard() {
        virtualKeyboardPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = glassBg(0xEE0B1120.toInt(), 22f)
            setPadding(14, 10, 14, 10)
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        keyboardPreviewInput = EditText(this).apply {
            hint = if (isArabic) "اكتب نصاً أو رابطاً لإرساله للنافذة..." else "Type text or URL to send..."
            setHintTextColor(Color.GRAY)
            setTextColor(Color.WHITE)
            textSize = 12f
        }
        topBar.addView(keyboardPreviewInput, LinearLayout.LayoutParams(0, -2, 1f))

        topBar.addView(makeTinyBtn("GO") {
            val query = keyboardPreviewInput.text.toString().trim()
            val targetId = focusedWindowId ?: activeWindows.lastOrNull()?.id
            val web = targetId?.let { windowWebViews[it] }
            if (query.isNotEmpty() && web != null) {
                val url = if (query.startsWith("http://") || query.startsWith("https://")) {
                    query
                } else if (query.contains(".") && !query.contains(" ")) {
                    "https://$query"
                } else {
                    "https://www.google.com/search?q=${Uri.encode(query)}"
                }
                web.loadUrl(url)
                keyboardPreviewInput.setText("")
                virtualKeyboardPanel.visibility = View.GONE
            }
        })
        topBar.addView(makeTinyBtn("⌫") {
            val t = keyboardPreviewInput.text.toString()
            if (t.isNotEmpty()) {
                keyboardPreviewInput.setText(t.dropLast(1))
            }
        })
        topBar.addView(makeTinyBtn("✕", 0xFFDC2626.toInt()) {
            virtualKeyboardPanel.visibility = View.GONE
        })
        virtualKeyboardPanel.addView(topBar)

        val rows = listOf(
            listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"),
            listOf("Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P"),
            listOf("A", "S", "D", "F", "G", "H", "J", "K", "L", ".com"),
            listOf("ض", "ص", "ث", "ق", "ف", "غ", "ع", "ه", "خ", "ح"),
            listOf("ش", "س", "ي", "ب", "ل", "ا", "ت", "ن", "م", "SPACE")
        )

        for (r in rows) {
            val rowLayout = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            for (key in r) {
                val btn = Button(this).apply {
                    text = if (key == "SPACE") "␣" else key
                    setTextColor(Color.WHITE)
                    textSize = 10f
                    isAllCaps = false
                    setBackgroundColor(0xFF1E293B.toInt())
                    setPadding(4, 2, 4, 2)
                    layoutParams = LinearLayout.LayoutParams(0, 62, 1f).apply { setMargins(2, 2, 2, 2) }
                    setOnClickListener {
                        val appendChar = if (key == "SPACE") " " else key.lowercase()
                        keyboardPreviewInput.append(appendChar)
                    }
                }
                rowLayout.addView(btn)
            }
            virtualKeyboardPanel.addView(rowLayout)
        }

        val kbParams = FrameLayout.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.72f).toInt(),
            -2
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            setMargins(0, 0, 0, 74)
        }
        rootContainer.addView(virtualKeyboardPanel, kbParams)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun openSpatialWindow(win: SpatialWindow) {
        if (windowViews.containsKey(win.id)) return
        activeWindows.add(win)
        focusedWindowId = win.id

        val dp = resources.displayMetrics.density
        val wPx = (win.baseWidthDp * dp).toInt()
        val hPx = (win.baseHeightDp * dp).toInt()

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glassBg(0xEE0F172A.toInt(), 20f)
            setPadding(6, 6, 6, 6)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFF1E293B.toInt())
            setPadding(10, 4, 10, 4)
        }

        val titleView = TextView(this).apply {
            text = win.title
            setTextColor(Color.WHITE)
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
        }
        header.addView(titleView, LinearLayout.LayoutParams(0, -2, 1f))

        header.addView(makeTinyBtn("🎬") {
            win.cinemaMode = !win.cinemaMode
            if (win.cinemaMode) {
                win.saveCurrentAsPrevious()
                win.worldX = 0f
                win.worldY = 0f
                rendererView.cinemaDimActive = true
                notifyVr(if (isArabic) "🎬 تم تفعيل وضع السينما" else "🎬 Cinema Mode Enabled")
            } else {
                win.restorePrevious()
                rendererView.cinemaDimActive = activeWindows.any { it.cinemaMode }
            }
        })
        header.addView(makeTinyBtn("Z-") {
            win.worldZ = (win.worldZ - 0.25f).coerceAtLeast(0.5f)
        })
        header.addView(makeTinyBtn("Z+") {
            win.worldZ = (win.worldZ + 0.25f).coerceAtMost(4.6f)
        })
        header.addView(makeTinyBtn("−") {
            win.userScale = (win.userScale - 0.15f).coerceAtLeast(0.5f)
        })
        header.addView(makeTinyBtn("+") {
            win.userScale = (win.userScale + 0.15f).coerceAtMost(2.2f)
        })
        header.addView(makeTinyBtn("📌") {
            win.pinned = !win.pinned
            notifyVr(if (win.pinned) "📌 Window Pinned" else "🔓 Window Unpinned")
        })
        header.addView(makeTinyBtn("↩") {
            win.restorePrevious()
            rendererView.cinemaDimActive = activeWindows.any { it.cinemaMode }
        })
        header.addView(makeTinyBtn("✕", 0xFFDC2626.toInt()) {
            windowsLayer.removeView(card)
            windowViews.remove(win.id)
            windowWebViews.remove(win.id)
            activeWindows.removeAll { it.id == win.id }
            rendererView.cinemaDimActive = activeWindows.any { it.cinemaMode }
        })

        var downRawX = 0f
        var downRawY = 0f
        var startWorldX = 0f
        var startWorldY = 0f
        header.setOnTouchListener { _, event ->
            focusedWindowId = win.id
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    win.saveCurrentAsPrevious()
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startWorldX = win.worldX
                    startWorldY = win.worldY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    win.worldX = startWorldX + (event.rawX - downRawX)
                    win.worldY = startWorldY + (event.rawY - downRawY)
                    true
                }
                else -> false
            }
        }

        card.addView(header, LinearLayout.LayoutParams(-1, -2))

        if (win.isLocalVideo) {
            try {
                val videoView = VideoView(this).apply {
                    setVideoURI(Uri.parse(win.url))
                    val mc = MediaController(this@MainActivity)
                    mc.setAnchorView(this)
                    setMediaController(mc)
                    setOnPreparedListener { mp ->
                        mp.isLooping = true
                        start()
                    }
                }
                card.addView(videoView, LinearLayout.LayoutParams(-1, 0, 1f))
                rendererView.cinemaDimActive = win.cinemaMode
            } catch (t: Throwable) {
                card.addView(makeFallbackView("Video Player Unavailable: ${t.message}"), LinearLayout.LayoutParams(-1, 0, 1f))
            }
        } else {
            try {
                val webView = WebView(this).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = true
                    if (win.isDesktopMode) {
                        settings.userAgentString = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
                    }
                    webChromeClient = WebChromeClient()
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                            val targetUrl = request?.url?.toString() ?: return false
                            if (targetUrl.startsWith("http://") || targetUrl.startsWith("https://")) {
                                view?.loadUrl(targetUrl)
                                return true
                            }
                            return true
                        }
                    }
                    loadUrl(win.url)
                }
                windowWebViews[win.id] = webView
                card.addView(webView, LinearLayout.LayoutParams(-1, 0, 1f))
            } catch (t: Throwable) {
                card.addView(
                    makeFallbackView(
                        if (isArabic) "متصفح النظام (Android WebView) غير متوفر حالياً:
${win.url}"
                        else "System WebView unavailable:
${win.url}"
                    ),
                    LinearLayout.LayoutParams(-1, 0, 1f)
                )
            }
        }

        windowsLayer.addView(card, FrameLayout.LayoutParams(wPx, hPx))
        windowViews[win.id] = card
    }

    private fun makeFallbackView(msg: String): TextView = TextView(this).apply {
        text = msg
        setTextColor(Color.LTGRAY)
        gravity = Gravity.CENTER
        setPadding(20, 20, 20, 20)
        setBackgroundColor(0xFF090D16.toInt())
    }

    private fun openDrawer(tab: String) {
        drawerContent.removeAllViews()
        drawerOverlay.visibility = View.VISIBLE

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(this).apply {
            setTextColor(Color.parseColor("#00E5FF"))
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            text = when (tab) {
                "APPS" -> if (isArabic) "📱 التطبيقات ومواقع التواصل داخل VR" else "📱 VR Apps & Social Web"
                "ENVS" -> if (isArabic) "🌌 البيئات الافتراضية والوسائط 360°" else "🌌 Virtual Environments & 360° Media"
                "WINDOWS" -> if (isArabic) "🪟 إدارة النوافذ ومساحات العمل" else "🪟 Window Manager & Workspaces"
                else -> if (isArabic) "🎛️ مركز التحكم والإعدادات المتقدمة" else "🎛️ Control Center & Advanced Settings"
            }
        }
        topRow.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        topRow.addView(makeHudButton("✕") { drawerOverlay.visibility = View.GONE })
        drawerContent.addView(topRow)

        when (tab) {
            "APPS" -> renderAppsDrawer()
            "ENVS" -> renderEnvsDrawer()
            "WINDOWS" -> renderWorkspacesDrawer()
            "SETTINGS" -> renderSettingsDrawer()
        }
    }

    private fun renderAppsDrawer() {
        val searchBox = EditText(this).apply {
            hint = if (isArabic) "ابحث عن تطبيق أو موقع..." else "Search app or site..."
            setHintTextColor(Color.GRAY)
            setTextColor(Color.WHITE)
        }
        drawerContent.addView(searchBox)

        val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        drawerContent.addView(listContainer)

        fun populate(filter: String) {
            listContainer.removeAllViews()
            listContainer.addView(sectionLabel(if (isArabic) "🌐 مواقع التواصل (لوحات VR عائمة داخل التطبيق)" else "🌐 Social Media (Floating VR Web Panels)"))
            InstalledAppLauncher.getSocialPlatforms()
                .filter { it.title.contains(filter, ignoreCase = true) }
                .forEach { item ->
                    listContainer.addView(makeListItem("🌐  ${item.title}") {
                        openSpatialWindow(
                            SpatialWindow(
                                id = "social_${item.title}_${System.currentTimeMillis()}",
                                title = item.title,
                                url = item.url,
                                isDesktopMode = item.forceDesktop,
                                worldX = (activeWindows.size * 45f) - 45f,
                                worldY = 0f,
                                worldZ = 1.55f
                            )
                        )
                        drawerOverlay.visibility = View.GONE
                    })
                }

            listContainer.addView(sectionLabel(if (isArabic) "📲 تطبيقات الهاتف المثبتة (نوافذ حرة)" else "📲 Installed Android Apps (Freeform)"))
            installedAppsCache
                .filter { it.title.contains(filter, ignoreCase = true) }
                .forEach { app ->
                    listContainer.addView(makeListItem("📲  ${app.title}") {
                        val ok = InstalledAppLauncher.launchInFreeformWindow(this, app.packageName)
                        if (!ok) {
                            notifyVr(if (isArabic) "⚠️ تعذر فتح التطبيق" else "⚠️ Unable to launch app")
                        }
                        drawerOverlay.visibility = View.GONE
                    })
                }
        }

        populate("")
        searchBox.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                populate(s?.toString() ?: "")
            }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
    }

    private fun renderEnvsDrawer() {
        drawerContent.addView(sectionLabel(if (isArabic) "🎥 أوضاع العرض والكاميرا والسينما" else "🎥 Display, Camera & Cinema Modes"))

        drawerContent.addView(makeListItem(if (isArabic) "📷 وضع الكاميرا الواقعية (Camera Passthrough)" else "📷 Camera Passthrough Mode") {
            enableCameraWithPermission()
            drawerOverlay.visibility = View.GONE
        })

        drawerContent.addView(makeListItem(if (isArabic) "⬛ وضع الشاشة السوداء (Black Screen Mode)" else "⬛ Black Screen Mode") {
            rendererView.displayMode = DisplayMode.BLACK_SCREEN
            rendererView.cinemaDimActive = false
            cameraPreview.visibility = View.GONE
            drawerOverlay.visibility = View.GONE
        })

        drawerContent.addView(makeListItem(if (isArabic) "🥽 تبديل وضع النظارة المزدوج (VR Split Screen)" else "🥽 Toggle VR Split Screen") {
            rendererView.vrSplitScreen = !rendererView.vrSplitScreen
        })

        drawerContent.addView(makeListItem(if (isArabic) "🖼️ اختيار صورة خلفية 360° من الهاتف" else "🖼️ Pick 360° Photo Background from Phone") {
            imagePickerLauncher.launch("image/*")
            drawerOverlay.visibility = View.GONE
        })

        drawerContent.addView(makeListItem(if (isArabic) "🎬 تشغيل فيديو من الهاتف في وضع السينما VR" else "🎬 Open Local Video in VR Cinema Player") {
            videoPickerLauncher.launch("video/*")
            drawerOverlay.visibility = View.GONE
        })

        drawerContent.addView(sectionLabel(if (isArabic) "🌍 البيئات ثلاثية الأبعاد 360°" else "🌍 360° Virtual Environments"))
        EnvTheme.values().filter { it != EnvTheme.CUSTOM_360 }.forEach { theme ->
            val label = if (isArabic) theme.titleAr else theme.titleEn
            drawerContent.addView(makeListItem("✨  $label") {
                rendererView.envTheme = theme
                rendererView.displayMode = DisplayMode.VIRTUAL_ENV
                rendererView.showBackground = true
                rendererView.cinemaDimActive = false
                if (handTracker?.handTrackingEnabled != true) {
                    cameraPreview.visibility = View.GONE
                }
                drawerOverlay.visibility = View.GONE
            })
        }
    }

    private fun renderWorkspacesDrawer() {
        drawerContent.addView(sectionLabel(if (isArabic) "💾 مساحات العمل المحفوظة" else "💾 Saved VR Workspaces"))
        for (i in 1..3) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(makeHudButton(if (isArabic) "💾 حفظ مساحة $i" else "💾 Save WS $i") {
                saveSession("workspace_$i")
                notifyVr(if (isArabic) "💾 تم حفظ مساحة العمل $i" else "💾 Workspace $i saved")
            })
            row.addView(makeHudButton(if (isArabic) "📂 تحميل مساحة $i" else "📂 Load WS $i") {
                restoreSession("workspace_$i")
                drawerOverlay.visibility = View.GONE
            })
            drawerContent.addView(row)
        }

        drawerContent.addView(sectionLabel(if (isArabic) "🪟 النوافذ المفتوحة حالياً (${activeWindows.size})" else "🪟 Active Windows (${activeWindows.size})"))
        activeWindows.toList().forEach { win ->
            drawerContent.addView(makeListItem("🪟 ${win.title}  (Z: ${String.format("%.1f", win.worldZ)}m)") {
                win.worldX = 0f
                win.worldY = 0f
                win.worldZ = 1.5f
                focusedWindowId = win.id
                drawerOverlay.visibility = View.GONE
            })
        }
    }

    private fun renderSettingsDrawer() {
        val ht = headTracker ?: return
        val hnd = handTracker ?: return

        drawerContent.addView(makeToggleRow(
            if (isArabic) "🧭 تفعيل مستشعر الجيروسكوب (3DoF)" else "🧭 Gyroscope 3DoF Tracking",
            ht.enabled
        ) { ht.enabled = it })

        drawerContent.addView(makeSliderRow(
            if (isArabic) "حساسية الجيروسكوب" else "Gyroscope Sensitivity",
            (ht.sensitivity * 50).toInt(), 150
        ) { ht.sensitivity = (it.coerceAtLeast(10)) / 50f })

        drawerContent.addView(makeSliderRow(
            if (isArabic) "تنعيم الحركة ومنع الاهتزاز" else "Motion Smoothing",
            (ht.smoothing * 100).toInt(), 90
        ) { ht.smoothing = it / 100f })

        drawerContent.addView(makeToggleRow(
            if (isArabic) "✋ تتبع اليد والأصابع بالكاميرا (Hand Tracking)" else "✋ AI Hand & Finger Tracking",
            hnd.handTrackingEnabled
        ) { enabled ->
            hnd.handTrackingEnabled = enabled
            rendererView.showHandSkeleton = enabled
            if (enabled && !hnd.cameraEnabled) {
                enableCameraWithPermission()
            }
        })

        drawerContent.addView(makeToggleRow(
            if (isArabic) "🦴 إظهار هيكل عظام اليد على الشاشة" else "🦴 Show Visible Hand Skeleton",
            rendererView.showHandSkeleton
        ) { rendererView.showHandSkeleton = it })

        drawerContent.addView(makeToggleRow(
            if (isArabic) "🔦 إظهار مؤشر الليزر التفاعلي" else "🔦 Interactive Laser Pointer",
            rendererView.showLaserPointer
        ) { rendererView.showLaserPointer = it })

        drawerContent.addView(makeToggleRow(
            if (isArabic) "📷 تشغيل / إيقاف الكاميرا بالكامل" else "📷 Camera Power Toggle",
            hnd.cameraEnabled
        ) { enabled ->
            if (enabled) {
                enableCameraWithPermission()
            } else {
                hnd.cameraEnabled = false
                hnd.stopCamera()
                cameraPreview.visibility = View.GONE
                if (rendererView.displayMode == DisplayMode.CAMERA_PASSTHROUGH) {
                    rendererView.displayMode = DisplayMode.VIRTUAL_ENV
                }
            }
        })

        drawerContent.addView(makeHudButton(if (isArabic) "🔄 تبديل الكاميرا (أمامية / خلفية)" else "🔄 Switch Front / Rear Camera") {
            hnd.useFrontCamera = !hnd.useFrontCamera
            if (hnd.cameraEnabled) {
                hnd.startCamera(this, cameraPreview)
            }
        })

        drawerContent.addView(makeToggleRow(
            if (isArabic) "🔔 الإشعارات العائمة داخل VR" else "🔔 In-VR Floating Notifications",
            vrNotificationsEnabled
        ) { vrNotificationsEnabled = it })

        drawerContent.addView(makeSliderRow(
            if (isArabic) "سطوع الشاشة الافتراضية" else "Display Brightness",
            (rendererView.brightness * 100).toInt(), 100
        ) { rendererView.brightness = (it.coerceAtLeast(15)) / 100f })

        drawerContent.addView(makeSliderRow(
            if (isArabic) "مقياس النوافذ العام (VR Scale)" else "Global VR Scale",
            (globalVrScale * 50).toInt(), 120
        ) { globalVrScale = (it.coerceAtLeast(25)) / 50f })

        drawerContent.addView(makeSliderRow(
            if (isArabic) "تعديل المسافة بين العينين (IPD)" else "IPD Lens Offset",
            (rendererView.ipdOffsetPx + 60).toInt(), 120
        ) { rendererView.ipdOffsetPx = (it - 60).toFloat() })

        drawerContent.addView(makeToggleRow(
            if (isArabic) "🔋 وضع توفير البطارية (30 FPS)" else "🔋 Battery Saving Mode (30 FPS)",
            rendererView.targetFps == 30
        ) { saver ->
            rendererView.targetFps = if (saver) 30 else 60
        })

        drawerContent.addView(makeHudButton(if (isArabic) "♻️ إعادة ضبط جميع الإعدادات" else "♻️ Reset All Settings", 0xFF991B1B.toInt()) {
            ht.enabled = true
            ht.sensitivity = 1.0f
            ht.smoothing = 0.25f
            ht.recenter()
            rendererView.brightness = 1.0f
            rendererView.showCenterDot = true
            rendererView.showHandSkeleton = true
            rendererView.showLaserPointer = true
            rendererView.ipdOffsetPx = 0f
            rendererView.targetFps = 60
            rendererView.cinemaDimActive = false
            globalVrScale = 1.0f
            notifyVr(if (isArabic) "♻️ تمت استعادة الإعدادات الافتراضية" else "♻️ All settings reset")
            drawerOverlay.visibility = View.GONE
        })
    }

    private fun enableCameraWithPermission() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            handTracker?.cameraEnabled = true
            cameraPreview.visibility = if (rendererView.displayMode == DisplayMode.CAMERA_PASSTHROUGH) View.VISIBLE else View.INVISIBLE
            handTracker?.startCamera(this, cameraPreview)
        } else {
            cameraPermLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun emergencyStopAll() {
        headTracker?.enabled = false
        handTracker?.handTrackingEnabled = false
        handTracker?.cameraEnabled = false
        handTracker?.stopCamera()
        cameraPreview.visibility = View.GONE
        rendererView.displayMode = DisplayMode.BLACK_SCREEN
        rendererView.showHandSkeleton = false
        rendererView.cinemaDimActive = false
        notifyVr(if (isArabic) "⛔ تم إيقاف الكاميرا والتتبع بالكامل" else "⛔ All tracking & camera stopped")
    }

    private fun startSpatialLoop() {
        val ticker = object : Runnable {
            override fun run() {
                try {
                    val ht = headTracker ?: return
                    val hnd = handTracker ?: return
                    rendererView.headYaw = ht.yaw
                    rendererView.headPitch = ht.pitch
                    val hs = hnd.currentHandState
                    rendererView.handState = hs

                    val screenW = resources.displayMetrics.widthPixels.toFloat()
                    val screenH = resources.displayMetrics.heightPixels.toFloat()

                    if (hs.detected) {
                        if (hs.gestureLabel != lastNotifiedGesture && hs.gestureLabel != "POINT") {
                            lastNotifiedGesture = hs.gestureLabel
                        }

                        if (hs.isPinching) {
                            val hx = hs.cursorNorm.x * screenW
                            val hy = hs.cursorNorm.y * screenH
                            if (!wasPinchTrigger) {
                                wasPinchTrigger = true
                                draggedWindowId = activeWindows.lastOrNull { w ->
                                    val v = windowViews[w.id] ?: return@lastOrNull false
                                    hx in v.x..(v.x + v.width * v.scaleX) && hy in v.y..(v.y + v.height * v.scaleY)
                                }?.id
                                if (draggedWindowId != null) focusedWindowId = draggedWindowId
                            }
                            draggedWindowId?.let { id ->
                                activeWindows.find { it.id == id }?.let { win ->
                                    win.worldX = hx - screenW * 0.5f + ht.yaw * 10f
                                    win.worldY = hy - screenH * 0.5f - ht.pitch * 10f
                                }
                            }
                        } else {
                            wasPinchTrigger = false
                            draggedWindowId = null
                        }

                        if (hs.isTwoFingerZoom) {
                            if (lastTwoFingerSpread > 0f) {
                                val delta = (hs.fingerSpread - lastTwoFingerSpread) * 4.5f
                                val targetId = focusedWindowId ?: activeWindows.lastOrNull()?.id
                                activeWindows.find { it.id == targetId }?.let { win ->
                                    win.userScale = (win.userScale + delta).coerceIn(0.45f, 2.3f)
                                }
                            }
                            lastTwoFingerSpread = hs.fingerSpread
                        } else {
                            lastTwoFingerSpread = 0f
                        }
                    } else {
                        wasPinchTrigger = false
                        draggedWindowId = null
                        lastTwoFingerSpread = 0f
                    }

                    for (win in activeWindows) {
                        val view = windowViews[win.id] ?: continue
                        val scale = win.effectiveScale(globalVrScale)
                        val alpha = win.effectiveAlpha()

                        view.scaleX = scale
                        view.scaleY = scale
                        view.alpha = alpha
                        view.visibility = if (alpha <= 0.03f) View.INVISIBLE else View.VISIBLE

                        val yawOffset = if (win.pinned || win.cinemaMode) 0f else -ht.yaw * 11f
                        val pitchOffset = if (win.pinned || win.cinemaMode) 0f else ht.pitch * 11f

                        view.x = (screenW * 0.5f - view.width * 0.5f) + win.worldX + yawOffset
                        view.y = (screenH * 0.5f - view.height * 0.5f) + win.worldY + pitchOffset
                    }

                    updateTelemetry()
                } catch (_: Throwable) {
                }
                uiHandler.postDelayed(this, 16L)
            }
        }
        uiHandler.post(ticker)
    }

    private fun updateTelemetry() {
        try {
            val am = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val memInfo = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(memInfo)
            val availMb = memInfo.availMem / (1024 * 1024)

            val bm = getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            val batPct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 0
            val handTag = if (handTracker?.currentHandState?.detected == true) {
                " | ✋ ${handTracker?.currentHandState?.gestureLabel}"
            } else {
                ""
            }

            telemetryText.text = "RAM: ${availMb}MB | BAT: ${batPct}% | ${rendererView.currentFps} FPS$handTag"
        } catch (_: Throwable) {
        }
    }

    private fun notifyVr(msg: String) {
        uiHandler.post {
            try {
                if (!vrNotificationsEnabled || !::notificationBanner.isInitialized) return@post
                notificationBanner.text = msg
                notificationBanner.visibility = View.VISIBLE
                uiHandler.removeCallbacks(hideNotifRunnable)
                uiHandler.postDelayed(hideNotifRunnable, 2800L)
            } catch (_: Throwable) {
            }
        }
    }

    private val hideNotifRunnable = Runnable {
        try {
            if (::notificationBanner.isInitialized) {
                notificationBanner.visibility = View.GONE
            }
        } catch (_: Throwable) {
        }
    }

    private fun saveSession(key: String) {
        try {
            val arr = JSONArray()
            activeWindows.forEach { arr.put(it.toJson()) }
            getSharedPreferences("spatial_os_prefs", Context.MODE_PRIVATE)
                .edit()
                .putString(key, arr.toString())
                .apply()
        } catch (_: Throwable) {
        }
    }

    private fun restoreSession(key: String) {
        val raw = getSharedPreferences("spatial_os_prefs", Context.MODE_PRIVATE)
            .getString(key, null) ?: return
        try {
            windowsLayer.removeAllViews()
            windowViews.clear()
            windowWebViews.clear()
            activeWindows.clear()
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                openSpatialWindow(SpatialWindow.fromJson(arr.getJSONObject(i)))
            }
        } catch (_: Throwable) {
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val topWin = activeWindows.find { it.id == focusedWindowId } ?: activeWindows.lastOrNull()
        if (topWin != null) {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> { topWin.worldX -= 35f; return true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { topWin.worldX += 35f; return true }
                KeyEvent.KEYCODE_DPAD_UP -> { topWin.worldZ = (topWin.worldZ - 0.2f).coerceAtLeast(0.5f); return true }
                KeyEvent.KEYCODE_DPAD_DOWN -> { topWin.worldZ = (topWin.worldZ + 0.2f).coerceAtMost(4.5f); return true }
                KeyEvent.KEYCODE_BUTTON_L1 -> { topWin.userScale = (topWin.userScale - 0.12f).coerceAtLeast(0.5f); return true }
                KeyEvent.KEYCODE_BUTTON_R1 -> { topWin.userScale = (topWin.userScale + 0.12f).coerceAtMost(2.2f); return true }
                KeyEvent.KEYCODE_BUTTON_SELECT, KeyEvent.KEYCODE_BUTTON_START -> {
                    headTracker?.recenter()
                    notifyVr("🎯 Gamepad Recenter")
                    return true
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onResume() {
        super.onResume()
        headTracker?.start()
        if (handTracker?.cameraEnabled == true && ::cameraPreview.isInitialized) {
            handTracker?.startCamera(this, cameraPreview)
        }
    }

    override fun onPause() {
        super.onPause()
        saveSession("last_session")
        headTracker?.stop()
        handTracker?.stopCamera()
    }

    override fun onDestroy() {
        super.onDestroy()
        uiHandler.removeCallbacksAndMessages(null)
        handTracker?.shutdown()
        try {
            ioExecutor.shutdown()
        } catch (_: Throwable) {
        }
    }

    private fun glassBg(color: Int, radius: Float): GradientDrawable = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius
        setStroke(2, 0x4400E5FF)
    }

    private fun makeHudButton(label: String, bgColor: Int = 0xFF1E293B.toInt(), onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 11f
            isAllCaps = false
            background = glassBg(bgColor, 18f)
            setPadding(16, 6, 16, 6)
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { setMargins(5, 4, 5, 4) }
            setOnClickListener { onClick() }
        }

    private fun makeTinyBtn(label: String, bgColor: Int = 0xFF334155.toInt(), onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 10f
            isAllCaps = false
            setBackgroundColor(bgColor)
            setPadding(8, 2, 8, 2)
            layoutParams = LinearLayout.LayoutParams(64, 54).apply { setMargins(2, 0, 2, 0) }
            setOnClickListener { onClick() }
        }

    private fun sectionLabel(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(Color.parseColor("#38BDF8"))
        textSize = 13f
        setTypeface(null, Typeface.BOLD)
        setPadding(4, 16, 4, 8)
    }

    private fun makeListItem(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        setTextColor(Color.WHITE)
        textSize = 13f
        background = glassBg(0xFF1E293B.toInt(), 14f)
        setPadding(18, 13, 18, 13)
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 5, 0, 5) }
        setOnClickListener { onClick() }
    }

    private fun makeToggleRow(label: String, initial: Boolean, onChange: (Boolean) -> Unit): Switch =
        Switch(this).apply {
            text = label
            isChecked = initial
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding(8, 10, 8, 10)
            setOnCheckedChangeListener { _, checked -> onChange(checked) }
        }

    private fun makeSliderRow(label: String, initial: Int, maxVal: Int, onChange: (Int) -> Unit): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(8, 6, 8, 6)
            addView(TextView(context).apply {
                text = label
                setTextColor(Color.LTGRAY)
                textSize = 12f
            })
            addView(SeekBar(context).apply {
                max = maxVal
                progress = initial
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        if (fromUser) onChange(p)
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {}
                })
            })
        }
}
