package app.pokescale.scanner.overlay

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import app.pokescale.scanner.MainActivity
import app.pokescale.scanner.engine.ActivePokemonScan
import app.pokescale.scanner.engine.AppraisalBarScanner
import app.pokescale.scanner.engine.PokemonSpeciesEntry
import app.pokescale.scanner.engine.ShowcaseEngine
import app.pokescale.scanner.engine.TwoStepScanLinker
import app.pokescale.scanner.paste.PokeScalePasteAccessibilityService
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.max

/**
 * CalcyIV / PokéGenie-style Real-Time Screen Scanner & Floating HUD Service.
 *
 * - Captures Pokémon GO frames continuously via `MediaProjection` + `VirtualDisplay` + `ImageReader`.
 * - Runs 100% offline on-device OCR (Google ML Kit Latin v2) + pixel IV bar geometry (`0-15`).
 * - Auto-links Step 1 (Summary weight + height + XXL) and Step 2 (Appraisal IVs + height) as you scroll.
 * - Auto-copies `X####Name` to clipboard AND feeds `PokeScalePasteAccessibilityService` for instant auto-paste!
 */
class PokeScaleOverlayService : Service() {

    companion object {
        const val ACTION_START = "app.pokescale.scanner.action.START_OVERLAY"
        const val ACTION_STOP = "app.pokescale.scanner.action.STOP_OVERLAY"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        private const val CHANNEL_ID = "pokescale_realtime_overlay"
        private const val NOTIFICATION_ID = 4108

        @Volatile
        var isRunning: Boolean = false
            private set
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var scanLoopJob: Job? = null

    private var windowManager: WindowManager? = null
    private var overlayRoot: LinearLayout? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private var tvHeaderBadge: TextView? = null
    private var tvNickname: TextView? = null
    private var tvScore: TextView? = null
    private var tvMeta: TextView? = null
    private var btnAutoPasteToggle: TextView? = null
    private var btnPasteNow: TextView? = null

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private val textRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }
    private val scanLinker = TwoStepScanLinker()
    private lateinit var speciesCatalog: List<PokemonSpeciesEntry>

    private var lastCopiedNickname: String = ""
    private var previousSignature: IntArray? = null

    override fun onCreate() {
        super.onCreate()
        speciesCatalog = ShowcaseEngine.loadSpeciesCatalog(this)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        val resultData = intent?.let {
            IntentCompat.getParcelableExtra(it, EXTRA_RESULT_DATA, Intent::class.java)
        }

        if (resultCode != Activity.RESULT_OK || resultData == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        // Android 14 (API 34) requirement: startForeground with FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        // MUST execute BEFORE mediaProjectionManager.getMediaProjection(...)
        val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), fgType)

        startMediaProjectionCapture(resultCode, resultData)
        if (Settings.canDrawOverlays(this)) {
            ensureFloatingHudAttached()
        }
        startRealtimeScanLoop()
        isRunning = true

