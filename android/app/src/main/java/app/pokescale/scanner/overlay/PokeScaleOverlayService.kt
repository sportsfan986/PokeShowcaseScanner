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
import android.media.AudioAttributes
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import app.pokescale.scanner.MainActivity
import app.pokescale.scanner.engine.ActivePokemonScan
import app.pokescale.scanner.engine.AppraisalBarScanner
import app.pokescale.scanner.engine.NamingPreferences
import app.pokescale.scanner.engine.OcrLineBox
import app.pokescale.scanner.engine.PokemonGender
import app.pokescale.scanner.engine.PokemonSpeciesEntry
import app.pokescale.scanner.engine.PvpRankingEngine
import app.pokescale.scanner.engine.ShowcaseEngine
import app.pokescale.scanner.engine.TwoStepScanLinker
import app.pokescale.scanner.pvp.PvpCandidateStore
import app.pokescale.scanner.sync.GoogleDrivePvpSync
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
import kotlin.math.roundToInt

data class OverlayHudPreferences(
    val opacityPercent: Int = 85,
    val autoCollapseOnCopy: Boolean = false,
    val hapticOnLockOrCopy: Boolean = true,
    val savedX: Int? = null,
    val savedY: Int? = null
)

/**
 * CalcyIV / PokéGenie-style Real-Time Screen Scanner & Floating HUD Service.
 *
 * Engineered for Android 14+ Single-App MediaProjection ("Share one app" -> Pokémon GO):
 * - No HUD masking is applied because single-app capture records ONLY Pokémon GO's window buffer.
 * - Dynamically adapts `VirtualDisplay` + `ImageReader` on `onCapturedContentResize` so single-app
 *   frames have zero letterboxing or aspect-ratio distortion.
 * - Runs 100% offline on-device OCR (Google ML Kit Latin) + label-anchored pixel IV bar scanning (`0-15`).
 * - Links Step 1 (Summary) + Step 2 (Appraisal) in real time and copies computed nicknames to the system clipboard.
 */
class PokeScaleOverlayService : Service() {

    companion object {
        const val ACTION_START = "app.pokescale.scanner.action.START_OVERLAY"
        const val ACTION_STOP = "app.pokescale.scanner.action.STOP_OVERLAY"
        const val ACTION_TOGGLE = "app.pokescale.scanner.action.TOGGLE_OVERLAY"
        const val ACTION_REFRESH_PREFS = "app.pokescale.scanner.action.REFRESH_PREFS"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        private const val CHANNEL_ID = "pokescale_realtime_overlay"
        private const val NOTIFICATION_ID = 4108
        private const val HUD_PREFS_NAME = "pokescale_overlay_hud_prefs"
        private const val KEY_HUD_OPACITY = "hud_opacity_pct"
        private const val KEY_HUD_AUTO_COLLAPSE = "hud_auto_collapse_on_copy"
        private const val KEY_HUD_HAPTIC = "hud_haptic_on_lock_copy"
        private const val KEY_HUD_SAVED_X = "hud_saved_x"
        private const val KEY_HUD_SAVED_Y = "hud_saved_y"

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        private var activeService: PokeScaleOverlayService? = null

        fun stopRunningOverlay(context: Context) {
            isRunning = false
            activeService?.let { svc ->
                svc.mainHandler.post { svc.stopSelf() }
            }
            try {
                val appCtx = context.applicationContext
                appCtx.stopService(Intent(appCtx, PokeScaleOverlayService::class.java))
            } catch (_: Exception) {
            }
        }

        @Suppress("DEPRECATION")
        fun performHapticTick(context: Context, fallbackView: View? = null): Boolean {
            val vibrator = try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
                } else {
                    context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                }
            } catch (_: Exception) {
                null
            }

