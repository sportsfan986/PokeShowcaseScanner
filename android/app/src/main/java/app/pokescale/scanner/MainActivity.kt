package app.pokescale.scanner

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import java.security.MessageDigest
import java.util.Locale
import android.view.Gravity
import android.view.View
import android.webkit.JavascriptInterface
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import app.pokescale.scanner.engine.PokemonSpeciesEntry
import app.pokescale.scanner.engine.ShowcaseEngine
import app.pokescale.scanner.overlay.PokeScaleOverlayService
import app.pokescale.scanner.paste.PokeScalePasteAccessibilityService
import app.pokescale.scanner.update.GithubApkUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Native PokeScale Launcher Activity + Optional Hybrid WebView Bridge (`window.PokeScaleAndroid`).
 *
 * Provides:
 * 1. `SYSTEM_ALERT_WINDOW` ("Display over other apps" floating HUD bubble)
 * 2. Persistent **Auto-Paste ON / OFF** toggle right in the main app (synced with the floating HUD
 *    and `PokeScalePasteAccessibilityService` — pastes only ONCE per scanned Pokémon when ON)
 * 3. `AccessibilityService` setup ("PokeScale Real-Time Nickname Auto-Paste" inside Pokémon GO)
 * 4. `MediaProjection` ("Start Real-Time Floating Scanner" -> launches Pokémon GO)
 */
class MainActivity : AppCompatActivity() {

    private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var tvOverlayStatus: TextView
    private lateinit var tvAccessibilityStatus: TextView
    private lateinit var switchAutoPaste: SwitchCompat
    private lateinit var switchAppendHexIvs: SwitchCompat
    private lateinit var tvAutoPasteToggleState: TextView
    private lateinit var btnStartStopOverlay: TextView
    private lateinit var tvNamingPreview: TextView
    private var suppressSwitchCallback: Boolean = false

    // GitHub Releases Auto-Update Checker & 1-Tap APK Installer State
    private lateinit var updateCardRoot: LinearLayout
    private lateinit var tvUpdateStatus: TextView
    private lateinit var etGithubRepo: EditText
    private lateinit var pbUpdateDownload: ProgressBar
    private lateinit var btnCheckOrInstallUpdate: TextView
    private lateinit var switchAutoCheckUpdates: SwitchCompat
    private var latestReleaseInfo: GithubApkUpdater.ReleaseUpdateInfo? = null
    private var isUpdateBusy: Boolean = false

    // Manual / What-If Native Calculator State
    private var activeMainTab: String = "scanner"
    private var manualSpeciesCatalog: List<PokemonSpeciesEntry> = emptyList()
    private var manualSelectedSpecies: PokemonSpeciesEntry? = null
    private var manualBaselineSpecies: PokemonSpeciesEntry? = null
    private var manualComparisonMode: String = "species"
    private var manualSizeClass: String = "XXL"
    private var manualCurrentNickname: String = ""
    private var suppressManualWatchers: Boolean = false
    private var manualInitialized: Boolean = false
    private lateinit var tvManualNickname: TextView
    private lateinit var tvManualScore: TextView
    private lateinit var tvManualBreakdown: TextView
    private lateinit var tvManualSpeciesMeta: TextView
    private lateinit var acManualSpeciesView: AutoCompleteTextView
    private lateinit var manualFormOverrideContainer: HorizontalScrollView
    private lateinit var manualFormOverrideRow: LinearLayout
    private lateinit var etManualHeight: EditText
    private lateinit var etManualWeight: EditText
    private lateinit var etManualIvAtk: EditText
    private lateinit var etManualIvDef: EditText
    private lateinit var etManualIvHp: EditText
    private val manualSizeChipViews = LinkedHashMap<String, TextView>()

    private val mediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            val serviceIntent = Intent(this, PokeScaleOverlayService::class.java).apply {
                action = PokeScaleOverlayService.ACTION_START
                putExtra(PokeScaleOverlayService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(PokeScaleOverlayService.EXTRA_RESULT_DATA, data)
            }
            ContextCompat.startForegroundService(this, serviceIntent)
            refreshStatusLabels()
            launchPokemonGoIfInstalled()
        } else {
            Toast.makeText(this, "Screen capture permission cancelled", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val catalog = ShowcaseEngine.loadSpeciesCatalog(this)
        PokeScalePasteAccessibilityService.syncAutoPastePreference(this)

        val rootScroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#F6F7F9"))
            isFillViewport = true
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
        }

        val title = TextView(this).apply {
            text = "PokeScale Native Overlay"
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val subtitle = TextView(this).apply {
            text = "${getInstalledBuildSummary()} · Offline ML Kit OCR + Manual What-If (${catalog.size} species loaded)."
            setTextColor(Color.parseColor("#475569"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, dp(4), 0, dp(12))
        }
        container.addView(title)
        container.addView(subtitle)

        manualSpeciesCatalog = catalog
        val scannerSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val manualSection = buildManualWhatIfSection(catalog).apply {
            visibility = View.GONE
        }

        // Top 2-Mode Switcher: Live Overlay Scanner vs Manual / What-If Calculator
        val modeTabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor("#E2E8F0"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(14)
            }
        }
        val tabBtnScanner = TextView(this).apply {
            text = "Live Overlay"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val tabBtnManual = TextView(this).apply {
            text = "Manual / What-If"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        fun refreshModeTabVisuals() {
            val isScan = activeMainTab == "scanner"
            tabBtnScanner.setTextColor(Color.parseColor(if (isScan) "#0F172A" else "#475569"))
            tabBtnScanner.background = GradientDrawable().apply {
                cornerRadius = dp(9).toFloat()
                setColor(if (isScan) Color.WHITE else Color.TRANSPARENT)
            }
            tabBtnManual.setTextColor(Color.parseColor(if (!isScan) "#0F172A" else "#475569"))
            tabBtnManual.background = GradientDrawable().apply {
                cornerRadius = dp(9).toFloat()
                setColor(if (!isScan) Color.WHITE else Color.TRANSPARENT)
            }
            scannerSection.visibility = if (isScan) View.VISIBLE else View.GONE
            manualSection.visibility = if (!isScan) View.VISIBLE else View.GONE
        }
        tabBtnScanner.setOnClickListener {
            activeMainTab = "scanner"
            refreshModeTabVisuals()
        }
        tabBtnManual.setOnClickListener {
            activeMainTab = "manual"
            refreshModeTabVisuals()
            recalculateManualWhatIf()
        }
        modeTabBar.addView(tabBtnScanner)
        modeTabBar.addView(tabBtnManual)
        container.addView(modeTabBar)

        // In-App GitHub Releases Auto-Update & Update Checker Card
        container.addView(buildGithubUpdateCard())

        // Prominent Main-App Auto-Paste ON / OFF Toggle Card
        val autoPasteToggleCard = createCardLayout()
        val toggleHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val toggleTextColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(12)
            }
        }
        val toggleTitle = TextView(this).apply {
            text = "Auto-Paste Nickname in Pokémon GO"
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
        }
        tvAutoPasteToggleState = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(3), 0, 0)
        }
        toggleTextColumn.addView(toggleTitle)
        toggleTextColumn.addView(tvAutoPasteToggleState)

