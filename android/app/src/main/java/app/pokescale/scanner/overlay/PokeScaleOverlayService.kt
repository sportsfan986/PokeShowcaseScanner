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
                svc.forceNextScan = true
                svc.includeXxlComboInPvp = ShowcaseEngine.loadNamingPreferences(svc).pvpDefaultXxlCombo
                svc.currentActiveScan?.let { svc.updateFloatingHudUi(it) }
            }
        }
    }

    private sealed class SelectedHudOption {
        object DefaultSize : SelectedHudOption()
        data class PvpStage(val stageSpeciesName: String, val league: String) : SelectedHudOption()
        object IvsOnly : SelectedHudOption()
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
    private var layoutParams: WindowManager.LayoutParams? = null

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
    private var includeXxlComboInPvp: Boolean = false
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
    private var wasIvBarsVisibleLastFrame: Boolean = false

    override fun onCreate() {
        super.onCreate()
        activeService = this
        speciesCatalog = ShowcaseEngine.loadSpeciesCatalog(this)
        includeXxlComboInPvp = ShowcaseEngine.loadNamingPreferences(this).pvpDefaultXxlCombo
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
                    selectedHudOption = SelectedHudOption.DefaultSize
                    activeDisplayedNickname = ""
                    lastAutoCopiedDefaultNickname = ""
                    manualDualMovedOverride = null
                    manualLegacyMoveOverride = null
                    manualShadowOverride = null
                    manualPurifiedOverride = null
                    manualLuckyOverride = null
                    includeXxlComboInPvp = ShowcaseEngine.loadNamingPreferences(this@PokeScaleOverlayService).pvpDefaultXxlCombo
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

    private fun resolveActiveNicknameForScan(scan: ActivePokemonScan): String {
        if (scan.heightM <= 0.0) return ""
        val namingPrefs = ShowcaseEngine.loadNamingPreferences(this)
        if (selectedHudOption is SelectedHudOption.XlSize && !scan.sizeClass.equals("XL", ignoreCase = true)) {
            selectedHudOption = SelectedHudOption.DefaultSize
        }

        return when (val opt = selectedHudOption) {
            is SelectedHudOption.DefaultSize -> scan.nickname
            is SelectedHudOption.IvsOnly -> ShowcaseEngine.formatShowcaseNickname(
                speciesName = scan.speciesName,
                sizeClass = scan.sizeClass,
                totalScore = scan.score.totalScore,
                config = namingPrefs,
                ivAttack = scan.ivAttack,
                ivDefense = scan.ivDefense,
                ivHp = scan.ivHp,
                includeHexIvs = scan.ivLinked,
                ivsOnly = true,
                dualMoved = effectiveDualMoved(scan),
                legacyMove = effectiveLegacyMove(scan)
            )
            is SelectedHudOption.XlSize -> ShowcaseEngine.formatShowcaseNickname(
                speciesName = scan.speciesName,
                sizeClass = "XL",
                totalScore = scan.score.totalScore,
                config = namingPrefs,
                ivAttack = scan.ivAttack,
                ivDefense = scan.ivDefense,
                ivHp = scan.ivHp,
                includeHexIvs = scan.ivLinked,
                forceIncludeSize = true
            )
            is SelectedHudOption.PvpStage -> {
                val matchedSp = speciesCatalog.firstOrNull { it.name.equals(scan.speciesName, ignoreCase = true) }
                    ?: speciesCatalog.firstOrNull {
                        it.baseSpeciesName.equals(scan.speciesName.substringBefore(" (").trim(), ignoreCase = true)
                    }
                if (matchedSp == null) {
                    scan.nickname
                } else {
                    val eval = PvpRankingEngine.evaluatePvpStages(
                        species = matchedSp,
                        ivAttack = scan.ivAttack,
                        ivDefense = scan.ivDefense,
                        ivHp = scan.ivHp,
                        catalog = speciesCatalog,
                        observedCp = scan.cp
                    )
                    val targetStage = eval.stages.firstOrNull {
                        it.species.name.equals(opt.stageSpeciesName, ignoreCase = true)
                    }
                    val targetEntry = targetStage?.leagues?.firstOrNull {
                        it.league.equals(opt.league, ignoreCase = true)
                    }
                    if (targetStage != null && targetEntry != null) {
                        val isXxl = scan.sizeClass == "XXL" && scan.score.totalScore > 0
                        PvpRankingEngine.formatPvpNickname(
                            speciesName = targetStage.species.name,
                            league = targetEntry.league,
                            rank = targetEntry.rank,
                            dualMoved = effectiveDualMoved(scan),
                            legacyMove = effectiveLegacyMove(scan),
                            xxlScore = if (includeXxlComboInPvp && isXxl) scan.score.totalScore else null,
                            xxlSymbol = namingPrefs.xxlSymbol.ifEmpty { "X" },
                            scoreDigits = namingPrefs.scoreDigits,
                            maxLength = namingPrefs.maxLength,
                            greatPrefix = namingPrefs.pvpGreatPrefix,
                            ultraPrefix = namingPrefs.pvpUltraPrefix,
                            dualMoveSymbol = namingPrefs.pvpDualMoveSymbol,
                            legacyMoveSymbol = namingPrefs.pvpLegacyMoveSymbol,
                            rankDigits = namingPrefs.pvpRankDigits
                        )
                    } else {
                        activeDisplayedNickname.ifBlank { scan.nickname }
                    }
                }
            }
        }
    }

    private fun onPokemonScanned(scan: ActivePokemonScan) {
        currentActiveScan = scan
        updateFloatingHudUi(scan)

        val resolvedNick = resolveActiveNicknameForScan(scan)
        if (selectedHudOption is SelectedHudOption.DefaultSize) {
            // Only auto-copy default nickname when NO manual option is locked
            if (resolvedNick.isNotBlank() && resolvedNick != lastAutoCopiedDefaultNickname) {
                lastAutoCopiedDefaultNickname = resolvedNick
                activeDisplayedNickname = resolvedNick
                writeClipboardPlainText(resolvedNick)
            }
        } else {
            // Manual option (PvP / IVs Only / XL Size) is locked: NEVER revert to default size nickname!
            // Only update clipboard if the locked option's own string refined (e.g. Appraisal IVs just linked).
            if (resolvedNick.isNotBlank() && resolvedNick != activeDisplayedNickname) {
                activeDisplayedNickname = resolvedNick
                writeClipboardPlainText(resolvedNick)
            }
        }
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
        writeClipboardPlainText(formatted)

        val scan = currentActiveScan
        var logFeedbackBadge: String? = null
        if (scan != null && scan.heightM > 0.0) {
            val namingPrefs = ShowcaseEngine.loadNamingPreferences(this)
            when (option) {
                is SelectedHudOption.PvpStage -> {
                    val matchedSp = speciesCatalog.firstOrNull { it.name.equals(scan.speciesName, ignoreCase = true) }
                        ?: speciesCatalog.firstOrNull {
                            it.baseSpeciesName.equals(scan.speciesName.substringBefore(" (").trim(), ignoreCase = true)
                        }
                    if (matchedSp != null) {
                        val eval = PvpRankingEngine.evaluatePvpStages(
                            species = matchedSp,
                            ivAttack = scan.ivAttack,
                            ivDefense = scan.ivDefense,
                            ivHp = scan.ivHp,
                            catalog = speciesCatalog,
                            observedCp = scan.cp
                        )
                        val stage = eval.stages.firstOrNull { it.species.name.equals(option.stageSpeciesName, ignoreCase = true) }
                        val entry = stage?.leagues?.firstOrNull { it.league.equals(option.league, ignoreCase = true) }
                        if (stage != null && entry != null) {
                            val record = PvpCandidateStore.buildFromPvpLeagueTap(
                                scan = scan,
                                targetStageSpecies = stage.species,
                                leagueEntry = entry,
                                pvpNickname = formatted,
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
                                logFeedbackBadge = "Logged ${record.league}L #${record.rank} ✓"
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
    }

    private fun ensureFloatingHudAttached() {
        if (overlayRoot != null) return
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        windowManager = wm

        // Semi-transparent Concept B floating glass HUD (~72% opacity so Pokémon GO stays visible underneath)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(9), dp(10), dp(9), dp(10))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                setColor(Color.parseColor("#B80D1321"))
                setStroke(dp(1), Color.parseColor("#6638BDF8"))
            }
        }

        // Top Row: Drag handle + Link Status + Stats Drawer Toggle + Close button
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
                marginEnd = dp(6)
            }
            setOnClickListener {
                isStatsDrawerExpanded = !isStatsDrawerExpanded
                text = if (isStatsDrawerExpanded) "Stats ▴" else "Stats ▾"
                pvpDrawerContainer?.visibility =
                    if (isStatsDrawerExpanded && currentActiveScan != null) View.VISIBLE else View.GONE
            }
        }
        val closeBtn = TextView(this).apply {
            text = "✕"
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(6), dp(2), dp(4), dp(2))
            setOnClickListener { stopSelf() }
        }
        topRow.addView(headerLabel)
        topRow.addView(statsToggleBtn)
        topRow.addView(closeBtn)

        // Main Readout Row: Active Nickname (Showcase or tapped PvP) + Showcase pts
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
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.MONOSPACE
        }
        mainRow.addView(nickView)
        mainRow.addView(scoreView)

        // Sub-metadata line
        val metaView = TextView(this).apply {
            text = "Single-App Live Scan · Tap readout to rescan"
            setTextColor(Color.parseColor("#E2E8F0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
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
            text = "XXL+PvP: OFF"
            visibility = View.GONE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(7), dp(4), dp(7), dp(4))
            setOnClickListener {
                includeXxlComboInPvp = !includeXxlComboInPvp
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
            setOnClickListener {
                manualLuckyOverride = !effectiveLucky(currentActiveScan)
                currentActiveScan?.let { onPokemonScanned(it) }
            }
        }
        specialFlagsRow.addView(shadowBtn)
        specialFlagsRow.addView(purifiedBtn)
        specialFlagsRow.addView(luckyBtn)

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

        // Action Row: Full-width Clipboard Copy button (ToS-safe, no input injection)
        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val copyNowBtn = TextView(this).apply {
            text = "Copy Active Nickname"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(7), dp(12), dp(7))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#CC2563EB"))
            }
            setOnClickListener {
                val nick = activeDisplayedNickname.ifBlank { currentActiveScan?.nickname.orEmpty() }
                if (nick.isNotBlank()) {
                    writeClipboardPlainText(nick)
                    this@apply.text = "Copied $nick ✓"
                } else {
                    this@apply.text = "Scan Summary First"
                }
                mainHandler.postDelayed({ this@apply.text = "Copy Active Nickname" }, 1200L)
            }
        }
        actionRow.addView(copyNowBtn)

        root.addView(topRow)
        root.addView(mainRow)
        root.addView(metaView)
        root.addView(formOverrideBtn)
        root.addView(threeColRow)
        root.addView(drawerContainer)
        root.addView(actionRow)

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
            x = dp(4)
            y = dp(96)
        }

        enableDragGesture(root, params)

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
        pvpStatsRowsContainer = statsRows
        tvPvpSkippedNote = skippedNote
        btnCopyNow = copyNowBtn
        overlayRoot = root
        layoutParams = params

        wm.addView(root, params)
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
            text = "$header\n$subLabel"
            setTextColor(Color.parseColor(if (isSelected) "#ECFDF5" else textHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            typeface = Typeface.MONOSPACE
            maxLines = 2
            minHeight = dp(38)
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

        if (scan.heightM <= 0.0) {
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
        val isXxl = scan.sizeClass.equals("XXL", ignoreCase = true) && scan.score.totalScore > 0
        val isXxs = scan.sizeClass.equals("XXS", ignoreCase = true)
        val isXl = scan.sizeClass.equals("XL", ignoreCase = true)

        val dualSym = namingPrefs.pvpDualMoveSymbol.ifEmpty { "2" }
        val legacySym = namingPrefs.pvpLegacyMoveSymbol.ifEmpty { "+" }

        btnToggleDualMove?.text = "2nd ($dualSym): ${if (dualMoved) "ON" else "OFF"}"
        styleFlagChip(btnToggleDualMove, dualMoved, "#B3059669", "#CC34D399")

        btnToggleLegacyMove?.text = "Legacy ($legacySym): ${if (legacyMove) "ON" else "OFF"}"
        styleFlagChip(btnToggleLegacyMove, legacyMove, "#B30284C7", "#CC38BDF8")

        btnToggleXxlCombo?.visibility = if (isXxl) View.VISIBLE else View.GONE
        btnToggleXxlCombo?.text = "XXL+PvP: ${if (includeXxlComboInPvp) "ON" else "OFF"}"
        styleFlagChip(btnToggleXxlCombo, includeXxlComboInPvp, "#CCD97706", "#EEFBBF24")

        btnToggleShadow?.text = "Shadow ✦${if (isShadow) " ✓" else ""}"
        styleFlagChip(btnToggleShadow, isShadow, "#B36D28D9", "#CCA78BFA")

        btnTogglePurified?.text = "Purified ✦${if (isPurified) " ✓" else ""}"
        styleFlagChip(btnTogglePurified, isPurified, "#B30284C7", "#CC7DD3FC")

        btnToggleLucky?.text = "Lucky ✦${if (isLucky) " ✓" else ""}"
        styleFlagChip(btnToggleLucky, isLucky, "#B3D97706", "#EEFBBF24")

        // Column Headers: Great | Ultra | IVs
        greatCol.addView(buildHudColumnHeader("Great", "#7DD3FC"))
        ultraCol.addView(buildHudColumnHeader("Ultra", "#FCD34D"))
        ivCol.addView(buildHudColumnHeader("IVs", "#CBD5E1"))

        // Column 3 (IVs) Option 1: IVs Only (no sizing) — gold/amber Master League badge when >= 42/45 (>93%)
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
            includeHexIvs = scan.ivLinked,
            ivsOnly = true,
            dualMoved = dualMoved,
            legacyMove = legacyMove
        )
        ivCol.addView(
            buildHudOptionButton(
                topLabel = if (isMasterEligible) "$ivPctInt% · ML" else "IVs Only",
                subLabel = ivsOnlyString,
                isSelected = selectedHudOption is SelectedHudOption.IvsOnly,
                bgHex = if (isMasterEligible) "#9978350F" else "#991E293B",
                strokeHex = if (isMasterEligible) "#EEFBBF24" else "#7764748B",
                textHex = if (isMasterEligible) "#FEF3C7" else "#F1F5F9"
            ) {
                selectManualOptionAndCopy(SelectedHudOption.IvsOnly, ivsOnlyString)
            }
        )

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
                forceIncludeSize = true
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
        } else if ((isXxl || isXxs) && scan.nickname.isNotBlank()) {
            ivCol.addView(
                buildHudOptionButton(
                    topLabel = "${scan.sizeClass} Size",
                    subLabel = scan.nickname,
                    isSelected = selectedHudOption is SelectedHudOption.DefaultSize,
                    bgHex = "#880F172A",
                    strokeHex = "#8838BDF8",
                    textHex = "#BAE6FD",
                    bottomMarginDp = 0
                ) {
                    selectManualOptionAndCopy(SelectedHudOption.DefaultSize, scan.nickname)
                }
            )
        }

        // Columns 1 & 2: Reachable Great (Col 1) and Ultra (Col 2) Evolutionary Stages
        val matchedSp = speciesCatalog.firstOrNull { it.name.equals(scan.speciesName, ignoreCase = true) }
            ?: speciesCatalog.firstOrNull {
                it.baseSpeciesName.equals(scan.speciesName.substringBefore(" (").trim(), ignoreCase = true)
            }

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
                observedCp = scan.cp
            )

            for (stage in eval.stages) {
                skippedMessages.addAll(stage.skippedNotes)
                val shortName = stage.species.baseSpeciesName.let {
                    if (it.length > 5) it.take(4) else it
                }

                for (entry in stage.leagues) {
                    val formatted = PvpRankingEngine.formatPvpNickname(
                        speciesName = stage.species.name,
                        league = entry.league,
                        rank = entry.rank,
                        dualMoved = dualMoved,
                        legacyMove = legacyMove,
                        xxlScore = if (includeXxlComboInPvp && isXxl) scan.score.totalScore else null,
                        xxlSymbol = namingPrefs.xxlSymbol.ifEmpty { "X" },
                        scoreDigits = namingPrefs.scoreDigits,
                        maxLength = namingPrefs.maxLength,
                        greatPrefix = namingPrefs.pvpGreatPrefix,
                        ultraPrefix = namingPrefs.pvpUltraPrefix,
                        dualMoveSymbol = namingPrefs.pvpDualMoveSymbol,
                        legacyMoveSymbol = namingPrefs.pvpLegacyMoveSymbol,
                        rankDigits = namingPrefs.pvpRankDigits
                    )
                    val isGreat = entry.league == "G"
                    val leagueTag = if (isGreat) namingPrefs.pvpGreatPrefix else namingPrefs.pvpUltraPrefix
                    val topLabel = "$leagueTag#${entry.rank} $shortName"
                    val opt = SelectedHudOption.PvpStage(stage.species.name, entry.league)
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
                            stage.species.baseSpeciesName,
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
            tvNickname?.text = "Close Appraisal"
            tvScore?.text = "IVs ${scan.ivAttack}/${scan.ivDefense}/${scan.ivHp}"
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

        val showScore = ShowcaseEngine.shouldShowShowcaseScore(
            scan.sizeClass,
            selectedHudOption is SelectedHudOption.XlSize
        )
        tvScore?.text = if (showScore) {
            "${scan.score.totalScore} pts"
        } else if (scan.ivLinked) {
            "IVs ${scan.ivAttack}/${scan.ivDefense}/${scan.ivHp}"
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
        tvMeta?.text = String.format(
            Locale.US,
            "%s%s (%s) · %.2fm · %.2fkg · %s",
            statusPrefix,
            scan.speciesName,
            scan.sizeClass,
            scan.heightM,
            scan.weightKg,
            ivTag
        )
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