            if (vibrator != null && vibrator.hasVibrator()) {
                try {
                    val effect = VibrationEffect.createOneShot(28L, VibrationEffect.DEFAULT_AMPLITUDE)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        val attrs = VibrationAttributes.Builder()
                            .setUsage(VibrationAttributes.USAGE_MEDIA)
                            .build()
                        vibrator.vibrate(effect, attrs)
                    } else {
                        val attrs = AudioAttributes.Builder()
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .build()
                        vibrator.vibrate(effect, attrs)
                    }
                    return true
                } catch (_: Exception) {
                }
            }

            return fallbackView?.performHapticFeedback(
                HapticFeedbackConstants.CONTEXT_CLICK,
                HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING
            ) == true
        }

        fun loadHudPrefs(context: Context): OverlayHudPreferences {
            val sp = context.getSharedPreferences(HUD_PREFS_NAME, Context.MODE_PRIVATE)
            val opacity = sp.getInt(KEY_HUD_OPACITY, 85).coerceIn(50, 95)
            val autoCollapse = sp.getBoolean(KEY_HUD_AUTO_COLLAPSE, false)
            val haptic = sp.getBoolean(KEY_HUD_HAPTIC, true)
            val savedX = if (sp.contains(KEY_HUD_SAVED_X)) sp.getInt(KEY_HUD_SAVED_X, 0) else null
            val savedY = if (sp.contains(KEY_HUD_SAVED_Y)) sp.getInt(KEY_HUD_SAVED_Y, 0) else null
            return OverlayHudPreferences(
                opacityPercent = opacity,
                autoCollapseOnCopy = autoCollapse,
                hapticOnLockOrCopy = haptic,
                savedX = savedX,
                savedY = savedY
            )
        }

        fun saveHudPrefs(context: Context, prefs: OverlayHudPreferences) {
            context.getSharedPreferences(HUD_PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putInt(KEY_HUD_OPACITY, prefs.opacityPercent.coerceIn(50, 95))
                .putBoolean(KEY_HUD_AUTO_COLLAPSE, prefs.autoCollapseOnCopy)
                .putBoolean(KEY_HUD_HAPTIC, prefs.hapticOnLockOrCopy)
                .apply()
        }

        fun saveHudPosition(context: Context, x: Int, y: Int) {
            context.getSharedPreferences(HUD_PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putInt(KEY_HUD_SAVED_X, x)
                .putInt(KEY_HUD_SAVED_Y, y)
                .apply()
        }

        fun resetHudPosition(context: Context) {
            context.getSharedPreferences(HUD_PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_HUD_SAVED_X)
                .remove(KEY_HUD_SAVED_Y)
                .apply()
            val svc = activeService ?: return
            svc.mainHandler.post {
                svc.hudPrefs = loadHudPrefs(svc)
                svc.clampAndApplyOverlayPosition(svc.dp(4), svc.dp(52))
            }
        }

        fun refreshOverlayPrefsOnMainThread() {
            val svc = activeService ?: return
            svc.mainHandler.post {
                svc.forceNextScan = true
                val prefs = ShowcaseEngine.loadNamingPreferences(svc)
                svc.includeXxlComboInPvp = prefs.pvpDefaultXxlCombo
                svc.includeXxsComboInPvp = prefs.pvpDefaultXxsCombo
                svc.hudPrefs = loadHudPrefs(svc)
                svc.applyHudOpacity()
                svc.currentActiveScan?.let { svc.updateFloatingHudUi(it) }
            }
        }
    }

    private sealed class SelectedHudOption {
        object DefaultSize : SelectedHudOption()
        data class PvpStage(
            val stageSpeciesName: String,
            val league: String,
            val asPurified: Boolean = false
        ) : SelectedHudOption()
        object IvsOnly : SelectedHudOption()
        object PurifiedIvsOnly : SelectedHudOption()
        object XlSize : SelectedHudOption()
    }

    private data class VisionScanOutput(
        val fullText: String,
        val lines: List<OcrLineBox>
    )

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var scanLoopJob: Job? = null

    private var windowManager: WindowManager? = null
    private var overlayRoot: LinearLayout? = null
    private var overlayRootBg: GradientDrawable? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var hudPrefs: OverlayHudPreferences = OverlayHudPreferences()
    private var isHudMinimized: Boolean = false

    private var topRowView: LinearLayout? = null
    private var expandedBodyContainer: LinearLayout? = null
    private var miniPillRow: LinearLayout? = null
    private var tvMiniNickname: TextView? = null
    private var tvMiniScore: TextView? = null
    private var btnMiniCopy: TextView? = null

    private var tvHeaderBadge: TextView? = null
    private var btnStatsToggle: TextView? = null
    private var tvNickname: TextView? = null
    private var tvScore: TextView? = null
    private var tvMeta: TextView? = null
    private var btnFormOverride: TextView? = null
    private var pvpThreeColumnRow: LinearLayout? = null
    private var pvpGreatColumn: LinearLayout? = null
    private var pvpUltraColumn: LinearLayout? = null
    private var pvpIvColumn: LinearLayout? = null
    private var pvpDrawerContainer: LinearLayout? = null
    private var btnToggleDualMove: TextView? = null
    private var btnToggleLegacyMove: TextView? = null
    private var btnToggleXxlCombo: TextView? = null
    private var btnToggleShadow: TextView? = null
    private var btnTogglePurified: TextView? = null
    private var btnToggleLucky: TextView? = null
    private var btnToggleGender: TextView? = null
    private var pvpStatsRowsContainer: LinearLayout? = null
    private var tvPvpSkippedNote: TextView? = null
    private var btnCopyNow: TextView? = null

    private var currentActiveScan: ActivePokemonScan? = null
    private var isStatsDrawerExpanded: Boolean = false
    private var manualDualMovedOverride: Boolean? = null
    private var manualLegacyMoveOverride: Boolean? = null
    private var manualShadowOverride: Boolean? = null
    private var manualPurifiedOverride: Boolean? = null
    private var manualLuckyOverride: Boolean? = null
    private var manualGenderOverride: PokemonGender? = null
    private var includeXxlComboInPvp: Boolean = true
    private var includeXxsComboInPvp: Boolean = true
    private var selectedHudOption: SelectedHudOption = SelectedHudOption.DefaultSize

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

    private var activeDisplayedNickname: String = ""
    private var lastAutoCopiedDefaultNickname: String = ""
    private var lastAnalyzedSignature: IntArray? = null
    private var lastAnalyzedAtMs: Long = 0L
    private var lastHapticAtMs: Long = 0L
    private var wasIvBarsVisibleLastFrame: Boolean = false

    @Volatile
    private var hudLeftPx: Int = -1
    @Volatile
    private var hudTopPx: Int = -1
    @Volatile
    private var hudRightPx: Int = -1
    @Volatile
    private var hudBottomPx: Int = -1

    override fun onCreate() {
        super.onCreate()
        activeService = this
        speciesCatalog = ShowcaseEngine.loadSpeciesCatalog(this)
        val initialNaming = ShowcaseEngine.loadNamingPreferences(this)
        includeXxlComboInPvp = initialNaming.pvpDefaultXxlCombo
        includeXxsComboInPvp = initialNaming.pvpDefaultXxsCombo
        hudPrefs = loadHudPrefs(this)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_REFRESH_PREFS) {
            forceNextScan = true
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
                        val filteredVision = filterOwnHudLines(vision, frameBitmap.width, frameBitmap.height)
                        val ivBars = AppraisalBarScanner.analyze(frameBitmap, filteredVision.lines)
                        val detectedGender = AppraisalBarScanner.detectGenderIcon(frameBitmap)
                        val heightTealPill = if (!ivBars.detected) {
                            AppraisalBarScanner.detectHeightTealSizePill(frameBitmap, filteredVision.lines)
                        } else {
                            false
                        }
                        val ivStateTransitioned = ivBars.detected != wasIvBarsVisibleLastFrame
                        val newlyClosedIvBars = !ivBars.detected && wasIvBarsVisibleLastFrame
                        wasIvBarsVisibleLastFrame = ivBars.detected

                        if (filteredVision.fullText.isBlank() && !ivBars.detected) {
                            return@withContext null
                        }

                        val parsed = ShowcaseEngine.parsePokemonScreenshotText(
                            rawText = filteredVision.fullText,
                            catalog = speciesCatalog,
                            appraisal = ivBars,
                            ocrLines = filteredVision.lines,
                            frameWidth = frameBitmap.width,
                            frameHeight = frameBitmap.height,
                            detectedGender = detectedGender,
                            heightTealPillDetected = heightTealPill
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
                    selectedHudOption = SelectedHudOption.DefaultSize
                    activeDisplayedNickname = ""
                    lastAutoCopiedDefaultNickname = ""
                    manualDualMovedOverride = null
                    manualLegacyMoveOverride = null
                    manualShadowOverride = null
                    manualPurifiedOverride = null
                    manualLuckyOverride = null
                    manualGenderOverride = null
                    val resetNaming = ShowcaseEngine.loadNamingPreferences(this@PokeScaleOverlayService)
                    includeXxlComboInPvp = resetNaming.pvpDefaultXxlCombo
                    includeXxsComboInPvp = resetNaming.pvpDefaultXxsCombo
                    if (resolvedScan == null) {
                        // New weight caught mid-swipe before height settled: clear stale HUD & rescan immediately
                        currentActiveScan = null
                        lastAnalyzedSignature = null
                        forceNextScan = true
                        tvHeaderBadge?.text = "PokeScale · Fresh Scan…"
                        tvNickname?.text = "Scanning…"
                        tvScore?.text = "—"
                        tvMeta?.text = "New weight detected · Reading fresh stats…"
                        btnFormOverride?.visibility = View.GONE
                        pvpThreeColumnRow?.visibility = View.GONE
                        pvpDrawerContainer?.visibility = View.GONE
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

    /**
     * In full-screen MediaProjection captures, ML Kit reads text inside PokeScale's own floating
     * HUD ("WimpodC13", "XL Size", "IVs Only"). If any line inside our HUD's live screen rect matches
     * `isPokeScaleHudNoiseLine`, strip every OCR line whose center lies inside that padded rect;
     * otherwise (e.g. Single-App Screen Share where overlay is excluded) leave all lines untouched.
     */
    private fun filterOwnHudLines(
        vision: VisionScanOutput,
        bitmapWidth: Int,
        bitmapHeight: Int
    ): VisionScanOutput {
        val left = hudLeftPx
        val top = hudTopPx
        val right = hudRightPx
        val bottom = hudBottomPx
        if (left < 0 || top < 0 || right <= left || bottom <= top || vision.lines.isEmpty()) {
            return vision
        }
        val metrics = resources.displayMetrics
        val screenW = metrics.widthPixels
        val screenH = metrics.heightPixels
        if (screenW <= 0 || screenH <= 0) return vision

        val scaleX = bitmapWidth.toFloat() / screenW.toFloat()
        val scaleY = bitmapHeight.toFloat() / screenH.toFloat()
        val padPx = 6f
        val rectL = left * scaleX - padPx
        val rectT = top * scaleY - padPx
        val rectR = right * scaleX + padPx
        val rectB = bottom * scaleY + padPx

        val insideLines = vision.lines.filter { line ->
            line.centerX in rectL..rectR && line.centerY in rectT..rectB
        }
        if (insideLines.none { ShowcaseEngine.isPokeScaleHudNoiseLine(it.text) }) {
            return vision
        }

        val kept = vision.lines.filterNot { line ->
            line.centerX in rectL..rectR && line.centerY in rectT..rectB
        }
        return VisionScanOutput(
            fullText = kept.joinToString("\n") { it.text },
            lines = kept
        )
    }

    private fun findMatchedSpeciesForScan(scan: ActivePokemonScan): PokemonSpeciesEntry? =
        speciesCatalog.firstOrNull { it.name.equals(scan.speciesName, ignoreCase = true) }
            ?: speciesCatalog.firstOrNull {
                it.baseSpeciesName.equals(scan.speciesName.substringBefore(" (").trim(), ignoreCase = true)
            }

    private fun isAppraisalOnlyPvpReady(scan: ActivePokemonScan, matchedSp: PokemonSpeciesEntry?): Boolean =
        scan.heightM <= 0.0 &&
            scan.ivsDetected &&
            scan.cp != null &&
            scan.cp >= 10 &&
            matchedSp != null

    private fun formatDefaultSizeNickname(
        scan: ActivePokemonScan,
        namingPrefs: NamingPreferences
    ): String {
        if (scan.heightM <= 0.0) return ""
        return ShowcaseEngine.formatShowcaseNickname(
            speciesName = scan.speciesName,
            sizeClass = scan.sizeClass,
            totalScore = scan.score.totalScore,
            config = namingPrefs,
            ivAttack = scan.ivAttack,
            ivDefense = scan.ivDefense,
            ivHp = scan.ivHp,
            includeHexIvs = scan.ivLinked,
            dualMoved = effectiveDualMoved(scan),
            legacyMove = effectiveLegacyMove(scan),
            isShadow = effectiveShadow(scan),
            isPurified = effectivePurified(scan)
        )
    }

    private fun resolveActiveNicknameForScan(scan: ActivePokemonScan): String {
        val matchedSp = findMatchedSpeciesForScan(scan)
        val hasSummaryHeight = scan.heightM > 0.0
        val canShowAppraisalPvp = isAppraisalOnlyPvpReady(scan, matchedSp)
        if (!hasSummaryHeight && !canShowAppraisalPvp) return ""

        val namingPrefs = ShowcaseEngine.loadNamingPreferences(this)
        if (selectedHudOption is SelectedHudOption.XlSize &&
            (!hasSummaryHeight || !scan.sizeClass.equals("XL", ignoreCase = true))
        ) {
            selectedHudOption = SelectedHudOption.DefaultSize
        }

        val includeIvs = scan.ivLinked || scan.ivsDetected
        val effShadow = effectiveShadow(scan)
        val effPurified = effectivePurified(scan)
        return when (val opt = selectedHudOption) {
            is SelectedHudOption.DefaultSize -> {
                if (hasSummaryHeight) {
                    formatDefaultSizeNickname(scan, namingPrefs)
                } else {
                    ShowcaseEngine.formatShowcaseNickname(
                        speciesName = scan.speciesName,
                        sizeClass = scan.sizeClass,
                        totalScore = 0,
                        config = namingPrefs,
                        ivAttack = scan.ivAttack,
                        ivDefense = scan.ivDefense,
                        ivHp = scan.ivHp,
                        includeHexIvs = includeIvs,
                        ivsOnly = true,
                        dualMoved = effectiveDualMoved(scan),
                        legacyMove = effectiveLegacyMove(scan),
                        isShadow = effShadow,
                        isPurified = effPurified
                    )
                }
            }
            is SelectedHudOption.IvsOnly -> ShowcaseEngine.formatShowcaseNickname(
                speciesName = scan.speciesName,
                sizeClass = scan.sizeClass,
                totalScore = scan.score.totalScore,
                config = namingPrefs,
                ivAttack = scan.ivAttack,
                ivDefense = scan.ivDefense,
                ivHp = scan.ivHp,
                includeHexIvs = includeIvs,
                ivsOnly = true,
                dualMoved = effectiveDualMoved(scan),
                legacyMove = effectiveLegacyMove(scan),
                isShadow = effShadow,
                isPurified = effPurified
            )
            is SelectedHudOption.PurifiedIvsOnly -> {
                val (pAtk, pDef, pHp) = PvpRankingEngine.computePurifiedIvs(scan.ivAttack, scan.ivDefense, scan.ivHp)
                ShowcaseEngine.formatShowcaseNickname(
                    speciesName = scan.speciesName,
                    sizeClass = scan.sizeClass,
                    totalScore = scan.score.totalScore,
                    config = namingPrefs,
                    ivAttack = pAtk,
                    ivDefense = pDef,
                    ivHp = pHp,
                    includeHexIvs = includeIvs,
                    ivsOnly = true,
                    dualMoved = effectiveDualMoved(scan),
                    legacyMove = effectiveLegacyMove(scan),
                    isShadow = false,
                    isPurified = true
                )
            }
            is SelectedHudOption.XlSize -> ShowcaseEngine.formatShowcaseNickname(
                speciesName = scan.speciesName,
                sizeClass = "XL",
                totalScore = scan.score.totalScore,
                config = namingPrefs,
                ivAttack = scan.ivAttack,
                ivDefense = scan.ivDefense,
                ivHp = scan.ivHp,
                includeHexIvs = includeIvs,
                forceIncludeSize = true,
                dualMoved = effectiveDualMoved(scan),
                legacyMove = effectiveLegacyMove(scan),
                isShadow = effShadow,
                isPurified = effPurified
            )
            is SelectedHudOption.PvpStage -> {
                if (matchedSp == null) {
                    formatDefaultSizeNickname(scan, namingPrefs)
                } else {
                    val effGender = effectiveGender(scan, matchedSp)
                    val eval = if (opt.asPurified && effShadow) {
                        PvpRankingEngine.evaluatePurifiedPvpStages(
                            species = matchedSp,
                            shadowIvAttack = scan.ivAttack,
                            shadowIvDefense = scan.ivDefense,
                            shadowIvHp = scan.ivHp,
                            catalog = speciesCatalog,
                            observedShadowCp = scan.cp,
                            gender = effGender
                        ).evaluation
                    } else {
                        PvpRankingEngine.evaluatePvpStages(
                            species = matchedSp,
                            ivAttack = scan.ivAttack,
                            ivDefense = scan.ivDefense,
                            ivHp = scan.ivHp,
                            catalog = speciesCatalog,
                            observedCp = scan.cp,
                            gender = effGender
                        )
                    }
                    val targetStage = eval.stages.firstOrNull {
                        it.species.name.equals(opt.stageSpeciesName, ignoreCase = true)
                    }
                    val targetEntry = targetStage?.leagues?.firstOrNull {
                        it.league.equals(opt.league, ignoreCase = true)
                    }
                    if (targetStage != null && targetEntry != null) {
                        val (comboScore, comboSymbol, comboDigits) = resolvePvpSizeCombo(
                            scan = scan,
                            namingPrefs = namingPrefs,
                            hasSummaryHeight = hasSummaryHeight
                        )
                        PvpRankingEngine.formatPvpNickname(
                            speciesName = targetStage.species.name,
                            league = targetEntry.league,
                            rank = targetEntry.rank,
                            dualMoved = effectiveDualMoved(scan),
                            legacyMove = effectiveLegacyMove(scan),
                            isShadow = if (opt.asPurified) false else effShadow,
                            isPurified = if (opt.asPurified) true else effPurified,
                            shadowPrefix = namingPrefs.pvpShadowPrefix,
                            purifiedPrefix = namingPrefs.pvpPurifiedPrefix,
                            xxlScore = comboScore,
                            xxlSymbol = comboSymbol,
                            scoreDigits = comboDigits,
                            maxLength = namingPrefs.maxLength,
                            greatPrefix = namingPrefs.pvpGreatPrefix,
                            ultraPrefix = namingPrefs.pvpUltraPrefix,
                            dualMoveSymbol = namingPrefs.pvpDualMoveSymbol,
                            legacyMoveSymbol = namingPrefs.pvpLegacyMoveSymbol,
                            rankDigits = namingPrefs.pvpRankDigits
                        )
                    } else {
                        activeDisplayedNickname.ifBlank { formatDefaultSizeNickname(scan, namingPrefs) }
                    }
                }
            }
        }
    }

    private fun onPokemonScanned(scan: ActivePokemonScan) {
        val previousScan = currentActiveScan
        val previousDisplayedNick = activeDisplayedNickname

        // If user swiped to a different Pokémon while staying on Appraisal-only (no weight change yet),
        // clear any stale manual selection from the prior Pokémon.
        if (scan.heightM <= 0.0 && previousScan != null) {
            val prevBase = previousScan.speciesName.substringBefore(" (").trim()
            val curBase = scan.speciesName.substringBefore(" (").trim()
            val speciesSwitched = prevBase.isNotEmpty() && curBase.isNotEmpty() && !prevBase.equals(curBase, ignoreCase = true)
            val cpSwitched = previousScan.cp != null && scan.cp != null && previousScan.cp != scan.cp
            if (speciesSwitched || cpSwitched) {
                selectedHudOption = SelectedHudOption.DefaultSize
                activeDisplayedNickname = ""
                lastAutoCopiedDefaultNickname = ""
            }
        }

        currentActiveScan = scan
        updateFloatingHudUi(scan)

        val switchedPokemon = previousScan != null && (
            !previousScan.speciesName.substringBefore(" (").trim()
                .equals(scan.speciesName.substringBefore(" (").trim(), ignoreCase = true) ||
                (previousScan.cp != null && scan.cp != null && previousScan.cp != scan.cp) ||
                (previousScan.weightKg > 0.0 && scan.weightKg > 0.0 && abs(previousScan.weightKg - scan.weightKg) > 0.005)
            )
        val hasIvsNow = scan.ivLinked || scan.ivsDetected
        val hadIvsBefore = previousScan?.ivLinked == true || previousScan?.ivsDetected == true
        val ivTripleChanged = hasIvsNow && previousScan != null && (
            scan.ivAttack != previousScan.ivAttack ||
                scan.ivDefense != previousScan.ivDefense ||
                scan.ivHp != previousScan.ivHp
            )
        val newlyLockedIvs = hasIvsNow && (!hadIvsBefore || switchedPokemon || ivTripleChanged)
        var copiedNow = false

        val resolvedNick = resolveActiveNicknameForScan(scan)
        if (scan.heightM > 0.0) {
            if (selectedHudOption is SelectedHudOption.DefaultSize) {
                // Only auto-copy default nickname when NO manual option is locked
                if (resolvedNick.isNotBlank() && resolvedNick != lastAutoCopiedDefaultNickname) {
                    lastAutoCopiedDefaultNickname = resolvedNick
                    activeDisplayedNickname = resolvedNick
                    writeClipboardPlainText(resolvedNick)
                    copiedNow = true
                }
            } else {
                // Manual option (PvP / IVs Only / XL Size) is locked: NEVER revert to default size nickname!
                // Only update clipboard if the locked option's own string refined (e.g. Appraisal IVs just linked).
                if (resolvedNick.isNotBlank() && resolvedNick != previousDisplayedNick) {
                    activeDisplayedNickname = resolvedNick
                    writeClipboardPlainText(resolvedNick)
                    copiedNow = true
                }
            }
        }

        if (newlyLockedIvs || copiedNow) {
            triggerHapticTickIfEnabled()
        }
    }

    private fun triggerHapticTickIfEnabled() {
        if (!hudPrefs.hapticOnLockOrCopy) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastHapticAtMs < 150L) return
        lastHapticAtMs = now
        performHapticTick(this, overlayRoot)
    }

    private fun writeClipboardPlainText(text: String) {
        if (text.isBlank()) return
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("PokeScale Nickname", text))
    }

    private fun selectManualOptionAndCopy(option: SelectedHudOption, formatted: String) {
        if (formatted.isBlank()) return
        selectedHudOption = option
        if (option is SelectedHudOption.DefaultSize) {
            lastAutoCopiedDefaultNickname = formatted
        }
        activeDisplayedNickname = formatted
        tvNickname?.text = formatted
        tvMiniNickname?.text = formatted
        writeClipboardPlainText(formatted)
        triggerHapticTickIfEnabled()

        val scan = currentActiveScan
        var logFeedbackBadge: String? = null
        if (scan != null && (scan.heightM > 0.0 || (scan.ivsDetected && scan.cp != null && scan.cp >= 10))) {
            val namingPrefs = ShowcaseEngine.loadNamingPreferences(this)
            when (option) {
                is SelectedHudOption.PvpStage -> {
                    val matchedSp = findMatchedSpeciesForScan(scan)
                    if (matchedSp != null) {
                        val effShadow = effectiveShadow(scan)
                        val effGender = effectiveGender(scan, matchedSp)
                        val asPur = option.asPurified && effShadow
                        val purEval = if (asPur) {
                            PvpRankingEngine.evaluatePurifiedPvpStages(
                                species = matchedSp,
                                shadowIvAttack = scan.ivAttack,
                                shadowIvDefense = scan.ivDefense,
                                shadowIvHp = scan.ivHp,
                                catalog = speciesCatalog,
                                observedShadowCp = scan.cp,
                                gender = effGender
                            )
                        } else {
                            null
                        }
                        val eval = purEval?.evaluation ?: PvpRankingEngine.evaluatePvpStages(
                            species = matchedSp,
                            ivAttack = scan.ivAttack,
                            ivDefense = scan.ivDefense,
                            ivHp = scan.ivHp,
                            catalog = speciesCatalog,
                            observedCp = scan.cp,
                            gender = effGender
                        )
                        val stage = eval.stages.firstOrNull { it.species.name.equals(option.stageSpeciesName, ignoreCase = true) }
                        val entry = stage?.leagues?.firstOrNull { it.league.equals(option.league, ignoreCase = true) }
                        if (stage != null && entry != null) {
                            val scanForLog = if (purEval != null) {
                                scan.copy(
                                    cp = purEval.purifiedCurrentCp,
                                    ivAttack = purEval.purifiedAtk,
                                    ivDefense = purEval.purifiedDef,
                                    ivHp = purEval.purifiedHp,
                                    isShadow = false,
                                    isPurified = true
                                )
                            } else {
                                scan
                            }
                            val record = PvpCandidateStore.buildFromPvpLeagueTap(
                                scan = scanForLog,
                                targetStageSpecies = stage.species,
                                leagueEntry = entry,
                                pvpNickname = formatted,
                                dualMoved = effectiveDualMoved(scan),
                                legacyMove = effectiveLegacyMove(scan),
                                isShadow = if (asPur) false else effShadow,
                                isPurified = if (asPur) true else effectivePurified(scan),
                                isLucky = effectiveLucky(scan),
                                catalog = speciesCatalog,
                                namingPrefs = namingPrefs,
                                sourceDevice = "android-overlay"
                            )
                            if (record != null) {
                                PvpCandidateStore.upsert(this, record)
                                GoogleDrivePvpSync.scheduleSync(this)
                                logFeedbackBadge = "Logged ${record.league}L #${record.rank} ✓"
                            }
                        }
                    }
                }
                is SelectedHudOption.PurifiedIvsOnly -> {
                    val matchedSp = findMatchedSpeciesForScan(scan)
                    if (matchedSp != null && effectiveShadow(scan)) {
                        val purEval = PvpRankingEngine.evaluatePurifiedPvpStages(
                            species = matchedSp,
                            shadowIvAttack = scan.ivAttack,
                            shadowIvDefense = scan.ivDefense,
                            shadowIvHp = scan.ivHp,
                            catalog = speciesCatalog,
                            observedShadowCp = scan.cp,
                            gender = effectiveGender(scan, matchedSp)
                        )
                        if (PvpCandidateStore.isMasterLeagueEligibleIv(purEval.purifiedAtk, purEval.purifiedDef, purEval.purifiedHp)) {
                            val purScan = scan.copy(
                                cp = purEval.purifiedCurrentCp,
                                ivAttack = purEval.purifiedAtk,
                                ivDefense = purEval.purifiedDef,
                                ivHp = purEval.purifiedHp,
                                isShadow = false,
                                isPurified = true
                            )
                            val record = PvpCandidateStore.buildFromIvsOnlyTap(
                                scan = purScan,
                                ivsOnlyNickname = formatted,
                                dualMoved = effectiveDualMoved(scan),
                                legacyMove = effectiveLegacyMove(scan),
                                isShadow = false,
                                isPurified = true,
                                isLucky = effectiveLucky(scan),
                                catalog = speciesCatalog,
                                namingPrefs = namingPrefs,
                                sourceDevice = "android-overlay"
                            )
                            if (record != null) {
                                PvpCandidateStore.upsert(this, record)
                                GoogleDrivePvpSync.scheduleSync(this)
                                logFeedbackBadge = "Logged Pur ML #${record.rank} ✓"
                            }
                        }
                    }
                }
                is SelectedHudOption.IvsOnly -> {
                    if (PvpCandidateStore.isMasterLeagueEligibleIv(scan.ivAttack, scan.ivDefense, scan.ivHp)) {
                        val record = PvpCandidateStore.buildFromIvsOnlyTap(
                            scan = scan,
                            ivsOnlyNickname = formatted,
                            dualMoved = effectiveDualMoved(scan),
                            legacyMove = effectiveLegacyMove(scan),
                            isShadow = effectiveShadow(scan),
                            isPurified = effectivePurified(scan),
                            isLucky = effectiveLucky(scan),
                            catalog = speciesCatalog,
                            namingPrefs = namingPrefs,
                            sourceDevice = "android-overlay"
                        )
                        if (record != null) {
                            PvpCandidateStore.upsert(this, record)
                            GoogleDrivePvpSync.scheduleSync(this)
                            logFeedbackBadge = "Logged ML #${record.rank} ✓"
                        }
                    }
                }
                is SelectedHudOption.DefaultSize,
                is SelectedHudOption.XlSize -> {
                    // Showcase-only selections never log to PvP Candidate Store
                }
            }
        }

        scan?.let { updateFloatingHudUi(it) }
        if (logFeedbackBadge != null) {
            tvHeaderBadge?.text = "PokeScale · $logFeedbackBadge"
        }
        if (hudPrefs.autoCollapseOnCopy) {
            setHudMinimized(true)
        }
    }

    private fun buildGripBadge(marginEndDp: Int = 6): TextView =
        TextView(this).apply {
            text = "⋮⋮"
            setTextColor(Color.parseColor("#7DD3FC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(6), dp(2), dp(6), dp(2))
            background = GradientDrawable().apply {
                cornerRadius = dp(6).toFloat()
                setColor(Color.parseColor("#2E38BDF8"))
                setStroke(dp(1), Color.parseColor("#7738BDF8"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dp(marginEndDp)
            }
        }

    private fun copyActiveNicknameWithFeedback(triggerButton: TextView, defaultLabel: String, flashLabel: (String) -> String) {
        val nick = activeDisplayedNickname.ifBlank { currentActiveScan?.nickname.orEmpty() }
        if (nick.isNotBlank()) {
            writeClipboardPlainText(nick)
            triggerHapticTickIfEnabled()
            triggerButton.text = flashLabel(nick)
            if (hudPrefs.autoCollapseOnCopy) {
                setHudMinimized(true)
            }
        } else {
            triggerButton.text = "Scan First"
        }
        mainHandler.postDelayed({ triggerButton.text = defaultLabel }, 1200L)
    }

    private fun ensureFloatingHudAttached() {
        if (overlayRoot != null) return
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        windowManager = wm
        hudPrefs = loadHudPrefs(this)
        isHudMinimized = false

        val hudWidthPx = minOf(
            dp(376),
            (resources.displayMetrics.widthPixels - dp(8)).coerceAtLeast(dp(328))
        )
        val params = WindowManager.LayoutParams(
            hudWidthPx,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = hudPrefs.savedX ?: dp(4)
            y = hudPrefs.savedY ?: dp(52)
        }

        val rootBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(16).toFloat()
            setStroke(dp(1), Color.parseColor("#6638BDF8"))
        }
        val root = DraggableOverlayLayout(
            context = this,
            params = params,
            onPositionChanged = { nextX, nextY -> clampAndApplyOverlayPosition(nextX, nextY) },
            onDragFinished = { finalX, finalY -> saveHudPosition(this@PokeScaleOverlayService, finalX, finalY) }
        ).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(9), dp(8), dp(9), dp(8))
            background = rootBg
        }

        // Top Row: Visible ⋮⋮ Grip + Link Status + Stats Drawer Toggle + Minimize (—) + Close (✕)
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val headerGrip = buildGripBadge(marginEndDp = 6)
        val headerLabel = TextView(this).apply {
            text = "PokeScale · Scroll Pokémon GO"
            setTextColor(Color.parseColor("#38BDF8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val statsToggleBtn = TextView(this).apply {
            text = "Stats ▾"
            setTextColor(Color.parseColor("#E2E8F0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(Color.parseColor("#991E293B"))
                setStroke(dp(1), Color.parseColor("#66475569"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dp(5)
            }
            setOnClickListener {
                isStatsDrawerExpanded = !isStatsDrawerExpanded
                text = if (isStatsDrawerExpanded) "Stats ▴" else "Stats ▾"
                pvpDrawerContainer?.visibility =
                    if (isStatsDrawerExpanded && currentActiveScan != null) View.VISIBLE else View.GONE
            }
        }
        val minimizeBtn = TextView(this).apply {
            text = "—"
            setTextColor(Color.parseColor("#7DD3FC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(7), dp(2), dp(7), dp(2))
            background = GradientDrawable().apply {
                cornerRadius = dp(6).toFloat()
                setColor(Color.parseColor("#2E38BDF8"))
                setStroke(dp(1), Color.parseColor("#6638BDF8"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dp(5)
            }
            setOnClickListener { setHudMinimized(true) }
        }
        val closeBtn = TextView(this).apply {
            text = "✕"
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(6), dp(2), dp(4), dp(2))
            setOnClickListener { stopSelf() }
        }
        topRow.addView(headerGrip)
        topRow.addView(headerLabel)
        topRow.addView(statsToggleBtn)
        topRow.addView(minimizeBtn)
        topRow.addView(closeBtn)

        // Expanded Body Container (hidden cleanly when collapsed to Mini-Pill)
        val expandedBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        // Main Readout Row: Active Nickname + Showcase pts + Inline Copy button (~55dp shorter than bottom bar)
        val mainRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(3), 0, dp(1))
        }
        val rescanClick = View.OnClickListener {
            forceNextScan = true
            tvHeaderBadge?.text = "PokeScale · Rescanning…"
        }
        val nickView = TextView(this).apply {
            text = "Waiting…"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.MONOSPACE
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener(rescanClick)
        }
        val scoreView = TextView(this).apply {
            text = "— pts"
            setTextColor(Color.parseColor("#FBBF24"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.MONOSPACE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dp(6)
            }
            setOnClickListener(rescanClick)
        }
        val copyNowBtn = TextView(this).apply {
            text = "Copy"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(Color.parseColor("#CC2563EB"))
                setStroke(dp(1), Color.parseColor("#8893C5FD"))
            }
            setOnClickListener {
                copyActiveNicknameWithFeedback(this, "Copy") { "Copied ✓" }
            }
        }
        mainRow.addView(nickView)
        mainRow.addView(scoreView)
        mainRow.addView(copyNowBtn)

        // Sub-metadata line
        val metaView = TextView(this).apply {
            text = "Single-App Live Scan · Tap readout to rescan"
            setTextColor(Color.parseColor("#E2E8F0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.MONOSPACE
            setPadding(0, 0, 0, dp(5))
        }

        // Optional 1-Tap Form Override Row (shown automatically for regional/multi-form Pokémon)
        val formOverrideBtn = TextView(this).apply {
            visibility = View.GONE
            setTextColor(Color.parseColor("#BAE6FD"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = GradientDrawable().apply {
                cornerRadius = dp(9).toFloat()
                setColor(Color.parseColor("#991E293B"))
                setStroke(dp(1), Color.parseColor("#990284C7"))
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

        // Three-Column Options Grid: Col 1 = Great League | Col 2 = Ultra League | Col 3 = IVs (+ Conditional Size)
        val greatCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(3)
            }
        }
        val ultraCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(3)
                marginEnd = dp(3)
            }
        }
        val ivCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(3)
            }
        }
        val threeColRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(6)
            }
            addView(greatCol)
            addView(ultraCol)
            addView(ivCol)
        }

        // Concept B Expandable Semi-Transparent Stats & Move Flags Drawer
        val drawerContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#99070B14"))
                setStroke(dp(1), Color.parseColor("#44334155"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(6)
            }
        }

        val flagsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(6)
            }
        }

        val dualBtn = TextView(this).apply {
            text = "2nd (2): OFF"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(7), dp(4), dp(7), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(5) }
            setOnClickListener {
                val cur = effectiveDualMoved(currentActiveScan)
                manualDualMovedOverride = !cur
                currentActiveScan?.let { onPokemonScanned(it) }
            }
        }
        val legacyBtn = TextView(this).apply {
            text = "Legacy (+): OFF"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(7), dp(4), dp(7), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(5) }
            setOnClickListener {
                val cur = effectiveLegacyMove(currentActiveScan)
                manualLegacyMoveOverride = !cur
                currentActiveScan?.let { onPokemonScanned(it) }
            }
        }
        val xxlComboBtn = TextView(this).apply {
            text = "XXL+PvP: ON"
            visibility = View.GONE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(7), dp(4), dp(7), dp(4))
            setOnClickListener {
                val isXxs = currentActiveScan?.sizeClass?.equals("XXS", ignoreCase = true) == true
                if (isXxs) {
                    includeXxsComboInPvp = !includeXxsComboInPvp
                } else {
                    includeXxlComboInPvp = !includeXxlComboInPvp
                }
                currentActiveScan?.let { onPokemonScanned(it) }
            }
        }
        flagsRow.addView(dualBtn)
        flagsRow.addView(legacyBtn)
        flagsRow.addView(xxlComboBtn)

        val specialFlagsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(6)
            }
        }
        val shadowBtn = TextView(this).apply {
            text = "Shadow ✦"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(7), dp(4), dp(7), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(5) }
            setOnClickListener {
                val next = !effectiveShadow(currentActiveScan)
                manualShadowOverride = next
                if (next) manualPurifiedOverride = false
                currentActiveScan?.let { onPokemonScanned(it) }
            }
        }
        val purifiedBtn = TextView(this).apply {
            text = "Purified ✦"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(7), dp(4), dp(7), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(5) }
            setOnClickListener {
                val next = !effectivePurified(currentActiveScan)
                manualPurifiedOverride = next
                if (next) manualShadowOverride = false
                currentActiveScan?.let { onPokemonScanned(it) }
            }
        }
        val luckyBtn = TextView(this).apply {
            text = "Lucky ✦"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(7), dp(4), dp(7), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(5) }
            setOnClickListener {
                manualLuckyOverride = !effectiveLucky(currentActiveScan)
                currentActiveScan?.let { onPokemonScanned(it) }
            }
        }
        val genderBtn = TextView(this).apply {
            text = "Gender: Auto"
            visibility = View.GONE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(7), dp(4), dp(7), dp(4))
            setOnClickListener {
                val scan = currentActiveScan ?: return@setOnClickListener
                val matchedSp = findMatchedSpeciesForScan(scan)
                val cur = effectiveGender(scan, matchedSp)
                val next = when (cur) {
                    PokemonGender.UNKNOWN -> PokemonGender.MALE
                    PokemonGender.MALE -> PokemonGender.FEMALE
                    PokemonGender.FEMALE -> PokemonGender.UNKNOWN
                }
                manualGenderOverride = next
                if (matchedSp != null && next != PokemonGender.UNKNOWN) {
                    val targetSibling = speciesCatalog.firstOrNull {
                        it.dexNumber == matchedSp.dexNumber &&
                            it.form.equals(next.name, ignoreCase = true)
                    }
                    if (targetSibling != null) {
                        onPokemonScanned(
                            scan.copy(
                                speciesName = targetSibling.name,
                                baseHeight = targetSibling.baseHeight,
                                baseWeight = targetSibling.baseWeight,
                                xxlMaxRatio = targetSibling.xxlMaxRatio,
                                gender = next
                            )
                        )
                        return@setOnClickListener
                    }
                }
                onPokemonScanned(scan)
            }
        }
        specialFlagsRow.addView(shadowBtn)
        specialFlagsRow.addView(purifiedBtn)
        specialFlagsRow.addView(luckyBtn)
        specialFlagsRow.addView(genderBtn)

        val statsRows = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val skippedNote = TextView(this).apply {
            visibility = View.GONE
            setTextColor(Color.parseColor("#FCD34D"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            setPadding(0, dp(4), 0, 0)
        }

        drawerContainer.addView(flagsRow)
        drawerContainer.addView(specialFlagsRow)
        drawerContainer.addView(statsRows)
        drawerContainer.addView(skippedNote)

        // Compact Mini-Pill Row (1-tap collapse frees 95%+ of screen while scanner stays active)
        val miniRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        val miniGrip = buildGripBadge(marginEndDp = 6)
        val miniNickView = TextView(this).apply {
            text = "Waiting…"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.MONOSPACE
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val miniScoreView = TextView(this).apply {
            text = "—"
            setTextColor(Color.parseColor("#FBBF24"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.MONOSPACE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dp(6)
            }
        }
        val miniCopyBtn = TextView(this).apply {
            text = "📋"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = GradientDrawable().apply {
                cornerRadius = dp(999).toFloat()
                setColor(Color.parseColor("#CC2563EB"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dp(4)
            }
            setOnClickListener {
                copyActiveNicknameWithFeedback(this, "📋") { "✓" }
            }
        }
        val miniExpandBtn = TextView(this).apply {
            text = "▾"
            setTextColor(Color.parseColor("#7DD3FC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = GradientDrawable().apply {
                cornerRadius = dp(999).toFloat()
                setColor(Color.parseColor("#2E38BDF8"))
                setStroke(dp(1), Color.parseColor("#6638BDF8"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dp(4)
            }
            setOnClickListener { setHudMinimized(false) }
        }
        val miniCloseBtn = TextView(this).apply {
            text = "✕"
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(6), dp(3), dp(4), dp(3))
            setOnClickListener { stopSelf() }
        }
        miniRow.addView(miniGrip)
        miniRow.addView(miniNickView)
        miniRow.addView(miniScoreView)
        miniRow.addView(miniCopyBtn)
        miniRow.addView(miniExpandBtn)
        miniRow.addView(miniCloseBtn)

        expandedBody.addView(mainRow)
        expandedBody.addView(metaView)
        expandedBody.addView(formOverrideBtn)
        expandedBody.addView(threeColRow)
        expandedBody.addView(drawerContainer)

        root.addView(topRow)
        root.addView(expandedBody)
        root.addView(miniRow)

        topRowView = topRow
        expandedBodyContainer = expandedBody
        miniPillRow = miniRow
        tvMiniNickname = miniNickView
        tvMiniScore = miniScoreView
        btnMiniCopy = miniCopyBtn

        tvHeaderBadge = headerLabel
        btnStatsToggle = statsToggleBtn
        tvNickname = nickView
        tvScore = scoreView
        tvMeta = metaView
        btnFormOverride = formOverrideBtn
        pvpThreeColumnRow = threeColRow
        pvpGreatColumn = greatCol
        pvpUltraColumn = ultraCol
        pvpIvColumn = ivCol
        pvpDrawerContainer = drawerContainer
        btnToggleDualMove = dualBtn
        btnToggleLegacyMove = legacyBtn
        btnToggleXxlCombo = xxlComboBtn
        btnToggleShadow = shadowBtn
        btnTogglePurified = purifiedBtn
        btnToggleLucky = luckyBtn
        btnToggleGender = genderBtn
        pvpStatsRowsContainer = statsRows
        tvPvpSkippedNote = skippedNote
        btnCopyNow = copyNowBtn
        overlayRoot = root
        overlayRootBg = rootBg
        layoutParams = params

        applyHudOpacity()
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val p = layoutParams
            if (p != null && root.width > 0 && root.height > 0) {
                hudLeftPx = p.x
                hudTopPx = p.y
                hudRightPx = p.x + root.width
                hudBottomPx = p.y + root.height
            }
        }
        wm.addView(root, params)
        root.post { clampAndApplyOverlayPosition(params.x, params.y) }
    }

    private fun effectiveDualMoved(scan: ActivePokemonScan?): Boolean =
        manualDualMovedOverride ?: (scan?.dualMoved == true)

    private fun effectiveLegacyMove(scan: ActivePokemonScan?): Boolean =
        manualLegacyMoveOverride ?: (scan?.legacyMove == true)

    private fun effectivePurified(scan: ActivePokemonScan?): Boolean =
        manualPurifiedOverride ?: (scan?.isPurified == true)

    private fun effectiveShadow(scan: ActivePokemonScan?): Boolean {
        if (effectivePurified(scan)) return false
        return manualShadowOverride ?: (scan?.isShadow == true)
    }

    private fun effectiveLucky(scan: ActivePokemonScan?): Boolean =
        manualLuckyOverride ?: (scan?.isLucky == true)

    private fun effectiveGender(
        scan: ActivePokemonScan?,
        matchedSp: PokemonSpeciesEntry?
    ): PokemonGender {
        manualGenderOverride?.let { return it }
        val scanGender = scan?.gender ?: PokemonGender.UNKNOWN
        if (scanGender != PokemonGender.UNKNOWN) return scanGender
        if (matchedSp != null) {
            val req = ShowcaseEngine.requiredGenderForSpecies(matchedSp)
            if (req != PokemonGender.UNKNOWN) return req
        }
        return PokemonGender.UNKNOWN
    }

    private fun resolvePvpSizeCombo(
        scan: ActivePokemonScan,
        namingPrefs: NamingPreferences,
        hasSummaryHeight: Boolean
    ): Triple<Int?, String, Int> {
        if (!hasSummaryHeight || scan.score.totalScore <= 0) {
            return Triple(null, namingPrefs.xxlSymbol.ifEmpty { "X" }, namingPrefs.scoreDigits)
        }
        return when {
            scan.sizeClass.equals("XXL", ignoreCase = true) && includeXxlComboInPvp ->
                Triple(scan.score.totalScore, namingPrefs.xxlSymbol.ifEmpty { "X" }, namingPrefs.scoreDigits)
            scan.sizeClass.equals("XXS", ignoreCase = true) && includeXxsComboInPvp ->
                Triple(scan.score.totalScore, namingPrefs.xxsSymbol.ifEmpty { "x" }, namingPrefs.xxsScoreDigits)
            else ->
                Triple(null, namingPrefs.xxlSymbol.ifEmpty { "X" }, namingPrefs.scoreDigits)
        }
    }

    private fun styleFlagChip(view: TextView?, active: Boolean, activeBgHex: String, activeStrokeHex: String) {
        view ?: return
        view.setTextColor(if (active) Color.WHITE else Color.parseColor("#CBD5E1"))
        view.background = GradientDrawable().apply {
            cornerRadius = dp(7).toFloat()
            setColor(Color.parseColor(if (active) activeBgHex else "#881E293B"))
            setStroke(dp(1), Color.parseColor(if (active) activeStrokeHex else "#55475569"))
        }
    }

    private fun buildHudColumnHeader(title: String, colorHex: String): TextView =
        TextView(this).apply {
            text = title
            setTextColor(Color.parseColor(colorHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            setPadding(dp(2), 0, dp(2), dp(3))
        }

    private fun buildHudOptionButton(
        topLabel: String,
        subLabel: String,
        isSelected: Boolean,
        bgHex: String,
        strokeHex: String,
        textHex: String,
        bottomMarginDp: Int = 4,
        onClick: () -> Unit
    ): TextView =
        TextView(this).apply {
            val header = if (isSelected) "$topLabel ✓" else topLabel
            val ssb = SpannableStringBuilder(header).apply {
                setSpan(TypefaceSpan("sans-serif"), 0, header.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(StyleSpan(Typeface.BOLD), 0, header.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(RelativeSizeSpan(0.95f), 0, header.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                append("\n")
                val subStart = length
                append(subLabel)
                setSpan(TypefaceSpan("monospace"), subStart, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            text = ssb
            setTextColor(Color.parseColor(if (isSelected) "#ECFDF5" else textHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            typeface = Typeface.MONOSPACE
            maxLines = 3
            minHeight = dp(40)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(5), dp(4), dp(5), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(Color.parseColor(if (isSelected) "#B3059669" else bgHex))
                setStroke(dp(1), Color.parseColor(if (isSelected) "#EE34D399" else strokeHex))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(bottomMarginDp)
            }
            setOnClickListener { onClick() }
        }

    private fun refreshPvpConceptBViews(scan: ActivePokemonScan) {
        val threeColRow = pvpThreeColumnRow ?: return
        val greatCol = pvpGreatColumn ?: return
        val ultraCol = pvpUltraColumn ?: return
        val ivCol = pvpIvColumn ?: return
        val statsRows = pvpStatsRowsContainer ?: return
        val skippedNoteView = tvPvpSkippedNote ?: return

        greatCol.removeAllViews()
        ultraCol.removeAllViews()
        ivCol.removeAllViews()
        statsRows.removeAllViews()

        val matchedSp = findMatchedSpeciesForScan(scan)
        val hasSummaryHeight = scan.heightM > 0.0
        val canShowAppraisalPvp = isAppraisalOnlyPvpReady(scan, matchedSp)

        if (!hasSummaryHeight && !canShowAppraisalPvp) {
            threeColRow.visibility = View.GONE
            pvpDrawerContainer?.visibility = View.GONE
            return
        }

        val namingPrefs = ShowcaseEngine.loadNamingPreferences(this)
        val dualMoved = effectiveDualMoved(scan)
        val legacyMove = effectiveLegacyMove(scan)
        val isShadow = effectiveShadow(scan)
        val isPurified = effectivePurified(scan)
        val isLucky = effectiveLucky(scan)
        val isXxl = hasSummaryHeight && scan.sizeClass.equals("XXL", ignoreCase = true) && scan.score.totalScore > 0
        val isXxs = hasSummaryHeight && scan.sizeClass.equals("XXS", ignoreCase = true) && scan.score.totalScore > 0
        val isXl = hasSummaryHeight && scan.sizeClass.equals("XL", ignoreCase = true)
        val effGender = effectiveGender(scan, matchedSp)
        val isGenderSensitive = matchedSp != null &&
            PvpRankingEngine.isGenderSensitivePvpSpecies(matchedSp, speciesCatalog)
        val (comboScore, comboSymbol, comboDigits) = resolvePvpSizeCombo(
            scan = scan,
            namingPrefs = namingPrefs,
            hasSummaryHeight = hasSummaryHeight
        )

        val dualSym = namingPrefs.pvpDualMoveSymbol.ifEmpty { "2" }
        val legacySym = namingPrefs.pvpLegacyMoveSymbol.ifEmpty { "+" }

        btnToggleDualMove?.text = "2nd ($dualSym): ${if (dualMoved) "ON" else "OFF"}"
        styleFlagChip(btnToggleDualMove, dualMoved, "#B3059669", "#CC34D399")

        btnToggleLegacyMove?.text = "Legacy ($legacySym): ${if (legacyMove) "ON" else "OFF"}"
        styleFlagChip(btnToggleLegacyMove, legacyMove, "#B30284C7", "#CC38BDF8")

        btnToggleXxlCombo?.visibility = if (isXxl || isXxs) View.VISIBLE else View.GONE
        val comboActive = if (isXxs) includeXxsComboInPvp else includeXxlComboInPvp
        btnToggleXxlCombo?.text = "${if (isXxs) "XXS" else "XXL"}+PvP: ${if (comboActive) "ON" else "OFF"}"
        styleFlagChip(btnToggleXxlCombo, comboActive, "#CCD97706", "#EEFBBF24")

        btnToggleShadow?.text = "Shadow ✦${if (isShadow) " ✓" else ""}"
        styleFlagChip(btnToggleShadow, isShadow, "#B36D28D9", "#CCA78BFA")

        btnTogglePurified?.text = "Purified ✦${if (isPurified) " ✓" else ""}"
        styleFlagChip(btnTogglePurified, isPurified, "#B30284C7", "#CC7DD3FC")

        btnToggleLucky?.text = "Lucky ✦${if (isLucky) " ✓" else ""}"
        styleFlagChip(btnToggleLucky, isLucky, "#B3D97706", "#EEFBBF24")

        btnToggleGender?.visibility = if (isGenderSensitive) View.VISIBLE else View.GONE
        btnToggleGender?.text = when (effGender) {
            PokemonGender.MALE -> "Gender: ♂"
            PokemonGender.FEMALE -> "Gender: ♀"
            PokemonGender.UNKNOWN -> "Gender: Auto"
        }
        styleFlagChip(
            btnToggleGender,
            effGender != PokemonGender.UNKNOWN,
            if (effGender == PokemonGender.FEMALE) "#B3DB2777" else "#B30284C7",
            if (effGender == PokemonGender.FEMALE) "#CCF472B6" else "#CC38BDF8"
        )

        // Column Headers: Great | Ultra | IVs
        greatCol.addView(buildHudColumnHeader("Great", "#7DD3FC"))
        ultraCol.addView(buildHudColumnHeader("Ultra", "#FCD34D"))
        ivCol.addView(buildHudColumnHeader("IVs", "#CBD5E1"))

        // Column 3 (IVs) Option 1: IVs Only (no sizing) — gold/amber Master League badge when >= 42/45 (>93%)
        val shadowSym = ShowcaseEngine.takeCodePoints(namingPrefs.pvpShadowPrefix, 2)
        val purifiedSym = ShowcaseEngine.takeCodePoints(namingPrefs.pvpPurifiedPrefix, 2)
        val activeStatusSym = when {
            isPurified -> purifiedSym
            isShadow -> shadowSym
            else -> ""
        }

        val ivTotal = scan.ivAttack + scan.ivDefense + scan.ivHp
        val isMasterEligible = PvpCandidateStore.isMasterLeagueEligibleIv(scan.ivAttack, scan.ivDefense, scan.ivHp)
        val ivPctInt = (((ivTotal / 45.0) * 100.0)).roundToInt()
        val ivsOnlyString = ShowcaseEngine.formatShowcaseNickname(
            speciesName = scan.speciesName,
            sizeClass = scan.sizeClass,
            totalScore = scan.score.totalScore,
            config = namingPrefs,
            ivAttack = scan.ivAttack,
            ivDefense = scan.ivDefense,
            ivHp = scan.ivHp,
            includeHexIvs = scan.ivLinked || scan.ivsDetected,
            ivsOnly = true,
            dualMoved = dualMoved,
            legacyMove = legacyMove,
            isShadow = isShadow,
            isPurified = isPurified
        )
        val purEval = if (isShadow && matchedSp != null) {
            PvpRankingEngine.evaluatePurifiedPvpStages(
                species = matchedSp,
                shadowIvAttack = scan.ivAttack,
                shadowIvDefense = scan.ivDefense,
                shadowIvHp = scan.ivHp,
                catalog = speciesCatalog,
                observedShadowCp = scan.cp,
                gender = effGender
            )
        } else {
            null
        }
        val isPurifiedMasterEligible = purEval != null &&
            PvpCandidateStore.isMasterLeagueEligibleIv(purEval.purifiedAtk, purEval.purifiedDef, purEval.purifiedHp)
        val hasSizeThirdButton = isXl || ((isXxl || isXxs) && scan.heightM > 0.0)

        ivCol.addView(
            buildHudOptionButton(
                topLabel = if (isMasterEligible) "$ivPctInt% · ML" else "IVs Only",
                subLabel = ivsOnlyString,
                isSelected = selectedHudOption is SelectedHudOption.IvsOnly,
                bgHex = if (isMasterEligible) "#9978350F" else "#991E293B",
                strokeHex = if (isMasterEligible) "#EEFBBF24" else "#7764748B",
                textHex = if (isMasterEligible) "#FEF3C7" else "#F1F5F9",
                bottomMarginDp = if (isPurifiedMasterEligible || hasSizeThirdButton) 4 else 0
            ) {
                selectManualOptionAndCopy(SelectedHudOption.IvsOnly, ivsOnlyString)
            }
        )

        if (isPurifiedMasterEligible && purEval != null) {
            val purIvPct = (((purEval.purifiedAtk + purEval.purifiedDef + purEval.purifiedHp) / 45.0) * 100.0).roundToInt()
            val purIvsOnlyString = ShowcaseEngine.formatShowcaseNickname(
                speciesName = scan.speciesName,
                sizeClass = scan.sizeClass,
                totalScore = scan.score.totalScore,
                config = namingPrefs,
                ivAttack = purEval.purifiedAtk,
                ivDefense = purEval.purifiedDef,
                ivHp = purEval.purifiedHp,
                includeHexIvs = scan.ivLinked || scan.ivsDetected,
                ivsOnly = true,
                dualMoved = dualMoved,
                legacyMove = legacyMove,
                isShadow = false,
                isPurified = true
            )
            ivCol.addView(
                buildHudOptionButton(
                    topLabel = "Pur $purIvPct% · ML",
                    subLabel = purIvsOnlyString,
                    isSelected = selectedHudOption is SelectedHudOption.PurifiedIvsOnly,
                    bgHex = "#880369A1",
                    strokeHex = "#AA38BDF8",
                    textHex = "#E0F2FE",
                    bottomMarginDp = if (hasSizeThirdButton) 4 else 0
                ) {
                    selectManualOptionAndCopy(SelectedHudOption.PurifiedIvsOnly, purIvsOnlyString)
                }
            )
        }

        // Column 3 (IVs) Option 2 (Conditional):
        // - If XL (not XXL): optional "XL Size" button below IVs Only to show & include XL size score
        // - If XXL or XXS: 1-tap button to return to default XXL/XXS Showcase + IV format
        // - NEVER show showcase/size score option for Normal or XS
        if (isXl) {
            val xlSizeString = ShowcaseEngine.formatShowcaseNickname(
                speciesName = scan.speciesName,
                sizeClass = "XL",
                totalScore = scan.score.totalScore,
                config = namingPrefs,
                ivAttack = scan.ivAttack,
                ivDefense = scan.ivDefense,
                ivHp = scan.ivHp,
                includeHexIvs = scan.ivLinked,
                forceIncludeSize = true,
                dualMoved = dualMoved,
                legacyMove = legacyMove,
                isShadow = isShadow,
                isPurified = isPurified
            )
            ivCol.addView(
                buildHudOptionButton(
                    topLabel = "XL Size",
                    subLabel = xlSizeString,
                    isSelected = selectedHudOption is SelectedHudOption.XlSize,
                    bgHex = "#88B45309",
                    strokeHex = "#AAFBBF24",
                    textHex = "#FEF3C7",
                    bottomMarginDp = 0
                ) {
                    selectManualOptionAndCopy(SelectedHudOption.XlSize, xlSizeString)
                }
            )
        } else if ((isXxl || isXxs) && scan.heightM > 0.0) {
            val defaultSizeString = formatDefaultSizeNickname(scan, namingPrefs)
            if (defaultSizeString.isNotBlank()) {
                ivCol.addView(
                    buildHudOptionButton(
                        topLabel = "${scan.sizeClass} Size",
                        subLabel = defaultSizeString,
                        isSelected = selectedHudOption is SelectedHudOption.DefaultSize,
                        bgHex = "#880F172A",
                        strokeHex = "#8838BDF8",
                        textHex = "#BAE6FD",
                        bottomMarginDp = 0
                    ) {
                        selectManualOptionAndCopy(SelectedHudOption.DefaultSize, defaultSizeString)
                    }
                )
            }
        }

        // Columns 1 & 2: Reachable Great (Col 1) and Ultra (Col 2) Evolutionary Stages
        val skippedMessages = ArrayList<String>()
        var greatCount = 0
        var ultraCount = 0

        if (matchedSp != null) {
            val eval = PvpRankingEngine.evaluatePvpStages(
                species = matchedSp,
                ivAttack = scan.ivAttack,
                ivDefense = scan.ivDefense,
                ivHp = scan.ivHp,
                catalog = speciesCatalog,
                observedCp = scan.cp,
                gender = effGender
            )

            for (stage in eval.stages) {
                skippedMessages.addAll(stage.skippedNotes)
                val shortName = PvpRankingEngine.formatPvpStageLabel(stage.species.name)

                for (entry in stage.leagues) {
                    val formatted = PvpRankingEngine.formatPvpNickname(
                        speciesName = stage.species.name,
                        league = entry.league,
                        rank = entry.rank,
                        dualMoved = dualMoved,
                        legacyMove = legacyMove,
                        isShadow = isShadow,
                        isPurified = isPurified,
                        shadowPrefix = namingPrefs.pvpShadowPrefix,
                        purifiedPrefix = namingPrefs.pvpPurifiedPrefix,
                        xxlScore = comboScore,
                        xxlSymbol = comboSymbol,
                        scoreDigits = comboDigits,
                        maxLength = namingPrefs.maxLength,
                        greatPrefix = namingPrefs.pvpGreatPrefix,
                        ultraPrefix = namingPrefs.pvpUltraPrefix,
                        dualMoveSymbol = namingPrefs.pvpDualMoveSymbol,
                        legacyMoveSymbol = namingPrefs.pvpLegacyMoveSymbol,
                        rankDigits = namingPrefs.pvpRankDigits
                    )
                    val isGreat = entry.league == "G"
                    val leagueTag = if (isGreat) namingPrefs.pvpGreatPrefix else namingPrefs.pvpUltraPrefix
                    val topLabel = "$leagueTag$activeStatusSym#${entry.rank} $shortName @${entry.targetCp}CP"
                    val opt = SelectedHudOption.PvpStage(stage.species.name, entry.league, asPurified = false)
                    val isSelected = selectedHudOption == opt

                    val targetCol = if (isGreat) greatCol else ultraCol
                    targetCol.addView(
                        buildHudOptionButton(
                            topLabel = topLabel,
                            subLabel = formatted,
                            isSelected = isSelected,
                            bgHex = if (isGreat) "#882563EB" else "#88B45309",
                            strokeHex = if (isGreat) "#AA38BDF8" else "#AAFBBF24",
                            textHex = if (isGreat) "#E0F2FE" else "#FEF3C7"
                        ) {
                            selectManualOptionAndCopy(opt, formatted)
                        }
                    )
                    if (isGreat) greatCount++ else ultraCount++

                    val statRow = TextView(this).apply {
                        text = String.format(
                            Locale.US,
                            "%s · %s #%d (%.1f%%) · L%.1f %dCP · %d/%d/%d → %s",
                            shortName,
                            entry.league,
                            entry.rank,
                            entry.statProductPct,
                            entry.targetLevel,
                            entry.targetCp,
                            entry.effectiveAttack.toInt(),
                            entry.effectiveDefense.toInt(),
                            entry.effectiveHp,
                            formatted
                        )
                        setTextColor(Color.parseColor(if (isSelected) "#6EE7B7" else "#E2E8F0"))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                        typeface = Typeface.MONOSPACE
                        setPadding(dp(4), dp(4), dp(4), dp(4))
                        setOnClickListener {
                            selectManualOptionAndCopy(opt, formatted)
                            tvHeaderBadge?.text = "Locked $formatted ✓"
                        }
                    }
                    statsRows.addView(statRow)
                }
            }

            if (isShadow && purEval != null) {
                var addedPurGreatHeader = false
                var addedPurUltraHeader = false
                for (stage in purEval.evaluation.stages) {
                    val shortName = PvpRankingEngine.formatPvpStageLabel(stage.species.name)
                    for (entry in stage.leagues) {
                        val isGreat = entry.league == "G"
                        val targetCol = if (isGreat) greatCol else ultraCol
                        if (isGreat && !addedPurGreatHeader) {
                            addedPurGreatHeader = true
                            greatCol.addView(
                                buildHudColumnHeader(
                                    "Purify (+2) ${purEval.purifiedAtk}/${purEval.purifiedDef}/${purEval.purifiedHp}",
                                    "#7DD3FC"
                                )
                            )
                        } else if (!isGreat && !addedPurUltraHeader) {
                            addedPurUltraHeader = true
                            ultraCol.addView(
                                buildHudColumnHeader(
                                    "Purify (+2) ${purEval.purifiedAtk}/${purEval.purifiedDef}/${purEval.purifiedHp}",
                                    "#7DD3FC"
                                )
                            )
                        }
                        val formatted = PvpRankingEngine.formatPvpNickname(
                            speciesName = stage.species.name,
                            league = entry.league,
                            rank = entry.rank,
                            dualMoved = dualMoved,
                            legacyMove = legacyMove,
                            isShadow = false,
                            isPurified = true,
                            shadowPrefix = namingPrefs.pvpShadowPrefix,
                            purifiedPrefix = namingPrefs.pvpPurifiedPrefix,
                            xxlScore = comboScore,
                            xxlSymbol = comboSymbol,
                            scoreDigits = comboDigits,
                            maxLength = namingPrefs.maxLength,
                            greatPrefix = namingPrefs.pvpGreatPrefix,
                            ultraPrefix = namingPrefs.pvpUltraPrefix,
                            dualMoveSymbol = namingPrefs.pvpDualMoveSymbol,
                            legacyMoveSymbol = namingPrefs.pvpLegacyMoveSymbol,
                            rankDigits = namingPrefs.pvpRankDigits
                        )
                        val leagueTag = if (isGreat) namingPrefs.pvpGreatPrefix else namingPrefs.pvpUltraPrefix
                        val topLabel = "$leagueTag$purifiedSym#${entry.rank} $shortName @${entry.targetCp}CP"
                        val opt = SelectedHudOption.PvpStage(stage.species.name, entry.league, asPurified = true)
                        val isSelected = selectedHudOption == opt

                        targetCol.addView(
                            buildHudOptionButton(
                                topLabel = topLabel,
                                subLabel = formatted,
                                isSelected = isSelected,
                                bgHex = "#880369A1",
                                strokeHex = "#AA38BDF8",
                                textHex = "#E0F2FE"
                            ) {
                                selectManualOptionAndCopy(opt, formatted)
                            }
                        )
                        if (isGreat) greatCount++ else ultraCount++

                        val statRow = TextView(this).apply {
                            text = String.format(
                                Locale.US,
                                "%s Pur · %s #%d (%.1f%%) · L%.1f %dCP · %d/%d/%d → %s",
                                shortName,
                                entry.league,
                                entry.rank,
                                entry.statProductPct,
                                entry.targetLevel,
                                entry.targetCp,
                                entry.effectiveAttack.toInt(),
                                entry.effectiveDefense.toInt(),
                                entry.effectiveHp,
                                formatted
                            )
                            setTextColor(Color.parseColor(if (isSelected) "#6EE7B7" else "#7DD3FC"))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                            typeface = Typeface.MONOSPACE
                            setPadding(dp(4), dp(4), dp(4), dp(4))
                            setOnClickListener {
                                selectManualOptionAndCopy(opt, formatted)
                                tvHeaderBadge?.text = "Locked $formatted ✓"
                            }
                        }
                        statsRows.addView(statRow)
                    }
                }
            }
        }

        if (greatCount == 0) {
            greatCol.addView(
                TextView(this).apply {
                    text = if (scan.cp != null && scan.cp > 1500) ">1500 CP" else "—"
                    setTextColor(Color.parseColor("#94A3B8"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                    typeface = Typeface.MONOSPACE
                    setPadding(dp(3), dp(6), dp(3), dp(6))
                }
            )
        }

        if (ultraCount == 0) {
            ultraCol.addView(
                TextView(this).apply {
                    text = if (scan.cp != null && scan.cp > 2500) ">2500 CP" else "Max ≤1500"
                    setTextColor(Color.parseColor("#94A3B8"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                    typeface = Typeface.MONOSPACE
                    setPadding(dp(3), dp(6), dp(3), dp(6))
                }
            )
        }

        threeColRow.visibility = View.VISIBLE
        if (skippedMessages.isNotEmpty()) {
            skippedNoteView.text = skippedMessages.joinToString(" · ")
            skippedNoteView.visibility = View.VISIBLE
        } else {
            skippedNoteView.visibility = View.GONE
        }
        pvpDrawerContainer?.visibility = if (isStatsDrawerExpanded) View.VISIBLE else View.GONE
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
        refreshPvpConceptBViews(scan)

        if (scan.heightM <= 0.0 || scan.nickname.isBlank()) {
            val matchedSp = findMatchedSpeciesForScan(scan)
            if (isAppraisalOnlyPvpReady(scan, matchedSp)) {
                val displayNick = resolveActiveNicknameForScan(scan)
                activeDisplayedNickname = displayNick
                tvHeaderBadge?.text = "PokeScale · IVs ${scan.ivAttack}/${scan.ivDefense}/${scan.ivHp} · PvP Ready"
                tvNickname?.text = displayNick
                tvMiniNickname?.text = displayNick
                tvScore?.text = "IVs ${scan.ivAttack}/${scan.ivDefense}/${scan.ivHp}"
                tvMiniScore?.text = "${scan.ivAttack}/${scan.ivDefense}/${scan.ivHp}"
                tvMeta?.text = "${scan.speciesName} · CP ${scan.cp} · Close for Size"
                return
            }

            tvNickname?.text = "Close Appraisal"
            tvMiniNickname?.text = "Close Appraisal"
            val ivSummary = "IVs ${scan.ivAttack}/${scan.ivDefense}/${scan.ivHp}"
            tvScore?.text = ivSummary
            tvMiniScore?.text = "${scan.ivAttack}/${scan.ivDefense}/${scan.ivHp}"
            val anchorPart = when {
                scan.weightKg > 0.0 -> String.format(Locale.US, " · %.2fkg", scan.weightKg)
                scan.cp != null && scan.cp >= 10 -> " · CP ${scan.cp}"
                else -> ""
            }
            tvMeta?.text = "${scan.speciesName}$anchorPart · Close for Height"
            return
        }

        val resolvedNick = resolveActiveNicknameForScan(scan)
        activeDisplayedNickname = resolvedNick
        tvNickname?.text = resolvedNick
        tvMiniNickname?.text = resolvedNick

        val showScore = ShowcaseEngine.shouldShowShowcaseScore(
            scan.sizeClass,
            selectedHudOption is SelectedHudOption.XlSize
        )
        val scoreText = if (showScore) {
            "${scan.score.totalScore} pts"
        } else if (scan.ivLinked) {
            "IVs ${scan.ivAttack}/${scan.ivDefense}/${scan.ivHp}"
        } else {
            scan.sizeClass
        }
        tvScore?.text = scoreText
        tvMiniScore?.text = if (showScore) {
            "${scan.score.totalScore}"
        } else if (scan.ivLinked) {
            "${scan.ivAttack}/${scan.ivDefense}/${scan.ivHp}"
        } else {
            scan.sizeClass
        }

        val ivTag = if (scan.ivLinked) {
            "IVs ${scan.ivAttack}/${scan.ivDefense}/${scan.ivHp}"
        } else {
            "Est IVs"
        }
        val statusTags = buildList {
            if (effectiveLucky(scan)) add("Lucky")
            if (effectiveShadow(scan)) add("Shadow")
            else if (effectivePurified(scan)) add("Purified")
        }
        val statusPrefix = if (statusTags.isNotEmpty()) {
            "${statusTags.joinToString(" · ")} · "
        } else {
            ""
        }
        val genderGlyph = when (effectiveGender(scan, findMatchedSpeciesForScan(scan))) {
            PokemonGender.MALE -> " ♂"
            PokemonGender.FEMALE -> " ♀"
            PokemonGender.UNKNOWN -> ""
        }
        tvMeta?.text = String.format(
            Locale.US,
            "%s%s%s (%s) · %.2fm · %.2fkg · %s",
            statusPrefix,
            scan.speciesName,
            genderGlyph,
            scan.sizeClass,
            scan.heightM,
            scan.weightKg,
            ivTag
        )
    }

    private fun applyHudOpacity() {
        val bg = overlayRootBg ?: return
        val alpha = ((hudPrefs.opacityPercent.coerceIn(50, 95) / 100f) * 255f).roundToInt().coerceIn(128, 242)
        bg.setColor(Color.argb(alpha, 13, 19, 33))
        bg.cornerRadius = dp(if (isHudMinimized) 22 else 16).toFloat()
    }

    private fun setHudMinimized(minimized: Boolean) {
        isHudMinimized = minimized
        topRowView?.visibility = if (minimized) View.GONE else View.VISIBLE
        expandedBodyContainer?.visibility = if (minimized) View.GONE else View.VISIBLE
        miniPillRow?.visibility = if (minimized) View.VISIBLE else View.GONE
        overlayRoot?.let { root ->
            if (minimized) {
                root.setPadding(dp(8), dp(6), dp(8), dp(6))
            } else {
                root.setPadding(dp(9), dp(8), dp(9), dp(8))
            }
            applyHudOpacity()
            val params = layoutParams
            if (params != null) {
                root.post { clampAndApplyOverlayPosition(params.x, params.y) }
            }
        }
    }

    private fun clampAndApplyOverlayPosition(targetX: Int, targetY: Int) {
        val root = overlayRoot ?: return
        val params = layoutParams ?: return
        val metrics = resources.displayMetrics
        val viewW = if (root.width > 0) root.width else params.width
        val viewH = if (root.height > 0) root.height else dp(if (isHudMinimized) 44 else 180)
        val maxX = (metrics.widthPixels - viewW).coerceAtLeast(0)
        val minY = dp(24)
        val maxY = (metrics.heightPixels - viewH).coerceAtLeast(minY)
        params.x = targetX.coerceIn(0, maxX)
        params.y = targetY.coerceIn(minY, maxY)
        hudLeftPx = params.x
        hudTopPx = params.y
        hudRightPx = params.x + viewW
        hudBottomPx = params.y + viewH
        try {
            windowManager?.updateViewLayout(root, params)
        } catch (_: Exception) {
        }
    }

    private class DraggableOverlayLayout(
        context: Context,
        private val params: WindowManager.LayoutParams,
        private val onPositionChanged: (Int, Int) -> Unit,
        private val onDragFinished: (Int, Int) -> Unit
    ) : LinearLayout(context) {

        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        private var initialX = 0
        private var initialY = 0
        private var downRawX = 0f
        private var downRawY = 0f
        private var isDragging = false

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    isDragging = false
                    return false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downRawX
                    val dy = ev.rawY - downRawY
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                        isDragging = true
                        return true
                    }
                    return false
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    isDragging = false
                    return false
                }
            }
            return false
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    downRawX = event.rawX
                    downRawY = event.rawY
                    isDragging = false
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).roundToInt()
                    val dy = (event.rawY - downRawY).roundToInt()
                    if (!isDragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        isDragging = true
                    }
                    if (isDragging) {
                        onPositionChanged(initialX + dx, initialY + dy)
                    }
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (isDragging) {
                        onDragFinished(params.x, params.y)
                        isDragging = false
                    }
                    return true
                }
            }
            return super.onTouchEvent(event)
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
            .setContentText("Single-app Pokémon GO scan · Auto-copies nickname to clipboard")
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