        switchAutoPaste = SwitchCompat(this).apply {
            isChecked = ShowcaseEngine.isAutoPasteEnabled(this@MainActivity)
            setOnCheckedChangeListener { _, isChecked ->
                if (!suppressSwitchCallback) {
                    applyAutoPasteToggle(isChecked)
                }
            }
        }
        toggleHeaderRow.addView(toggleTextColumn)
        toggleHeaderRow.addView(switchAutoPaste)
        autoPasteToggleCard.setOnClickListener {
            switchAutoPaste.isChecked = !switchAutoPaste.isChecked
        }
        autoPasteToggleCard.addView(toggleHeaderRow)
        scannerSection.addView(autoPasteToggleCard)

        // Step 1 Card: Display Over Other Apps
        val step1Card = createCardLayout()
        tvOverlayStatus = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val btnGrantOverlay = createActionButton("1. Grant Floating Overlay Permission", "#1E293B") {
            openOverlayPermissionSettings()
        }
        step1Card.addView(tvOverlayStatus)
        step1Card.addView(btnGrantOverlay)
        scannerSection.addView(step1Card)

        // Step 2 Card: Real-Time Auto-Paste Accessibility Service
        val step2Card = createCardLayout()
        tvAccessibilityStatus = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val step2Hint = TextView(this).apply {
            text = "Pastes each unique X####NameHEX string ONLY ONCE when you open Pokémon GO's rename box. Turn off Auto-Paste above anytime for 100% manual clipboard mode."
            setTextColor(Color.parseColor("#64748B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(4), 0, dp(10))
        }
        val btnEnableA11y = createActionButton("2. Enable Accessibility Service", "#1E293B") {
            openAccessibilitySettings()
        }
        step2Card.addView(tvAccessibilityStatus)
        step2Card.addView(step2Hint)
        step2Card.addView(btnEnableA11y)
        scannerSection.addView(step2Card)

        // Step 3 Primary Launch Button: Start Real-Time Scanner + Switch to Pokémon GO
        btnStartStopOverlay = createActionButton("Start Real-Time Scanner & Open Pokémon GO", "#2563EB") {
            if (PokeScaleOverlayService.isRunning) {
                stopOverlayService()
            } else {
                requestAndStartOverlay()
            }
        }
        scannerSection.addView(btnStartStopOverlay)
        container.addView(scannerSection)
        container.addView(manualSection)
        refreshModeTabVisuals()

        // Native Naming Convention Card (XXL Symbol Selector + Live Preview)
        val namingCard = createCardLayout().apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(16)
        }
        val namingTitle = TextView(this).apply {
            text = "Nickname Format & Hex IVs (12-char limit)"
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
        }
        tvNamingPreview = TextView(this).apply {
            setTextColor(Color.parseColor("#2563EB"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.MONOSPACE
            setPadding(0, dp(6), 0, dp(10))
        }
        val hexIvRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        val hexIvLabel = TextView(this).apply {
            text = "Append Hex IVs / 4* at end (9/14/12 → 9EC, 100% → 4*)"
            setTextColor(Color.parseColor("#334155"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(10)
            }
        }
        switchAppendHexIvs = SwitchCompat(this).apply {
            isChecked = ShowcaseEngine.loadNamingPreferences(this@MainActivity).appendHexIvs
            setOnCheckedChangeListener { _, isChecked ->
                if (!suppressSwitchCallback) {
                    val curPrefs = ShowcaseEngine.loadNamingPreferences(this@MainActivity)
                    saveNamingPreferences(curPrefs.xxlSymbol, isChecked)
                    PokeScaleOverlayService.refreshOverlayPrefsOnMainThread()
                    refreshNamingPreview()
                }
            }
        }
        hexIvRow.addView(hexIvLabel)
        hexIvRow.addView(switchAppendHexIvs)

        val symbolRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val symbols = listOf("X", "♛", "★", "▲", "Ω")
        for (sym in symbols) {
            val chip = TextView(this).apply {
                text = sym
                setTextColor(Color.parseColor("#0F172A"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = GradientDrawable().apply {
                    cornerRadius = dp(10).toFloat()
                    setColor(Color.parseColor("#F1F5F9"))
                    setStroke(dp(1), Color.parseColor("#CBD5E1"))
                }
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(6)
                }
                setOnClickListener {
                    val curPrefs = ShowcaseEngine.loadNamingPreferences(this@MainActivity)
                    saveNamingPreferences(sym, curPrefs.appendHexIvs)
                    PokeScaleOverlayService.refreshOverlayPrefsOnMainThread()
                    refreshNamingPreview()
                }
            }
            symbolRow.addView(chip)
        }
        namingCard.addView(namingTitle)
        namingCard.addView(tvNamingPreview)
        namingCard.addView(hexIvRow)
        namingCard.addView(symbolRow)
        container.addView(namingCard)

        rootScroll.addView(container)
        setContentView(rootScroll)
        refreshStatusLabels()
        refreshNamingPreview()

        if (GithubApkUpdater.shouldRunStartupAutoCheck(this)) {
            GithubApkUpdater.markAutoChecked(this)
            performGithubUpdateCheck(manual = false)
        }
    }

    private fun buildGithubUpdateCard(): LinearLayout {
        val card = createCardLayout()
        updateCardRoot = card

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleView = TextView(this).apply {
            text = "GitHub Releases Auto-Update"
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val autoLbl = TextView(this).apply {
            text = "Auto-check"
            setTextColor(Color.parseColor("#64748B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(0, 0, dp(4), 0)
        }
        switchAutoCheckUpdates = SwitchCompat(this).apply {
            isChecked = GithubApkUpdater.isAutoCheckEnabled(this@MainActivity)
            setOnCheckedChangeListener { _, checked ->
                GithubApkUpdater.setAutoCheckEnabled(this@MainActivity, checked)
            }
        }
        headerRow.addView(titleView)
        headerRow.addView(autoLbl)
        headerRow.addView(switchAutoCheckUpdates)

        val effectiveRepo = GithubApkUpdater.getEffectiveRepo(this)
        val (verName, verCode) = getInstalledVersionPair()
        tvUpdateStatus = TextView(this).apply {
            text = if (effectiveRepo.isNotEmpty()) {
                "Repo: $effectiveRepo · Installed v$verName (#$verCode)"
            } else {
                "Enter your GitHub owner/repo below to pull signed APK updates directly"
            }
            setTextColor(Color.parseColor("#475569"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(4), 0, dp(8))
        }

        pbUpdateDownload = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }

        etGithubRepo = EditText(this).apply {
            setText(effectiveRepo)
            hint = "owner/repo (e.g. sportsfan986/pokescale)"
            setHintTextColor(Color.parseColor("#94A3B8"))
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.MONOSPACE
            setSingleLine(true)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = createInputBorderDrawable()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
            addTextChangedListener(simpleWatcher { raw ->
                GithubApkUpdater.saveRepoOverride(this@MainActivity, raw)
                latestReleaseInfo = null
                refreshUpdateButtonAppearance()
            })
        }

        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        btnCheckOrInstallUpdate = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(11), dp(12), dp(11))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
            setOnClickListener {
                if (isUpdateBusy) return@setOnClickListener
                val info = latestReleaseInfo
                if (info != null && info.isUpdateAvailable && !info.apkDownloadUrl.isNullOrBlank()) {
                    performDownloadAndInstallUpdate(info)
                } else {
                    performGithubUpdateCheck(manual = true)
                }
            }
        }
        val btnReleasesWeb = TextView(this).apply {
            text = "Releases ↗"
            setTextColor(Color.parseColor("#334155"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(11), dp(12), dp(11))
            background = GradientDrawable().apply {
                cornerRadius = dp(11).toFloat()
                setColor(Color.parseColor("#F1F5F9"))
                setStroke(dp(1), Color.parseColor("#CBD5E1"))
            }
            setOnClickListener {
                val repo = GithubApkUpdater.normalizeRepoSlug(etGithubRepo.text.toString())
                    .ifEmpty { GithubApkUpdater.getEffectiveRepo(this@MainActivity) }
                if (repo.isEmpty()) {
                    Toast.makeText(this@MainActivity, "Enter owner/repo first", Toast.LENGTH_SHORT).show()
                } else {
                    val url = latestReleaseInfo?.htmlUrl ?: "https://github.com/$repo/releases"
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                }
            }
        }
        actionRow.addView(btnCheckOrInstallUpdate)
        actionRow.addView(btnReleasesWeb)

        card.addView(headerRow)
        card.addView(tvUpdateStatus)
        card.addView(pbUpdateDownload)
        card.addView(etGithubRepo)
        card.addView(actionRow)
        refreshUpdateButtonAppearance()
        return card
    }

    private fun refreshUpdateButtonAppearance() {
        if (!::btnCheckOrInstallUpdate.isInitialized) return
        val info = latestReleaseInfo
        val hasDirectUpdate = info != null && info.isUpdateAvailable && !info.apkDownloadUrl.isNullOrBlank()
        btnCheckOrInstallUpdate.text = when {
            isUpdateBusy -> "Working…"
            hasDirectUpdate -> "Download & Install v${info!!.remoteVersionName}"
            else -> "Check GitHub for Updates"
        }
        btnCheckOrInstallUpdate.background = GradientDrawable().apply {
            cornerRadius = dp(11).toFloat()
            setColor(
                Color.parseColor(
                    when {
                        isUpdateBusy -> "#64748B"
                        hasDirectUpdate -> "#059669"
                        else -> "#0F172A"
                    }
                )
            )
        }
        updateCardRoot.background = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(Color.WHITE)
            setStroke(
                dp(if (hasDirectUpdate) 2 else 1),
                Color.parseColor(if (hasDirectUpdate) "#10B981" else "#E2E8F0")
            )
        }
    }

    private fun performGithubUpdateCheck(manual: Boolean) {
        if (isUpdateBusy) return
        val typedRepo = etGithubRepo.text.toString().trim()
        val effectiveRepo = if (typedRepo.isNotEmpty()) {
            GithubApkUpdater.saveRepoOverride(this, typedRepo)
        } else {
            GithubApkUpdater.getEffectiveRepo(this)
        }
        if (effectiveRepo.isEmpty()) {
            if (manual) {
                tvUpdateStatus.text = "Enter your GitHub repository as owner/repo first."
                tvUpdateStatus.setTextColor(Color.parseColor("#B45309"))
            }
            return
        }

        val (installedVerName, installedVerCode) = getInstalledVersionPair()
        isUpdateBusy = true
        pbUpdateDownload.visibility = View.GONE
        tvUpdateStatus.text = "Checking github.com/$effectiveRepo/releases/latest…"
        tvUpdateStatus.setTextColor(Color.parseColor("#475569"))
        refreshUpdateButtonAppearance()

        activityScope.launch {
            val res = GithubApkUpdater.checkLatestRelease(
                repoSlugInput = effectiveRepo,
                installedVersionName = installedVerName,
                installedVersionCode = installedVerCode
            )
            isUpdateBusy = false
            res.onSuccess { info ->
                latestReleaseInfo = info
                val remoteCodeStr = info.remoteVersionCode?.let { " (#$it)" }.orEmpty()
                if (info.isUpdateAvailable) {
                    tvUpdateStatus.text = if (info.apkDownloadUrl != null) {
                        "Update available: v${info.remoteVersionName}$remoteCodeStr · Tap below for 1-tap in-place update"
                    } else {
                        "New release ${info.tagName} found · Tap 'Releases ↗' to view assets"
                    }
                    tvUpdateStatus.setTextColor(Color.parseColor("#059669"))
                } else {
                    tvUpdateStatus.text = "Up to date · Latest GitHub Release is v${info.remoteVersionName}$remoteCodeStr"
                    tvUpdateStatus.setTextColor(Color.parseColor("#475569"))
                }
            }.onFailure { err ->
                if (manual) {
                    tvUpdateStatus.text = err.message ?: "Could not reach GitHub Releases."
                    tvUpdateStatus.setTextColor(Color.parseColor("#B45309"))
                } else {
                    tvUpdateStatus.text = "Repo: $effectiveRepo · Installed v$installedVerName (#$installedVerCode)"
                    tvUpdateStatus.setTextColor(Color.parseColor("#475569"))
                }
            }
            refreshUpdateButtonAppearance()
        }
    }

    private fun performDownloadAndInstallUpdate(info: GithubApkUpdater.ReleaseUpdateInfo) {
        val apkUrl = info.apkDownloadUrl ?: return
        if (isUpdateBusy) return
        isUpdateBusy = true
        pbUpdateDownload.progress = 0
        pbUpdateDownload.visibility = View.VISIBLE
        tvUpdateStatus.text = "Downloading ${info.apkFileName ?: "PokeScale.apk"}… 0%"
        tvUpdateStatus.setTextColor(Color.parseColor("#2563EB"))
        refreshUpdateButtonAppearance()

        activityScope.launch {
            val dl = GithubApkUpdater.downloadReleaseApk(this@MainActivity, apkUrl) { pct ->
                pbUpdateDownload.progress = pct
                tvUpdateStatus.text = "Downloading ${info.apkFileName ?: "PokeScale.apk"}… $pct%"
            }
            isUpdateBusy = false
            pbUpdateDownload.visibility = View.GONE
            dl.onSuccess { apkFile ->
                when (GithubApkUpdater.launchPackageInstaller(this@MainActivity, apkFile)) {
                    GithubApkUpdater.InstallResult.LAUNCHED_SYSTEM_INSTALLER -> {
                        tvUpdateStatus.text = "Confirm Android's Update prompt to install v${info.remoteVersionName} in place."
                        tvUpdateStatus.setTextColor(Color.parseColor("#059669"))
                    }
                    GithubApkUpdater.InstallResult.NEEDS_UNKNOWN_SOURCES_PERMISSION -> {
                        tvUpdateStatus.text = "Allow 'Install unknown apps' for PokeScale once — installer will open automatically on return."
                        tvUpdateStatus.setTextColor(Color.parseColor("#B45309"))
                    }
                    GithubApkUpdater.InstallResult.ERROR -> {
                        tvUpdateStatus.text = "Could not launch Android Package Installer — tap 'Releases ↗' to install via browser."
                        tvUpdateStatus.setTextColor(Color.parseColor("#DC2626"))
                    }
                }
            }.onFailure { err ->
                tvUpdateStatus.text = err.message ?: "APK download failed."
                tvUpdateStatus.setTextColor(Color.parseColor("#DC2626"))
            }
            refreshUpdateButtonAppearance()
        }
    }

    private fun applyAutoPasteToggle(enabled: Boolean) {
        PokeScalePasteAccessibilityService.setAutoPastePreference(this, enabled)
        PokeScaleOverlayService.refreshOverlayPrefsOnMainThread()
        refreshStatusLabels()
    }

    private fun saveNamingPreferences(symbol: String, appendHexIvs: Boolean) {
        val safeSym = symbol.replace("\\", "\\\\").replace("\"", "\\\"")
        val json = """{"maxLength":12,"scoreDigits":4,"order":"symbol-score-name","separator":"","lettersOnly":true,"nameCase":"title","appendHexIvs":$appendHexIvs,"symbols":{"XXL":"$safeSym","XL":"","Normal":"","XS":"","XXS":""}}"""
        getSharedPreferences("pokescale_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("naming_config_json", json)
            .apply()
    }

    private fun refreshNamingPreview() {
        val prefs = ShowcaseEngine.loadNamingPreferences(this)
        suppressSwitchCallback = true
        switchAppendHexIvs.isChecked = prefs.appendHexIvs
        suppressSwitchCallback = false
        val sample = ShowcaseEngine.formatShowcaseNickname(
            speciesName = "Pidgey",
            sizeClass = "XXL",
            totalScore = 1077,
            config = prefs,
            ivAttack = 9,
            ivDefense = 14,
            ivHp = 12,
            includeHexIvs = true
        )
        tvNamingPreview.text = "Preview: $sample (${sample.length}/12)"
        if (manualInitialized) {
            recalculateManualWhatIf()
        }
    }

    private fun buildManualWhatIfSection(catalog: List<PokemonSpeciesEntry>): LinearLayout {
        val defaultSp = catalog.firstOrNull { it.name.equals("Pidgeot", ignoreCase = true) }
            ?: catalog.firstOrNull()
        val defaultBaseRef = catalog.firstOrNull { it.name.equals("Wailord", ignoreCase = true) }
            ?: catalog.firstOrNull()
        manualSelectedSpecies = defaultSp
        manualBaselineSpecies = defaultBaseRef

        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        // 1. Live Result Dark Readout Card
        val resultCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(Color.parseColor("#0F172A"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(12)
            }
        }
        val resultTopRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tvManualNickname = TextView(this).apply {
            text = "X1084PidgEFF"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.MONOSPACE
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        tvManualScore = TextView(this).apply {
            text = "1,084 pts"
            setTextColor(Color.parseColor("#FBBF24"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.DEFAULT_BOLD
        }
        resultTopRow.addView(tvManualNickname)
        resultTopRow.addView(tvManualScore)

        tvManualBreakdown = TextView(this).apply {
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(6), 0, dp(10))
        }
        val btnCopyManual = createActionButton("Copy What-If Nickname", "#2563EB") {
            if (manualCurrentNickname.isNotEmpty()) {
                val cb = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cb.setPrimaryClip(ClipData.newPlainText("PokeScale Nickname", manualCurrentNickname))
                Toast.makeText(this, "Copied $manualCurrentNickname", Toast.LENGTH_SHORT).show()
            }
        }
        resultCard.addView(resultTopRow)
        resultCard.addView(tvManualBreakdown)
        resultCard.addView(btnCopyManual)
        wrapper.addView(resultCard)

        // 2. Species Search + Normalization Mode + Measurements Card
        val formCard = createCardLayout()
        val speciesNames = catalog.map { it.name }
        val speciesAdapter = ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, speciesNames)

        val lblSpecies = TextView(this).apply {
            text = "Pokémon Species (${catalog.size} in offline DB)"
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val acSpecies = AutoCompleteTextView(this).apply {
            setAdapter(speciesAdapter)
            threshold = 1
            setText(defaultSp?.name ?: "Pidgeot", false)
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setSingleLine(true)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = createInputBorderDrawable()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
            }
        }
        acManualSpeciesView = acSpecies
        manualFormOverrideRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        manualFormOverrideContainer = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            setPadding(0, dp(6), 0, dp(2))
            addView(manualFormOverrideRow)
        }
        tvManualSpeciesMeta = TextView(this).apply {
            setTextColor(Color.parseColor("#64748B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.MONOSPACE
            setPadding(0, dp(4), 0, dp(10))
        }
        formCard.addView(lblSpecies)
        formCard.addView(acSpecies)
        formCard.addView(manualFormOverrideContainer)
        formCard.addView(tvManualSpeciesMeta)

        // Single Species vs Type / Baseline Mode Toggle
        val normModeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(3), dp(3), dp(3), dp(3))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#F1F5F9"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(10)
            }
        }
        val btnSingleMode = TextView(this).apply {
            text = "Single Species"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(8), dp(8), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnBaselineMode = TextView(this).apply {
            text = "Type / Baseline"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(8), dp(8), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val baselineBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, 0, 0, dp(10))
        }
        val lblBaseline = TextView(this).apply {
            text = "Category Reference Baseline Species"
            setTextColor(Color.parseColor("#334155"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val acBaseline = AutoCompleteTextView(this).apply {
            setAdapter(ArrayAdapter(this@MainActivity, android.R.layout.simple_dropdown_item_1line, speciesNames))
            threshold = 1
            setText(defaultBaseRef?.name ?: "Wailord", false)
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setSingleLine(true)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = createInputBorderDrawable()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(4)
            }
        }
        baselineBox.addView(lblBaseline)
        baselineBox.addView(acBaseline)

        fun refreshNormVisuals() {
            val isSingle = manualComparisonMode == "species"
            btnSingleMode.setTextColor(Color.parseColor(if (isSingle) "#0F172A" else "#64748B"))
            btnSingleMode.background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(if (isSingle) Color.WHITE else Color.TRANSPARENT)
            }
            btnBaselineMode.setTextColor(Color.parseColor(if (!isSingle) "#0F172A" else "#64748B"))
            btnBaselineMode.background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(if (!isSingle) Color.WHITE else Color.TRANSPARENT)
            }
            baselineBox.visibility = if (!isSingle) View.VISIBLE else View.GONE
        }
        btnSingleMode.setOnClickListener {
            manualComparisonMode = "species"
            refreshNormVisuals()
            recalculateManualWhatIf()
        }
        btnBaselineMode.setOnClickListener {
            manualComparisonMode = "baseline"
            refreshNormVisuals()
            recalculateManualWhatIf()
        }
        normModeRow.addView(btnSingleMode)
        normModeRow.addView(btnBaselineMode)
        formCard.addView(normModeRow)
        formCard.addView(baselineBox)
        refreshNormVisuals()

        // 1-Tap What-If Quick-Fill Scenarios
        val lblScenarios = TextView(this).apply {
            text = "What-If Quick Fill"
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val scenarioRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
                bottomMargin = dp(10)
            }
        }
        val scenarios = listOf(
            "Min XXL" to "min-xxl",
            "Avg XXL" to "avg-xxl",
            "Max 100%" to "max-hundo",
            "Max Norm" to "max-normal"
        )
        for ((idx, pair) in scenarios.withIndex()) {
            val (btnText, code) = pair
            val chip = TextView(this).apply {
                text = btnText
                setTextColor(Color.parseColor(if (code == "max-hundo") "#78350F" else "#1E293B"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(6), dp(9), dp(6), dp(9))
                background = GradientDrawable().apply {
                    cornerRadius = dp(9).toFloat()
                    setColor(Color.parseColor(if (code == "max-hundo") "#FEF3C7" else "#F8FAFC"))
                    setStroke(dp(1), Color.parseColor(if (code == "max-hundo") "#FCD34D" else "#CBD5E1"))
                }
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < scenarios.lastIndex) marginEnd = dp(5)
                }
                setOnClickListener { applyManualWhatIfScenario(code) }
            }
            scenarioRow.addView(chip)
        }
        formCard.addView(lblScenarios)
        formCard.addView(scenarioRow)

        // Size Class Selector Row
        val lblSize = TextView(this).apply {
            text = "Size Classification"
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val sizeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
                bottomMargin = dp(10)
            }
        }
        manualSizeChipViews.clear()
        val sizeClasses = listOf("XXL", "XL", "Normal", "XS", "XXS")
        for ((idx, sc) in sizeClasses.withIndex()) {
            val chip = TextView(this).apply {
                text = sc
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(6), dp(9), dp(6), dp(9))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < sizeClasses.lastIndex) marginEnd = dp(5)
                }
                setOnClickListener {
                    manualSizeClass = sc
                    refreshManualSizeChips()
                    recalculateManualWhatIf()
                }
            }
            manualSizeChipViews[sc] = chip
            sizeRow.addView(chip)
        }
        formCard.addView(lblSize)
        formCard.addView(sizeRow)

