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
import app.pokescale.scanner.engine.OcrLineBox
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
 * Engineered for Android 14+ Single-App MediaProjection ("Share one app" -> Pokémon GO):
 * - No HUD masking is applied because single-app capture records ONLY Pokémon GO's window buffer.
 * - Dynamically adapts `VirtualDisplay` + `ImageReader` on `onCapturedContentResize` so single-app
 *   frames have zero letterboxing or aspect-ratio distortion.
 * - Runs 100% offline on-device OCR (Google ML Kit Latin) + label-anchored pixel IV bar scanning (`0-15`).
 * - Links Step 1 (Summary) + Step 2 (Appraisal) in real time and feeds `PokeScalePasteAccessibilityService`.
 */
class PokeScaleOverlayService : Service() {

    companion object {
        const val ACTION_START = "app.pokescale.scanner.action.START_OVERLAY"
        const val ACTION_STOP = "app.pokescale.scanner.action.STOP_OVERLAY"
        const val ACTION_REFRESH_PREFS = "app.pokescale.scanner.action.REFRESH_PREFS"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        private const val CHANNEL_ID = "pokescale_realtime_overlay"
        private const val NOTIFICATION_ID = 4108

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        private var activeService: PokeScaleOverlayService? = null

        fun refreshOverlayPrefsOnMainThread() {
            val svc = activeService ?: return
            svc.mainHandler.post {
                PokeScalePasteAccessibilityService.syncAutoPastePreference(svc)
                svc.refreshAutoPasteButtonStyle()
            }
        }
    }

    private data class VisionScanOutput(
        val fullText: String,
        val lines: List<OcrLineBox>
    )

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var scanLoopJob: Job? = null

    private var windowManager: WindowManager? = null
    private var overlayRoot: LinearLayout? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private var tvHeaderBadge: TextView? = null
    private var tvNickname: TextView? = null
    private var tvScore: TextView? = null
    private var tvMeta: TextView? = null
    private var btnFormOverride: TextView? = null
    private var btnAutoPasteToggle: TextView? = null
    private var btnPasteNow: TextView? = null

    private val readerLock = Any()
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var activeCaptureWidth: Int = 0
    private var activeCaptureHeight: Int = 0
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var isTargetAppVisible: Boolean = true

    @Volatile
    private var forceNextScan: Boolean = true