        return START_NOT_STICKY
    }

    private fun startMediaProjectionCapture(resultCode: Int, resultData: Intent) {
        teardownCapture()

        val mpManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = mpManager.getMediaProjection(resultCode, resultData) ?: return
        mediaProjection = projection

        // Android 14 requirement: registerCallback MUST be called before createVirtualDisplay
        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stopSelf()
            }
        }, mainHandler)

        val metrics = resources.displayMetrics
        // Scale to ~720p width for crisp <45ms ML Kit OCR + IV bar measurement without battery drain
        val scale = if (metrics.widthPixels > 720) 720f / metrics.widthPixels.toFloat() else 1f
        val captureW = max(360, ((metrics.widthPixels * scale).toInt() / 2) * 2)
        val captureH = max(640, ((metrics.heightPixels * scale).toInt() / 2) * 2)
        val densityDpi = metrics.densityDpi

        val reader = ImageReader.newInstance(captureW, captureH, PixelFormat.RGBA_8888, 2)
        imageReader = reader

        virtualDisplay = projection.createVirtualDisplay(
            "PokeScaleRealtimeScanner",
            captureW,
            captureH,
            densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            mainHandler
        )
    }

    private fun startRealtimeScanLoop() {
        scanLoopJob?.cancel()
        scanLoopJob = serviceScope.launch {
            while (isActive) {
                delay(650L)
                val frameBitmap = captureLatestBitmap() ?: continue

                val activeScan = withContext(Dispatchers.Default) {
                    val sig = AppraisalBarScanner.computeFrameSignature(frameBitmap)
                    val delta = AppraisalBarScanner.signatureDelta(previousSignature, sig)
                    previousSignature = sig

                    // Skip re-running OCR when screen hasn't changed (~0% idle CPU while viewing same screen)
                    if (delta < 2.2) {
                        frameBitmap.recycle()
                        return@withContext null
                    }

                    val ivBars = AppraisalBarScanner.analyze(frameBitmap)
                    val ocrText = recognizeTextOffline(frameBitmap)
                    frameBitmap.recycle()

                    if (ocrText.isBlank() && !ivBars.detected) {
                        return@withContext null
                    }

                    val parsed = ShowcaseEngine.parsePokemonScreenshotText(
                        rawText = ocrText,
                        catalog = speciesCatalog,
                        appraisal = ivBars
                    )
                    val namingPrefs = ShowcaseEngine.loadNamingPreferences(this@PokeScaleOverlayService)
                    scanLinker.processFrame(parsed, namingPrefs)
                }

                if (activeScan != null) {
                    onPokemonScanned(activeScan)
                }
            }
        }
    }

    private fun captureLatestBitmap(): Bitmap? {
        val reader = imageReader ?: return null
        val image = try {
            reader.acquireLatestImage()
        } catch (_: Exception) {
            null
        } ?: return null

        return try {
            val width = image.width
            val height = image.height
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * width

            val paddedWidth = width + rowPadding / pixelStride
            val rawBitmap = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888)
            rawBitmap.copyPixelsFromBuffer(buffer)
            if (paddedWidth == width) {
                rawBitmap
            } else {
                val cropped = Bitmap.createBitmap(rawBitmap, 0, 0, width, height)
                rawBitmap.recycle()
                cropped
            }
        } catch (_: Exception) {
            null
        } finally {
            image.close()
        }
    }

    private suspend fun recognizeTextOffline(bitmap: Bitmap): String =
        suspendCancellableCoroutine { cont ->
            val inputImage = InputImage.fromBitmap(bitmap, 0)
            textRecognizer.process(inputImage)
                .addOnSuccessListener { visionText ->
                    if (cont.isActive) cont.resume(visionText.text)
                }
                .addOnFailureListener {
                    if (cont.isActive) cont.resume("")
                }
        }

    private fun onPokemonScanned(scan: ActivePokemonScan) {
        updateFloatingHudUi(scan)

        // Update Accessibility Auto-Paste target & system clipboard in real time
        if (scan.nickname.isNotBlank() && scan.nickname != lastCopiedNickname) {
            lastCopiedNickname = scan.nickname
            PokeScalePasteAccessibilityService.latestNickname = scan.nickname

            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("PokeScale Nickname", scan.nickname))
        }
    }

    private fun ensureFloatingHudAttached() {
        if (overlayRoot != null) return
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        windowManager = wm

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(11), dp(14), dp(11))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                setColor(Color.parseColor("#F20F172A"))
                setStroke(dp(1), Color.parseColor("#334155"))
            }
        }

        // Top Row: Drag handle + Link Status + Close button
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val headerLabel = TextView(this).apply {
            text = "PokeScale · Scroll Pokémon GO"
            setTextColor(Color.parseColor("#38BDF8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val closeBtn = TextView(this).apply {
            text = "✕"
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(8), dp(2), dp(4), dp(2))
            setOnClickListener { stopSelf() }
        }
        topRow.addView(headerLabel)
        topRow.addView(closeBtn)

        // Main Readout Row: X1008Jigglyp   1,008 pts
        val mainRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            setPadding(0, dp(4), 0, dp(2))
        }
        val nickView = TextView(this).apply {
            text = "Waiting…"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            typeface = Typeface.MONOSPACE
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val scoreView = TextView(this).apply {
            text = "— pts"
            setTextColor(Color.parseColor("#FBBF24"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.MONOSPACE
        }
        mainRow.addView(nickView)
        mainRow.addView(scoreView)

        // Sub-metadata line
        val metaView = TextView(this).apply {
            text = "Open Pokémon GO Summary or Appraisal"
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.MONOSPACE
            setPadding(0, 0, 0, dp(8))
        }

        // Action Row: Auto-Paste toggle + Paste Now button
        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val autoPasteBtn = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(7), dp(10), dp(7))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
            setOnClickListener {
                PokeScalePasteAccessibilityService.autoPasteEnabled =
                    !PokeScalePasteAccessibilityService.autoPasteEnabled
                refreshAutoPasteButtonStyle()
            }
        }
        val pasteNowBtn = TextView(this).apply {
            text = "Paste / Copy"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#2563EB"))
            }
            setOnClickListener {
                val pasted = PokeScalePasteAccessibilityService.instance?.pasteIntoFocusedFieldNow() ?: false
                val nick = PokeScalePasteAccessibilityService.latestNickname
                if (nick.isNotBlank()) {
                    val cb = this@PokeScaleOverlayService.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cb?.setPrimaryClip(ClipData.newPlainText("PokeScale Nickname", nick))
                }
                this@apply.text = if (pasted) "Pasted ✓" else "Copied ✓"
                mainHandler.postDelayed({ this@apply.text = "Paste / Copy" }, 1200L)
            }
        }
        actionRow.addView(autoPasteBtn)
        actionRow.addView(pasteNowBtn)

        root.addView(topRow)
        root.addView(mainRow)
        root.addView(metaView)
        root.addView(actionRow)

        val params = WindowManager.LayoutParams(
            dp(296),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(16)
            y = dp(96)
        }

        enableDragGesture(root, params)

        tvHeaderBadge = headerLabel
        tvNickname = nickView
        tvScore = scoreView
        tvMeta = metaView
        btnAutoPasteToggle = autoPasteBtn
        btnPasteNow = pasteNowBtn
        overlayRoot = root
        layoutParams = params

        refreshAutoPasteButtonStyle()
        wm.addView(root, params)
    }

    private fun refreshAutoPasteButtonStyle() {
        val btn = btnAutoPasteToggle ?: return
        val a11yReady = PokeScalePasteAccessibilityService.instance != null
        val active = PokeScalePasteAccessibilityService.autoPasteEnabled
        btn.text = when {
            !a11yReady -> "Auto-Paste (Enable A11y)"
            active -> "Auto-Paste: ON"
            else -> "Auto-Paste: OFF"
        }
        btn.setTextColor(if (active && a11yReady) Color.parseColor("#ECFDF5") else Color.parseColor("#CBD5E1"))
        btn.background = GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            setColor(if (active && a11yReady) Color.parseColor("#059669") else Color.parseColor("#1E293B"))
        }
    }

    private fun updateFloatingHudUi(scan: ActivePokemonScan) {
        tvHeaderBadge?.text = "PokeScale · ${scan.stepBadge}"
        tvNickname?.text = scan.nickname
        tvScore?.text = "${scan.score.totalScore} pts"
        val ivTag = if (scan.ivLinked) {
            "IVs ${scan.ivAttack}/${scan.ivDefense}/${scan.ivHp}"
        } else {
            "Est IVs"
        }
        tvMeta?.text = String.format(
            Locale.US,
            "%s (%s) · %.2fm · %.1fkg · %s",
            scan.speciesName,
            scan.sizeClass,
            scan.heightM,
            scan.weightKg,
            ivTag
        )
        refreshAutoPasteButtonStyle()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun enableDragGesture(view: View, params: WindowManager.LayoutParams) {
        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        var dragging = false

        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > 6 || abs(dy) > 6) {
                        dragging = true
                        params.x = initialX + dx
                        params.y = initialY + dy
                        windowManager?.updateViewLayout(view, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> dragging
                else -> false
            }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "PokeScale Real-Time Overlay",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Runs real-time Pokémon GO Showcase OCR and floating HUD"
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, PokeScaleOverlayService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .setContentTitle("PokeScale Real-Time Scanner Active")
            .setContentText("Scrolling Pokémon GO · Auto-copy & Auto-paste ready")
            .setContentIntent(openIntent)
            .addAction(0, "Stop Overlay", stopIntent)
            .setOngoing(true)
            .build()
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()

    private fun teardownCapture() {
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        mediaProjection?.stop()
        mediaProjection = null
    }

    override fun onDestroy() {
        isRunning = false
        scanLoopJob?.cancel()
        serviceScope.cancel()
        teardownCapture()
        overlayRoot?.let { view ->
            try {
                windowManager?.removeView(view)
            } catch (_: Exception) {
            }
        }
        overlayRoot = null
        textRecognizer.close()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