        // Height (m) + Weight (kg) Row
        val hwRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(10)
            }
        }
        val hCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
        }
        val wCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val lblH = TextView(this).apply {
            text = "Height (m)"
            setTextColor(Color.parseColor("#334155"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
        }
        etManualHeight = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText("2.47")
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.MONOSPACE
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = createInputBorderDrawable()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }
        hCol.addView(lblH)
        hCol.addView(etManualHeight)

        val lblW = TextView(this).apply {
            text = "Weight (kg)"
            setTextColor(Color.parseColor("#334155"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
        }
        etManualWeight = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText("61.79")
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.MONOSPACE
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = createInputBorderDrawable()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }
        wCol.addView(lblW)
        wCol.addView(etManualWeight)
        hwRow.addView(hCol)
        hwRow.addView(wCol)
        formCard.addView(hwRow)

        // IVs (0-15) Row + Quick IV Presets
        val ivHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        }
        val lblIvs = TextView(this).apply {
            text = "IVs (Atk / Def / HP · 0–15)"
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        ivHeaderRow.addView(lblIvs)
        for ((ivLbl, ivVal) in listOf("100%" to 15, "10/10/10" to 10, "0" to 0)) {
            val btnIv = TextView(this).apply {
                text = ivLbl
                setTextColor(Color.parseColor("#334155"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(8), dp(5), dp(8), dp(5))
                background = GradientDrawable().apply {
                    cornerRadius = dp(7).toFloat()
                    setColor(Color.parseColor("#F1F5F9"))
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = dp(5) }
                setOnClickListener {
                    suppressManualWatchers = true
                    etManualIvAtk.setText(ivVal.toString())
                    etManualIvDef.setText(ivVal.toString())
                    etManualIvHp.setText(ivVal.toString())
                    suppressManualWatchers = false
                    recalculateManualWhatIf()
                }
            }
            ivHeaderRow.addView(btnIv)
        }
        formCard.addView(ivHeaderRow)

        val ivInputsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        fun createIvBox(initial: String, hasEndMargin: Boolean): EditText =
            EditText(this).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                setText(initial)
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#0F172A"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = Typeface.MONOSPACE
                setPadding(dp(8), dp(9), dp(8), dp(9))
                background = createInputBorderDrawable()
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (hasEndMargin) marginEnd = dp(6)
                }
            }
        etManualIvAtk = createIvBox("14", true)
        etManualIvDef = createIvBox("15", true)
        etManualIvHp = createIvBox("15", false)
        ivInputsRow.addView(etManualIvAtk)
        ivInputsRow.addView(etManualIvDef)
        ivInputsRow.addView(etManualIvHp)
        formCard.addView(ivInputsRow)

        wrapper.addView(formCard)

        // Wire Listeners
        acSpecies.setOnItemClickListener { parent, _, pos, _ ->
            val pickedName = parent.getItemAtPosition(pos)?.toString().orEmpty()
            val found = catalog.firstOrNull { it.name.equals(pickedName, ignoreCase = true) }
            if (found != null) {
                val oldBaseH = manualSelectedSpecies?.baseHeight ?: 1.5
                val oldBaseW = manualSelectedSpecies?.baseWeight ?: 39.5
                val curH = etManualHeight.text.toString().toDoubleOrNull() ?: (oldBaseH * 1.62)
                val curW = etManualWeight.text.toString().toDoubleOrNull() ?: (oldBaseW * 1.85)
                val hRatio = if (oldBaseH > 0.0) curH / oldBaseH else 1.62
                val wRatio = if (oldBaseW > 0.0) curW / oldBaseW else 1.85
                manualSelectedSpecies = found
                suppressManualWatchers = true
                etManualHeight.setText(String.format(Locale.US, "%.2f", found.baseHeight * hRatio))
                etManualWeight.setText(String.format(Locale.US, "%.2f", found.baseWeight * wRatio))
                suppressManualWatchers = false
                recalculateManualWhatIf()
            }
        }
        acSpecies.addTextChangedListener(simpleWatcher { raw ->
            val found = catalog.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) }
            if (found != null && found != manualSelectedSpecies) {
                manualSelectedSpecies = found
            }
            recalculateManualWhatIf()
        })
        acBaseline.setOnItemClickListener { parent, _, pos, _ ->
            val pickedName = parent.getItemAtPosition(pos)?.toString().orEmpty()
            manualBaselineSpecies = catalog.firstOrNull { it.name.equals(pickedName, ignoreCase = true) }
            recalculateManualWhatIf()
        }
        acBaseline.addTextChangedListener(simpleWatcher { raw ->
            val found = catalog.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) }
            if (found != null) {
                manualBaselineSpecies = found
                recalculateManualWhatIf()
            }
        })

        etManualHeight.addTextChangedListener(simpleWatcher { raw ->
            if (suppressManualWatchers) return@simpleWatcher
            val hVal = raw.toDoubleOrNull() ?: 0.0
            val sp = manualSelectedSpecies
            if (hVal > 0.0 && sp != null && sp.baseHeight > 0.0) {
                val ratio = hVal / sp.baseHeight
                manualSizeClass = when {
                    ratio >= sp.xxlThresholdRatio -> "XXL"
                    ratio >= 1.25 -> "XL"
                    ratio <= 0.50 -> "XXS"
                    ratio <= 0.75 -> "XS"
                    else -> "Normal"
                }
                refreshManualSizeChips()
            }
            recalculateManualWhatIf()
        })
        etManualWeight.addTextChangedListener(simpleWatcher {
            if (!suppressManualWatchers) recalculateManualWhatIf()
        })
        val ivWatcher = simpleWatcher {
            if (!suppressManualWatchers) recalculateManualWhatIf()
        }
        etManualIvAtk.addTextChangedListener(ivWatcher)
        etManualIvDef.addTextChangedListener(ivWatcher)
        etManualIvHp.addTextChangedListener(ivWatcher)

        manualInitialized = true
        refreshManualSizeChips()
        recalculateManualWhatIf()
        return wrapper
    }

    private fun applyManualWhatIfScenario(code: String) {
        val sp = manualSelectedSpecies ?: manualSpeciesCatalog.firstOrNull() ?: return
        val baseH = if (sp.baseHeight > 0.0) sp.baseHeight else 1.0
        val baseW = if (sp.baseWeight > 0.0) sp.baseWeight else 10.0
        val k = if (sp.xxlMaxRatio > 0.0) sp.xxlMaxRatio else 1.75
        val mid = (1.5 + k) / 2.0

        suppressManualWatchers = true
        when (code) {
            "min-xxl" -> {
                etManualHeight.setText(String.format(Locale.US, "%.2f", baseH * 1.50))
                etManualWeight.setText(String.format(Locale.US, "%.2f", baseW * 1.50))
                manualSizeClass = "XXL"
            }
            "avg-xxl" -> {
                etManualHeight.setText(String.format(Locale.US, "%.2f", baseH * mid))
                etManualWeight.setText(String.format(Locale.US, "%.2f", baseW * (mid + 0.25)))
                manualSizeClass = "XXL"
            }
            "max-hundo" -> {
                etManualHeight.setText(String.format(Locale.US, "%.3f", baseH * k).trimEnd('0').trimEnd('.'))
                etManualWeight.setText(String.format(Locale.US, "%.3f", baseW * (k + 0.5)).trimEnd('0').trimEnd('.'))
                etManualIvAtk.setText("15")
                etManualIvDef.setText("15")
                etManualIvHp.setText("15")
                manualSizeClass = "XXL"
            }
            else -> {
                etManualHeight.setText(String.format(Locale.US, "%.2f", baseH * 1.49))
                etManualWeight.setText(String.format(Locale.US, "%.2f", baseW * 1.49))
                manualSizeClass = "Normal"
            }
        }
        suppressManualWatchers = false
        refreshManualSizeChips()
        recalculateManualWhatIf()
    }

    private fun refreshManualSizeChips() {
        for ((sc, chip) in manualSizeChipViews) {
            val active = sc == manualSizeClass
            val isXxl = sc == "XXL"
            chip.setTextColor(
                Color.parseColor(
                    when {
                        active -> "#FFFFFF"
                        else -> "#475569"
                    }
                )
            )
            chip.background = GradientDrawable().apply {
                cornerRadius = dp(9).toFloat()
                setColor(
                    Color.parseColor(
                        when {
                            active && isXxl -> "#F59E0B"
                            active -> "#0F172A"
                            else -> "#F1F5F9"
                        }
                    )
                )
            }
        }
    }

    private fun refreshManualFormOverrideChips(speciesName: String) {
        if (!::manualFormOverrideContainer.isInitialized) return
        val variants = ShowcaseEngine.getFormVariants(manualSpeciesCatalog, speciesName)
        manualFormOverrideRow.removeAllViews()
        if (variants.size <= 1) {
            manualFormOverrideContainer.visibility = View.GONE
            return
        }
        manualFormOverrideContainer.visibility = View.VISIBLE
        val lbl = TextView(this).apply {
            text = "Form:"
            setTextColor(Color.parseColor("#475569"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, dp(6), 0)
        }
        manualFormOverrideRow.addView(lbl)
        for (variant in variants) {
            val isActive = variant.name.equals(speciesName.trim(), ignoreCase = true) ||
                (!speciesName.contains("(") && !variant.name.contains("("))
            val chip = TextView(this).apply {
                text = ShowcaseEngine.formatFormChipLabel(variant.name)
                setTextColor(Color.parseColor(if (isActive) "#FFFFFF" else "#1E293B"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(10), dp(5), dp(10), dp(5))
                background = GradientDrawable().apply {
                    cornerRadius = dp(8).toFloat()
                    setColor(Color.parseColor(if (isActive) "#2563EB" else "#F1F5F9"))
                    setStroke(dp(1), Color.parseColor(if (isActive) "#2563EB" else "#CBD5E1"))
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(5) }
                setOnClickListener {
                    manualSelectedSpecies = variant
                    suppressManualWatchers = true
                    acManualSpeciesView.setText(variant.name, false)
                    suppressManualWatchers = false
                    recalculateManualWhatIf()
                }
            }
            manualFormOverrideRow.addView(chip)
        }
    }

    private fun recalculateManualWhatIf() {
        if (!manualInitialized) return
        val sp = manualSelectedSpecies ?: manualSpeciesCatalog.firstOrNull()
        val spName = sp?.name ?: "Pidgeot"
        refreshManualFormOverrideChips(spName)
        val speciesBaseH = sp?.baseHeight ?: 1.5
        val speciesBaseW = sp?.baseWeight ?: 39.5
        val speciesK = sp?.xxlMaxRatio ?: 1.75

        val refSp = if (manualComparisonMode == "baseline") manualBaselineSpecies else sp
        val effBaseH = refSp?.baseHeight ?: speciesBaseH
        val effBaseW = refSp?.baseWeight ?: speciesBaseW
        val effK = refSp?.xxlMaxRatio ?: speciesK

        val hVal = etManualHeight.text.toString().toDoubleOrNull() ?: 0.0
        val wVal = etManualWeight.text.toString().toDoubleOrNull() ?: 0.0
        val atk = (etManualIvAtk.text.toString().toIntOrNull() ?: 0).coerceIn(0, 15)
        val def = (etManualIvDef.text.toString().toIntOrNull() ?: 0).coerceIn(0, 15)
        val hp = (etManualIvHp.text.toString().toIntOrNull() ?: 0).coerceIn(0, 15)

        tvManualSpeciesMeta.text = String.format(
            Locale.US,
            "Base %.2fm · %.2fkg · XXL max %.2f×%s",
            speciesBaseH,
            speciesBaseW,
            speciesK,
            if (manualComparisonMode == "baseline" && refSp != null) " · Ref ${refSp.name}" else ""
        )

        val score = ShowcaseEngine.calculateShowcaseScore(
            heightM = hVal,
            weightKg = wVal,
            baseHeight = effBaseH,
            baseWeight = effBaseW,
            xxlMaxRatio = effK,
            sizeClass = manualSizeClass,
            ivAttack = atk,
            ivDefense = def,
            ivHp = hp
        )
        val prefs = ShowcaseEngine.loadNamingPreferences(this)
        val nick = ShowcaseEngine.formatShowcaseNickname(
            speciesName = spName,
            sizeClass = manualSizeClass,
            totalScore = score.totalScore,
            config = prefs,
            ivAttack = atk,
            ivDefense = def,
            ivHp = hp,
            includeHexIvs = true
        )
        manualCurrentNickname = nick
        tvManualNickname.text = nick
        tvManualScore.text = String.format(Locale.US, "%,d pts", score.totalScore)
        tvManualBreakdown.text =
            "H ${score.heightPoints} · W ${score.weightPoints} · IV ${score.ivPoints} · XXL +${score.xxlBonus} (Range ${score.minScore}–${score.maxScore})"
    }

    private fun createInputBorderDrawable(): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            setColor(Color.WHITE)
            setStroke(dp(1), Color.parseColor("#CBD5E1"))
        }

    private fun simpleWatcher(afterChange: (String) -> Unit): TextWatcher =
        object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                afterChange(s?.toString().orEmpty())
            }
        }

    override fun onResume() {
        super.onResume()
        refreshStatusLabels()
        refreshNamingPreview()

        val pendingApk = GithubApkUpdater.pendingDownloadedApk
        if (pendingApk != null && pendingApk.exists()) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || packageManager.canRequestPackageInstalls()) {
                val res = GithubApkUpdater.launchPackageInstaller(this, pendingApk)
                if (res == GithubApkUpdater.InstallResult.LAUNCHED_SYSTEM_INSTALLER && ::tvUpdateStatus.isInitialized) {
                    tvUpdateStatus.text = "Launching Android Package Installer for downloaded update…"
                    tvUpdateStatus.setTextColor(Color.parseColor("#059669"))
                }
            }
        }
    }

    override fun onDestroy() {
        activityScope.cancel()
        super.onDestroy()
    }

    private fun requestAndStartOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(
                this,
                "Enable 'Display over other apps' for PokeScale first",
                Toast.LENGTH_LONG
            ).show()
            openOverlayPermissionSettings()
            return
        }
        val mpManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjectionLauncher.launch(mpManager.createScreenCaptureIntent())
    }

    private fun stopOverlayService() {
        val stopIntent = Intent(this, PokeScaleOverlayService::class.java).apply {
            action = PokeScaleOverlayService.ACTION_STOP
        }
        startService(stopIntent)
        refreshStatusLabels()
    }

    private fun openOverlayPermissionSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        startActivity(intent)
    }

    private fun openAccessibilitySettings() {
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    private fun isAccessibilityPasteEnabled(): Boolean {
        if (PokeScalePasteAccessibilityService.instance != null) return true
        val expected = "$packageName/${PokeScalePasteAccessibilityService::class.java.canonicalName}"
        val enabledServices = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()
        return enabledServices.contains(expected, ignoreCase = true)
    }

    private fun launchPokemonGoIfInstalled() {
        val launchIntent = packageManager.getLaunchIntentForPackage("com.nianticlabs.pokemongo")
        if (launchIntent != null) {
            startActivity(launchIntent)
        }
    }

    private fun refreshStatusLabels() {
        val autoPasteOn = ShowcaseEngine.isAutoPasteEnabled(this)
        suppressSwitchCallback = true
        switchAutoPaste.isChecked = autoPasteOn
        suppressSwitchCallback = false

        tvAutoPasteToggleState.text = if (autoPasteOn) {
            "ON · Auto-pastes once per unique name"
        } else {
            "OFF · Copies to clipboard only (auto-paste disabled)"
        }
        tvAutoPasteToggleState.setTextColor(
            Color.parseColor(if (autoPasteOn) "#059669" else "#64748B")
        )

        val overlayOk = Settings.canDrawOverlays(this)
        tvOverlayStatus.text = if (overlayOk) {
            "Floating HUD Permission: Granted ✓"
        } else {
            "Floating HUD Permission: Required"
        }
        tvOverlayStatus.setTextColor(
            Color.parseColor(if (overlayOk) "#059669" else "#B45309")
        )

        val a11yOk = isAccessibilityPasteEnabled()
        tvAccessibilityStatus.text = when {
            a11yOk && autoPasteOn -> "Accessibility Service: Enabled ✓ (1× per unique name)"
            a11yOk && !autoPasteOn -> "Accessibility Service: Enabled (Paused — Auto-Paste OFF)"
            else -> "Accessibility Service: Not enabled (Clipboard auto-copy active)"
        }
        tvAccessibilityStatus.setTextColor(
            Color.parseColor(if (a11yOk && autoPasteOn) "#059669" else "#475569")
        )

        val running = PokeScaleOverlayService.isRunning
        btnStartStopOverlay.text = if (running) {
            "Stop Real-Time Floating Scanner"
        } else {
            "Start Real-Time Scanner & Open Pokémon GO"
        }
        btnStartStopOverlay.background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(Color.parseColor(if (running) "#DC2626" else "#2563EB"))
        }
    }

    private fun createCardLayout(): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(Color.WHITE)
                setStroke(dp(1), Color.parseColor("#E2E8F0"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(12)
            }
        }

    private fun createActionButton(
        label: String,
        hexColor: String,
        onClick: () -> Unit
    ): TextView =
        TextView(this).apply {
            text = label
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(13), dp(16), dp(13))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(Color.parseColor(hexColor))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
            }
            setOnClickListener { onClick() }
        }

    @Suppress("DEPRECATION")
    private fun getInstalledVersionPair(): Pair<String, Long> {
        return try {
            val pkgInfo = packageManager.getPackageInfo(packageName, 0)
            val vName = pkgInfo.versionName ?: "1.2.8"
            val vCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.longVersionCode
            } else {
                pkgInfo.versionCode.toLong()
            }
            vName to vCode
        } catch (_: Exception) {
            "1.2.8" to 0L
        }
    }

    @Suppress("DEPRECATION")
    private fun getInstalledBuildSummary(): String {
        return try {
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                PackageManager.GET_SIGNATURES
            }
            val pkgInfo = packageManager.getPackageInfo(packageName, flags)
            val vName = pkgInfo.versionName ?: "1.2.8"
            val vCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.longVersionCode
            } else {
                pkgInfo.versionCode.toLong()
            }
            val certBytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
            } else {
                pkgInfo.signatures?.firstOrNull()?.toByteArray()
            }
            val keyTag = if (certBytes != null) {
                val digest = MessageDigest.getInstance("SHA-256").digest(certBytes)
                digest.take(4).joinToString("") { b ->
                    String.format(Locale.US, "%02X", b.toInt() and 0xFF)
                }
            } else {
                "LOCAL"
            }
            "v$vName (#$vCode · Key $keyTag)"
        } catch (_: Exception) {
            "v1.2.8"
        }
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()

    inner class PokeScaleJsBridge {
        @JavascriptInterface
        fun isNativeApk(): Boolean = true

        @JavascriptInterface
        fun hasOverlayPermission(): Boolean = Settings.canDrawOverlays(this@MainActivity)

        @JavascriptInterface
        fun isAccessibilityPasteEnabled(): Boolean = this@MainActivity.isAccessibilityPasteEnabled()

        @JavascriptInterface
        fun isAutoPasteEnabled(): Boolean = ShowcaseEngine.isAutoPasteEnabled(this@MainActivity)

        @JavascriptInterface
        fun setAutoPasteEnabled(enabled: Boolean) {
            runOnUiThread { applyAutoPasteToggle(enabled) }
        }

        @JavascriptInterface
        fun isOverlayRunning(): Boolean = PokeScaleOverlayService.isRunning

        @JavascriptInterface
        fun openOverlaySettings() {
            runOnUiThread { openOverlayPermissionSettings() }
        }

        @JavascriptInterface
        fun openAccessibilitySettings() {
            runOnUiThread { this@MainActivity.openAccessibilitySettings() }
        }

        @JavascriptInterface
        fun syncNamingConfig(json: String) {
            getSharedPreferences("pokescale_prefs", Context.MODE_PRIVATE)
                .edit()
                .putString("naming_config_json", json)
                .apply()
        }

        @JavascriptInterface
        fun startRealtimeOverlay() {
            runOnUiThread { requestAndStartOverlay() }
        }

        @JavascriptInterface
        fun stopRealtimeOverlay() {
            runOnUiThread { stopOverlayService() }
        }

        @JavascriptInterface
        fun checkForGithubUpdates() {
            runOnUiThread { performGithubUpdateCheck(manual = true) }
        }
    }
}