    private val textRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }
    private val scanLinker = TwoStepScanLinker()
    private lateinit var speciesCatalog: List<PokemonSpeciesEntry>

    private var lastCopiedNickname: String = ""
    private var lastAnalyzedSignature: IntArray? = null
    private var lastAnalyzedAtMs: Long = 0L
    private var wasIvBarsVisibleLastFrame: Boolean = false

    override fun onCreate() {
        super.onCreate()
        activeService = this
        speciesCatalog = ShowcaseEngine.loadSpeciesCatalog(this)
        PokeScalePasteAccessibilityService.syncAutoPastePreference(this)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_REFRESH_PREFS) {
            PokeScalePasteAccessibilityService.syncAutoPastePreference(this)
            refreshAutoPasteButtonStyle()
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
        forceNextScan = true
        startRealtimeScanLoop()
        isRunning = true

        return START_NOT_STICKY
    }

    private fun computeScaledDimensions(rawWidth: Int, rawHeight: Int): Pair<Int, Int> {
        val safeW = max(240, rawWidth)
        val safeH = max(240, rawHeight)
        // Scale to ~720px width for crisp <45ms ML Kit OCR + accurate IV bar geometry
        val scale = if (safeW > 768) 768f / safeW.toFloat() else 1f
        val scaledW = max(320, ((safeW * scale).toInt() / 2) * 2)
        val scaledH = max(320, ((safeH * scale).toInt() / 2) * 2)
        return scaledW to scaledH
    }

    private fun startMediaProjectionCapture(resultCode: Int, resultData: Intent) {
        teardownCapture()

        val mpManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = mpManager.getMediaProjection(resultCode, resultData) ?: return
        mediaProjection = projection
        isTargetAppVisible = true

        // Android 14+ requirement: registerCallback MUST be called before createVirtualDisplay.
        // Also handles Single-App Screen Sharing window resize & visibility events seamlessly!
        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stopSelf()
            }

            override fun onCapturedContentResize(width: Int, height: Int) {
                if (width <= 0 || height <= 0) return
                resizeSingleAppCapture(width, height)
            }

            override fun onCapturedContentVisibilityChanged(isVisible: Boolean) {
                isTargetAppVisible = isVisible
                if (isVisible) {
                    forceNextScan = true
                }
            }
        }, mainHandler)

        val metrics = resources.displayMetrics
        val (captureW, captureH) = computeScaledDimensions(metrics.widthPixels, metrics.heightPixels)
        val densityDpi = metrics.densityDpi

        synchronized(readerLock) {
            val reader = ImageReader.newInstance(captureW, captureH, PixelFormat.RGBA_8888, 2)
            imageReader = reader
            activeCaptureWidth = captureW
            activeCaptureHeight = captureH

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
    }

    private fun resizeSingleAppCapture(contentWidth: Int, contentHeight: Int) {
        val (newW, newH) = computeScaledDimensions(contentWidth, contentHeight)
        if (newW == activeCaptureWidth && newH == activeCaptureHeight) return

        val densityDpi = resources.displayMetrics.densityDpi
        synchronized(readerLock) {
            val vd = virtualDisplay ?: return
            val oldReader = imageReader
            val newReader = ImageReader.newInstance(newW, newH, PixelFormat.RGBA_8888, 2)
            imageReader = newReader
            activeCaptureWidth = newW
            activeCaptureHeight = newH
            try {
                vd.resize(newW, newH, densityDpi)
                vd.setSurface(newReader.surface)
            } catch (_: Exception) {
            }
            try {
                oldReader?.close()
            } catch (_: Exception) {
            }
            forceNextScan = true
        }
    }

    private fun startRealtimeScanLoop() {
        scanLoopJob?.cancel()
        scanLoopJob = serviceScope.launch {
            while (isActive) {
                delay(500L)
                if (!isTargetAppVisible) continue

                val frameBitmap = captureLatestBitmap() ?: continue
                val nowMs = System.currentTimeMillis()
                val shouldForce = forceNextScan || (nowMs - lastAnalyzedAtMs) >= 1800L

                val activeScan = withContext(Dispatchers.Default) {
                    try {
                        val sig = AppraisalBarScanner.computeFrameSignature(frameBitmap)
                        val delta = AppraisalBarScanner.signatureDelta(lastAnalyzedSignature, sig)

                        // Only skip when frame is genuinely identical AND within the 1.8s heartbeat window.
                        // Never overwrite lastAnalyzedSignature on skipped frames so gradual transitions
                        // (such as Pokémon GO's white Appraisal card sliding over Summary) are always caught!
                        if (!shouldForce && delta < 0.65) {
                            return@withContext null
                        }

                        lastAnalyzedSignature = sig
                        lastAnalyzedAtMs = nowMs
                        forceNextScan = false

                        val vision = recognizeVisionOffline(frameBitmap)
                        val ivBars = AppraisalBarScanner.analyze(frameBitmap, vision.lines)
                        val detectedGender = AppraisalBarScanner.detectGenderIcon(frameBitmap)
                        val ivStateTransitioned = ivBars.detected != wasIvBarsVisibleLastFrame
                        val newlyClosedIvBars = !ivBars.detected && wasIvBarsVisibleLastFrame
                        wasIvBarsVisibleLastFrame = ivBars.detected

                        if (vision.fullText.isBlank() && !ivBars.detected) {
                            return@withContext null
                        }

                        val parsed = ShowcaseEngine.parsePokemonScreenshotText(
                            rawText = vision.fullText,
                            catalog = speciesCatalog,
                            appraisal = ivBars,
                            ocrLines = vision.lines,
                            frameWidth = frameBitmap.width,
                            frameHeight = frameBitmap.height,
                            detectedGender = detectedGender
                        )
                        val namingPrefs = ShowcaseEngine.loadNamingPreferences(this@PokeScaleOverlayService)
                        val result = scanLinker.processFrame(parsed, namingPrefs, nowMs)
                        Triple(result, scanLinker.didResetForNewWeight, ivStateTransitioned || (newlyClosedIvBars && (result?.heightM ?: 0.0) <= 0.0))
                    } finally {
                        frameBitmap.recycle()
                    }
                } ?: continue

                val (resolvedScan, resetForNewWeight, shouldScheduleFollowUp) = activeScan
                if (shouldScheduleFollowUp) {
                    // Pokémon GO animates IV bars opening (~300ms) and Appraisal overlay fading out (~300ms);
                    // schedule one immediate follow-up scan so both IVs and post-Appraisal Summary Height settle cleanly.
                    mainHandler.postDelayed({ forceNextScan = true }, 350L)
                }

                if (resetForNewWeight) {
                    lastCopiedNickname = ""
                    PokeScalePasteAccessibilityService.clearCandidateOnNewWeight()
                    if (resolvedScan == null) {
                        // New weight caught mid-swipe before height settled: clear stale HUD & rescan immediately
                        lastAnalyzedSignature = null
                        forceNextScan = true
                        tvHeaderBadge?.text = "PokeScale · Fresh Scan…"
                        tvNickname?.text = "Scanning…"
                        tvScore?.text = "— pts"
                        tvMeta?.text = "New weight detected · Reading fresh stats…"
                        btnFormOverride?.visibility = View.GONE
                    }
                }

                if (resolvedScan != null) {
                    onPokemonScanned(resolvedScan)
                }
            }
        }
    }

    private fun captureLatestBitmap(): Bitmap? {
        synchronized(readerLock) {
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
    }

    private suspend fun recognizeVisionOffline(bitmap: Bitmap): VisionScanOutput =
        suspendCancellableCoroutine { cont ->
            val inputImage = InputImage.fromBitmap(bitmap, 0)
            textRecognizer.process(inputImage)
                .addOnSuccessListener { visionText ->
                    if (cont.isActive) {
                        val extractedLines = ArrayList<OcrLineBox>()
                        for (block in visionText.textBlocks) {
                            for (line in block.lines) {
                                val box = line.boundingBox
                                if (box != null && line.text.isNotBlank()) {
                                    extractedLines.add(
                                        OcrLineBox(
                                            text = line.text,
                                            left = box.left,
                                            top = box.top,
                                            right = box.right,
                                            bottom = box.bottom
                                        )
                                    )
                                }
                            }
                        }
                        cont.resume(VisionScanOutput(visionText.text, extractedLines))
                    }
                }
                .addOnFailureListener {
                    if (cont.isActive) cont.resume(VisionScanOutput("", emptyList()))
                }
        }

    private fun onPokemonScanned(scan: ActivePokemonScan) {
        updateFloatingHudUi(scan)

        // Update candidate nickname: arms auto-paste ONLY if this unique name has never been auto-pasted before
        if (scan.nickname.isNotBlank() && scan.nickname != lastCopiedNickname) {
            lastCopiedNickname = scan.nickname
            PokeScalePasteAccessibilityService.updateCandidateNickname(this, scan.nickname)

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

        // Main Readout Row: X1008Jigglyp   1,008 pts (tap to force immediate rescan)
        val mainRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            setPadding(0, dp(4), 0, dp(2))
            setOnClickListener {
                forceNextScan = true
                tvHeaderBadge?.text = "PokeScale · Rescanning…"
            }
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
            text = "Single-App Live Scan · Tap readout to rescan"
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.MONOSPACE
            setPadding(0, 0, 0, dp(6))
        }

        // Optional 1-Tap Form Override Row (shown automatically for regional/multi-form Pokémon)
        val formOverrideBtn = TextView(this).apply {
            visibility = View.GONE
            setTextColor(Color.parseColor("#BAE6FD"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = GradientDrawable().apply {
                cornerRadius = dp(9).toFloat()
                setColor(Color.parseColor("#1E293B"))
                setStroke(dp(1), Color.parseColor("#0284C7"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(6)
            }
            setOnClickListener {
                val namingPrefs = ShowcaseEngine.loadNamingPreferences(this@PokeScaleOverlayService)
                val cycled = scanLinker.cycleFormOverride(speciesCatalog, namingPrefs)
                if (cycled != null) {
                    onPokemonScanned(cycled)
                }
            }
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
                val nextEnabled = !ShowcaseEngine.isAutoPasteEnabled(this@PokeScaleOverlayService)
                PokeScalePasteAccessibilityService.setAutoPastePreference(
                    this@PokeScaleOverlayService,
                    nextEnabled
                )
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
        root.addView(formOverrideBtn)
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
        btnFormOverride = formOverrideBtn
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
        val active = ShowcaseEngine.isAutoPasteEnabled(this)
        PokeScalePasteAccessibilityService.autoPasteEnabled = active
        btn.text = when {
            !a11yReady -> "Auto-Paste (Enable A11y)"
            active -> "Auto-Paste: ON (1×)"
            else -> "Auto-Paste: OFF"
        }
        btn.setTextColor(if (active && a11yReady) Color.parseColor("#ECFDF5") else Color.parseColor("#CBD5E1"))
        btn.background = GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            setColor(if (active && a11yReady) Color.parseColor("#059669") else Color.parseColor("#1E293B"))
        }
    }

    private fun refreshFormOverrideButton(speciesName: String) {
        val btn = btnFormOverride ?: return
        val variants = ShowcaseEngine.getFormVariants(speciesCatalog, speciesName)
        if (variants.size <= 1) {
            btn.visibility = View.GONE
            return
        }
        val currentLabel = ShowcaseEngine.formatFormChipLabel(speciesName)
        val curIdx = variants.indexOfFirst { it.name.equals(speciesName, ignoreCase = true) }
        val nextLabel = ShowcaseEngine.formatFormChipLabel(
            variants[(if (curIdx >= 0) curIdx + 1 else 0) % variants.size].name
        )
        btn.text = "Form: $currentLabel ↻ (Tap → $nextLabel)"
        btn.visibility = View.VISIBLE
    }

    private fun updateFloatingHudUi(scan: ActivePokemonScan) {
        tvHeaderBadge?.text = "PokeScale · ${scan.stepBadge}"
        refreshFormOverrideButton(scan.speciesName)
        if (scan.heightM <= 0.0 || scan.nickname.isBlank()) {
            tvNickname?.text = "Close Appraisal"
            tvScore?.text = "IVs ${scan.ivAttack}/${scan.ivDefense}/${scan.ivHp}"
            val weightPart = if (scan.weightKg > 0.0) {
                String.format(Locale.US, " · %.2fkg", scan.weightKg)
            } else {
                ""
            }
            tvMeta?.text = "${scan.speciesName}$weightPart · Close for Height"
            refreshAutoPasteButtonStyle()
            return
        }

        tvNickname?.text = scan.nickname
        tvScore?.text = "${scan.score.totalScore} pts"
        val ivTag = if (scan.ivLinked) {
            "IVs ${scan.ivAttack}/${scan.ivDefense}/${scan.ivHp}"
        } else {
            "Est IVs"
        }
        tvMeta?.text = String.format(
            Locale.US,
            "%s (%s) · %.2fm · %.2fkg · %s",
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
            .setContentText("Single-app Pokémon GO scan · Auto-copy & Auto-paste ready")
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
        synchronized(readerLock) {
            try {
                virtualDisplay?.release()
            } catch (_: Exception) {
            }
            virtualDisplay = null
            try {
                imageReader?.close()
            } catch (_: Exception) {
            }
            imageReader = null
            activeCaptureWidth = 0
            activeCaptureHeight = 0
        }
        try {
            mediaProjection?.stop()
        } catch (_: Exception) {
        }
        mediaProjection = null
    }

    override fun onDestroy() {
        if (activeService === this) {
            activeService = null
        }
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
