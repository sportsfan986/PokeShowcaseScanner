package app.pokescale.scanner

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.UnderlineSpan
import android.util.TypedValue
import java.util.Locale
import android.view.Gravity
import android.view.View
import android.webkit.JavascriptInterface
import android.app.AlertDialog
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.pokescale.scanner.engine.ActivePokemonScan
import app.pokescale.scanner.engine.NamingPreferences
import app.pokescale.scanner.engine.PokemonGender
import app.pokescale.scanner.engine.PokemonSpeciesEntry
import app.pokescale.scanner.engine.PvpRankingEngine
import app.pokescale.scanner.engine.ShowcaseEngine
import app.pokescale.scanner.engine.ShowcaseScoreResult
import app.pokescale.scanner.overlay.PokeScaleOverlayService
import app.pokescale.scanner.platform.DistributionHooks
import app.pokescale.scanner.pvp.PvpCandidateRecord
import app.pokescale.scanner.pvp.PvpCandidateStore
import app.pokescale.scanner.sync.GoogleDrivePvpSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import kotlin.math.roundToInt

/**
 * Native PokeScale Launcher Activity + Optional Hybrid WebView Bridge (`window.PokeScaleAndroid`).
 *
 * Provides:
 * 1. `SYSTEM_ALERT_WINDOW` ("Display over other apps" floating HUD bubble)
 * 2. `MediaProjection` ("Start Real-Time Floating Scanner" -> starts screen capture & floating HUD)
 * 3. Passive read-only screen OCR + system clipboard copy (zero input injection in Pokémon GO)
 */
class MainActivity : AppCompatActivity() {

    private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var step1PermissionCard: LinearLayout
    private lateinit var tvOverlayStatus: TextView
    private lateinit var switchAppendHexIvs: SwitchCompat
    private lateinit var btnStartStopOverlay: TextView
    private lateinit var tvNamingPreview: TextView
    private lateinit var etXxlPrefix: EditText
    private lateinit var etXxsPrefix: EditText
    private lateinit var etPerfectIvSymbol: EditText
    private lateinit var ivFormatOptionsContainer: LinearLayout
    private lateinit var circledStyleContainer: LinearLayout
    private val xxlSymbolChipViews = LinkedHashMap<String, TextView>()
    private val xxsSymbolChipViews = LinkedHashMap<String, TextView>()
    private val xxsDigitsChipViews = LinkedHashMap<Int, TextView>()
    private val ivFormatChipViews = LinkedHashMap<String, TextView>()
    private val circledStyleChipViews = LinkedHashMap<String, TextView>()
    private val perfectSymbolChipViews = LinkedHashMap<String, TextView>()
    private lateinit var tvPvpNamingPreview: TextView
    private lateinit var etPvpGreatPrefix: EditText
    private lateinit var etPvpUltraPrefix: EditText
    private lateinit var etPvpDualSymbol: EditText
    private lateinit var etPvpLegacySymbol: EditText
    private lateinit var etPvpShadowPrefix: EditText
    private lateinit var etPvpPurifiedPrefix: EditText
    private lateinit var switchPvpDefaultXxlCombo: SwitchCompat
    private lateinit var switchPvpDefaultXxsCombo: SwitchCompat
    private val pvpRankPadChipViews = LinkedHashMap<Int, TextView>()
    private val pvpStatusPresetChipViews = LinkedHashMap<String, TextView>()
    private var suppressSwitchCallback: Boolean = false
    private var suppressPrefixWatchers: Boolean = false
    private var suppressPvpNamingWatchers: Boolean = false

    // Flavor-Aware Distribution UI Hosts (Ad-Free GitHub Update Card vs Play Store Remove Ads + Anchored Bottom Banner)
    private lateinit var bannerHost: LinearLayout
    private lateinit var distributionCardHost: LinearLayout
    private lateinit var mainSupportCardHost: LinearLayout
    private var switchToSettingsTab: (() -> Unit)? = null

    // Manual / What-If Native Calculator State
    private var activeMainTab: String = "scanner"
    private var manualSpeciesCatalog: List<PokemonSpeciesEntry> = emptyList()
    private var manualSelectedSpecies: PokemonSpeciesEntry? = null
    private var manualBaselineSpecies: PokemonSpeciesEntry? = null
    private var manualComparisonMode: String = "species"
    private var manualSizeClass: String = "XXL"
    private var manualCurrentNickname: String = ""
    private var manualSelectedOptionKey: String = "default"
    private var manualDualMoveFlag: Boolean = false
    private var manualLegacyFlag: Boolean = false
    private var manualShadowFlag: Boolean = false
    private var manualPurifiedFlag: Boolean = false
    private var manualLuckyFlag: Boolean = false
    private var manualGenderOverride: PokemonGender = PokemonGender.UNKNOWN
    private var suppressManualWatchers: Boolean = false
    private var manualInitialized: Boolean = false
    private lateinit var tvManualNickname: TextView
    private lateinit var tvManualScore: TextView
    private lateinit var tvManualBreakdown: TextView
    private lateinit var manualThreeColRow: LinearLayout
    private lateinit var manualGreatCol: LinearLayout
    private lateinit var manualUltraCol: LinearLayout
    private lateinit var manualIvCol: LinearLayout
    private lateinit var tvManualSpeciesMeta: TextView
    private lateinit var acManualSpeciesView: AutoCompleteTextView
    private lateinit var manualFormOverrideContainer: HorizontalScrollView
    private lateinit var manualFormOverrideRow: LinearLayout
    private lateinit var manualGenderRow: LinearLayout
    private val manualGenderChipViews = LinkedHashMap<PokemonGender, TextView>()
    private lateinit var etManualHeight: EditText
    private lateinit var etManualWeight: EditText
    private lateinit var etManualIvAtk: EditText
    private lateinit var etManualIvDef: EditText
    private lateinit var etManualIvHp: EditText
    private lateinit var btnManualDualChip: TextView
    private lateinit var btnManualLegacyChip: TextView
    private lateinit var btnManualShadowChip: TextView
    private lateinit var btnManualPurifiedChip: TextView
    private lateinit var btnManualLuckyChip: TextView
    private val manualSizeChipViews = LinkedHashMap<String, TextView>()

    // ⚔️ PvP Scans Log, Google Drive Sync & SilphScope Export State
    private var pvpScansInitialized: Boolean = false
    private var pvpFilterMode: String = "all" // "all" | "G" | "U" | "M" | "unsent"
    private var pvpGroupBySpecies: Boolean = false
    private var pvpSearchQuery: String = ""
    private val pvpSelectedIds = LinkedHashSet<String>()
    private var pvpActiveList: List<PvpCandidateRecord> = emptyList()
    private var isDriveSyncBusy: Boolean = false
    private lateinit var tvPvpCountStatus: TextView
    private lateinit var tvDriveSyncStatus: TextView
    private lateinit var btnDriveSyncNow: TextView
    private lateinit var btnDriveToggleSetup: TextView
    private lateinit var pvpDriveSetupBox: LinearLayout
    private lateinit var etDriveClientId: EditText
    private val pvpFilterChipViews = LinkedHashMap<String, TextView>()
    private lateinit var btnPvpGroupChip: TextView
    private lateinit var etPvpSearch: EditText
    private lateinit var pvpRowsContainer: LinearLayout
    private lateinit var btnPvpSendSilphScope: TextView
    private lateinit var btnPvpPruneSent: TextView
    private var pendingDocumentText: String = ""
    private var activeCsvImportInput: EditText? = null
    private var activeCsvImportRefresh: (() -> Unit)? = null

    private val csvImportDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri ?: return@registerForActivityResult
        try {
            val content = contentResolver.openInputStream(uri)?.use { stream ->
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).readText()
            }.orEmpty()
            if (content.isNotBlank()) {
                activeCsvImportInput?.setText(content)
                activeCsvImportRefresh?.invoke()
            }
        } catch (err: Exception) {
            Toast.makeText(this, "Could not read CSV file: ${err.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private val saveCsvDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        uri ?: return@registerForActivityResult
        writePendingDocumentToUri(uri, "Saved CSV export ✓")
    }

    private val saveJsonDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        uri ?: return@registerForActivityResult
        writePendingDocumentToUri(uri, "Saved pokescale_pvp_v1.json ✓")
    }

    private fun writePendingDocumentToUri(uri: Uri, successMessage: String) {
        try {
            contentResolver.openOutputStream(uri)?.use { stream ->
                OutputStreamWriter(stream, Charsets.UTF_8).use { writer ->
                    writer.write(pendingDocumentText)
                }
            }
            Toast.makeText(this, successMessage, Toast.LENGTH_SHORT).show()
        } catch (err: Exception) {
            Toast.makeText(this, "Failed to save file: ${err.message}", Toast.LENGTH_SHORT).show()
        }
    }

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
        } else {
            Toast.makeText(this, "Screen capture permission cancelled", Toast.LENGTH_SHORT).show()
        }
    }

    private val driveAuthLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        GoogleDrivePvpSync.handleNativeAuthorizationActivityResult(
            activity = this,
            resultCode = result.resultCode,
            data = result.data,
            onAuthorized = { merged, email ->
                isDriveSyncBusy = false
                val who = if (!email.isNullOrBlank()) email else "Google Drive"
                Toast.makeText(
                    this,
                    "Connected $who · Synced ${merged.size} PvP scan(s) ✓",
                    Toast.LENGTH_SHORT
                ).show()
                refreshPvpScansList()
                refreshNamingPreview()
            },
            onError = { err ->
                isDriveSyncBusy = false
                Toast.makeText(
                    this,
                    err.message ?: "Google Drive sign-in cancelled",
                    Toast.LENGTH_LONG
                ).show()
                refreshPvpScansList()
            }
        )
    }

    private fun startNativeDriveAuthorization() {
        if (isDriveSyncBusy) return
        isDriveSyncBusy = true
        refreshPvpScansList()
        GoogleDrivePvpSync.beginNativeAuthorization(
            activity = this,
            onPendingResolution = { sender ->
                try {
                    driveAuthLauncher.launch(IntentSenderRequest.Builder(sender).build())
                } catch (err: Exception) {
                    isDriveSyncBusy = false
                    Toast.makeText(
                        this,
                        "Could not open Google sign-in prompt: ${err.message}",
                        Toast.LENGTH_LONG
                    ).show()
                    refreshPvpScansList()
                }
            },
            onAuthorized = { merged, email ->
                isDriveSyncBusy = false
                val who = if (!email.isNullOrBlank()) email else "Google Drive"
                Toast.makeText(
                    this,
                    "Connected $who · Synced ${merged.size} PvP scan(s) ✓",
                    Toast.LENGTH_SHORT
                ).show()
                refreshPvpScansList()
                refreshNamingPreview()
            },
            onError = { err ->
                isDriveSyncBusy = false
                Toast.makeText(
                    this,
                    err.message ?: "Google Drive sign-in unavailable",
                    Toast.LENGTH_LONG
                ).show()
                refreshPvpScansList()
            }
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val catalog = ShowcaseEngine.loadSpeciesCatalog(this)

        val rootWrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#F6F7F9"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        }

        val rootScroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#F6F7F9"))
            isFillViewport = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        bannerHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.parseColor("#0F172A"))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(22), dp(20), dp(24))
        }

        val title = TextView(this).apply {
            text = "PokeScale"
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val subtitle = TextView(this).apply {
            text = "Showcase & PvP IV Scanner · ${catalog.size} species offline"
            setTextColor(Color.parseColor("#475569"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, dp(3), 0, dp(14))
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
        val pvpScansSection = buildPvpScansSection(catalog).apply {
            visibility = View.GONE
        }
        val settingsSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }

        // Top 4-Tab Switcher: Scanner | What-If | PvP Log | Settings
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
        fun makeTopTabButton(label: String): TextView = TextView(this).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minHeight = dp(40)
            setPadding(dp(6), dp(9), dp(6), dp(9))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val tabBtnScanner = makeTopTabButton("Scanner")
        val tabBtnManual = makeTopTabButton("What-If")
        val tabBtnPvpScans = makeTopTabButton("PvP Log")
        val tabBtnSettings = makeTopTabButton("Settings")

        fun refreshModeTabVisuals() {
            val tabs = listOf(
                Triple(tabBtnScanner, activeMainTab == "scanner", scannerSection),
                Triple(tabBtnManual, activeMainTab == "manual", manualSection),
                Triple(tabBtnPvpScans, activeMainTab == "pvp", pvpScansSection),
                Triple(tabBtnSettings, activeMainTab == "settings", settingsSection)
            )
            for ((btn, active, sec) in tabs) {
                btn.setTextColor(Color.parseColor(if (active) "#0F172A" else "#475569"))
                btn.background = GradientDrawable().apply {
                    cornerRadius = dp(9).toFloat()
                    setColor(if (active) Color.WHITE else Color.TRANSPARENT)
                }
                sec.visibility = if (active) View.VISIBLE else View.GONE
            }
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
        tabBtnPvpScans.setOnClickListener {
            activeMainTab = "pvp"
            refreshModeTabVisuals()
            refreshPvpScansList()
        }
        tabBtnSettings.setOnClickListener {
            activeMainTab = "settings"
            refreshModeTabVisuals()
            refreshNamingPreview()
        }
        switchToSettingsTab = {
            activeMainTab = "settings"
            refreshModeTabVisuals()
        }
        modeTabBar.addView(tabBtnScanner)
        modeTabBar.addView(tabBtnManual)
        modeTabBar.addView(tabBtnPvpScans)
        modeTabBar.addView(tabBtnSettings)
        container.addView(modeTabBar)

        // Step 1 Card: Display Over Other Apps (Read-Only HUD + Clipboard Copy) — automatically hidden once permission is granted
        val step1Card = createCardLayout()
        step1PermissionCard = step1Card
        tvOverlayStatus = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val step1Hint = TextView(this).apply {
            text = "Read-only screen scan + system clipboard copy only — zero input injection in Pokémon GO."
            setTextColor(Color.parseColor("#64748B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(4), 0, dp(6))
        }
        val btnGrantOverlay = createActionButton("Grant Floating Overlay Permission", "#1E293B") {
            openOverlayPermissionSettings()
        }
        step1Card.addView(tvOverlayStatus)
        step1Card.addView(step1Hint)
        step1Card.addView(btnGrantOverlay)
        scannerSection.addView(step1Card)

        // Primary Launch Card: Start Real-Time Floating Scanner
        val launchCard = createCardLayout()
        val launchHeading = TextView(this).apply {
            text = "Real-Time Floating HUD"
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val launchCopy = TextView(this).apply {
            text = "Scans height, weight, XXL/XXS badges, Shadow/Purified costs, and Appraisal IV bars offline on your device."
            setTextColor(Color.parseColor("#475569"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, dp(4), 0, dp(6))
        }
        btnStartStopOverlay = createActionButton("Start Real-Time Floating Scanner", "#2563EB") {
            if (PokeScaleOverlayService.isRunning) {
                stopOverlayService()
            } else {
                requestAndStartOverlay()
            }
        }
        launchCard.addView(launchHeading)
        launchCard.addView(launchCopy)
        launchCard.addView(btnStartStopOverlay)
        scannerSection.addView(launchCard)

        // Casual 3-Step Usage Guide Card on Scanner Tab
        val quickGuideCard = createCardLayout()
        quickGuideCard.addView(TextView(this).apply {
            text = "How It Works"
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(8))
        })
        val guideSteps = listOf(
            "1. View & Scan the Basics" to
                "Open any Pokémon in Pokémon GO and let PokeScale grab its height, weight, and CP.",
            "2. Appraise, Refine & Copy" to
                "Tap Appraise to pull exact 0–15 IVs, dial in the Showcase score, and auto-copy XXL scores right to your clipboard. Tap any Great, Ultra, or Showcase button on the floating HUD to copy its 12-character nickname, or hit IVs Only for Master League candidates (or anytime you just want the IVs).",
            "3. Swipe & Repeat" to
                "Swipe to the next Pokémon, keep going for as many as you want, and enjoy! You can tweak prefixes, IV styles, and symbols anytime in Settings."
        )
        guideSteps.forEachIndexed { index, (stepTitle, stepBody) ->
            quickGuideCard.addView(TextView(this).apply {
                text = stepTitle
                setTextColor(Color.parseColor("#0F172A"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, if (index == 0) 0 else dp(8), 0, dp(2))
            })
            quickGuideCard.addView(TextView(this).apply {
                text = stepBody
                setTextColor(Color.parseColor("#475569"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setLineSpacing(dp(2).toFloat(), 1.05f)
            })
        }
        scannerSection.addView(quickGuideCard)

        mainSupportCardHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        scannerSection.addView(mainSupportCardHost)

        container.addView(scannerSection)
        container.addView(manualSection)
        container.addView(pvpScansSection)
        container.addView(settingsSection)
        refreshModeTabVisuals()

        // Native Naming Convention Card (placed inside Settings tab)
        val namingCard = createCardLayout()
        val namingTitle = TextView(this).apply {
            text = "XXL & XXS Prefix + IV Format (12-char limit)"
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
        }
        tvNamingPreview = TextView(this).apply {
            setTextColor(Color.parseColor("#2563EB"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.MONOSPACE
            setPadding(0, dp(6), 0, dp(10))
        }
        val initialNamingPrefs = ShowcaseEngine.loadNamingPreferences(this)
        val hexIvRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        val hexIvLabel = TextView(this).apply {
            text = "Append IVs / 100% Perfect symbol at end"
            setTextColor(Color.parseColor("#334155"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(10)
            }
        }
        switchAppendHexIvs = SwitchCompat(this).apply {
            isChecked = initialNamingPrefs.appendHexIvs
            setOnCheckedChangeListener { _, isChecked ->
                if (!suppressSwitchCallback) {
                    val curPrefs = ShowcaseEngine.loadNamingPreferences(this@MainActivity)
                    saveNamingPreferences(curPrefs.copy(appendHexIvs = isChecked))
                    PokeScaleOverlayService.refreshOverlayPrefsOnMainThread()
                    refreshNamingPreview()
                }
            }
        }
        hexIvRow.addView(hexIvLabel)
        hexIvRow.addView(switchAppendHexIvs)

        // IV Encoding Format (HEX vs Circled), Circled Style (15 Black / All Black / All White), & Perfect 100% Symbol
        ivFormatOptionsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor("#F8FAFC"))
                setStroke(dp(1), Color.parseColor("#E2E8F0"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }

        val ivFormatLabel = TextView(this).apply {
            text = "IV Number Encoding (Default: HEX)"
            setTextColor(Color.parseColor("#475569"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(4))
        }
        val ivFormatRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        ivFormatChipViews.clear()
        val ivFormatOptions = listOf("hex" to "HEX (9EC)", "circled" to "Circled (⑬⑭⓯)")
        for ((idx, pair) in ivFormatOptions.withIndex()) {
            val (fmtVal, fmtLbl) = pair
            val chip = TextView(this).apply {
                text = fmtLbl
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(8), dp(8), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < ivFormatOptions.lastIndex) marginEnd = dp(5)
                }
                setOnClickListener {
                    val curPrefs = ShowcaseEngine.loadNamingPreferences(this@MainActivity)
                    saveNamingPreferences(curPrefs.copy(ivFormat = fmtVal))
                    PokeScaleOverlayService.refreshOverlayPrefsOnMainThread()
                    refreshNamingPreview()
                }
            }
            ivFormatChipViews[fmtVal] = chip
            ivFormatRow.addView(chip)
        }

        circledStyleContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        val circledStyleLabel = TextView(this).apply {
            text = "Circled IV Style"
            setTextColor(Color.parseColor("#475569"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(4))
        }
        val circledStyleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        circledStyleChipViews.clear()
        val circledStyleOptions = listOf(
            "15-black-rest-white" to "15 Black ⑬⓯",
            "all-black" to "All Black ⓭⓯",
            "all-white" to "All White ⑬⑮"
        )
        for ((idx, pair) in circledStyleOptions.withIndex()) {
            val (styleVal, styleLbl) = pair
            val chip = TextView(this).apply {
                text = styleLbl
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(6), dp(8), dp(6), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < circledStyleOptions.lastIndex) marginEnd = dp(5)
                }
                setOnClickListener {
                    val curPrefs = ShowcaseEngine.loadNamingPreferences(this@MainActivity)
                    saveNamingPreferences(curPrefs.copy(circledIvStyle = styleVal))
                    PokeScaleOverlayService.refreshOverlayPrefsOnMainThread()
                    refreshNamingPreview()
                }
            }
            circledStyleChipViews[styleVal] = chip
            circledStyleRow.addView(chip)
        }
        circledStyleContainer.addView(circledStyleLabel)
        circledStyleContainer.addView(circledStyleRow)

        val perfectLabel = TextView(this).apply {
            text = "Perfect 100% (15/15/15) Symbol"
            setTextColor(Color.parseColor("#475569"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(4))
        }
        val perfectRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        etPerfectIvSymbol = EditText(this).apply {
            setText(initialNamingPrefs.perfectIvSymbol)
            hint = "4*"
            setHintTextColor(Color.parseColor("#94A3B8"))
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.MONOSPACE
            gravity = Gravity.CENTER
            setSingleLine(true)
            filters = arrayOf(android.text.InputFilter.LengthFilter(6))
            setPadding(dp(6), dp(7), dp(6), dp(7))
            background = createInputBorderDrawable()
            layoutParams = LinearLayout.LayoutParams(dp(58), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(6)
            }
        }
        etPerfectIvSymbol.addTextChangedListener(simpleWatcher { raw ->
            if (!suppressPrefixWatchers) {
                val cur = ShowcaseEngine.loadNamingPreferences(this)
                saveNamingPreferences(cur.copy(perfectIvSymbol = ShowcaseEngine.takeCodePoints(raw, 4)))
                PokeScaleOverlayService.refreshOverlayPrefsOnMainThread()
                refreshNamingPreview()
            }
        })
        perfectRow.addView(etPerfectIvSymbol)
        perfectSymbolChipViews.clear()
        val perfectPresets = listOf(
            "4*" to "4*",
            "¹⁰⁰" to "¹⁰⁰",
            "100" to "100",
            "★" to "★",
            "" to "IVs"
        )
        for ((idx, pair) in perfectPresets.withIndex()) {
            val (pVal, pLbl) = pair
            val chip = TextView(this).apply {
                text = pLbl
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(6), dp(7), dp(6), dp(7))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < perfectPresets.lastIndex) marginEnd = dp(4)
                }
                setOnClickListener {
                    val curPrefs = ShowcaseEngine.loadNamingPreferences(this@MainActivity)
                    saveNamingPreferences(curPrefs.copy(perfectIvSymbol = pVal))
                    PokeScaleOverlayService.refreshOverlayPrefsOnMainThread()
                    refreshNamingPreview()
                }
            }
            perfectSymbolChipViews[pVal] = chip
            perfectRow.addView(chip)
        }

        ivFormatOptionsContainer.addView(ivFormatLabel)
        ivFormatOptionsContainer.addView(ivFormatRow)
        ivFormatOptionsContainer.addView(circledStyleContainer)
        ivFormatOptionsContainer.addView(perfectLabel)
        ivFormatOptionsContainer.addView(perfectRow)

        // Editable XXL & XXS Prefix Row
        val prefixInputsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        fun buildPrefixInputCol(label: String, initialVal: String, hintVal: String, marginEndDp: Int): Pair<LinearLayout, EditText> {
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(marginEndDp)
                }
            }
            val lbl = TextView(this).apply {
                text = label
                setTextColor(Color.parseColor("#475569"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.DEFAULT_BOLD
            }
            val et = EditText(this).apply {
                setText(initialVal)
                hint = hintVal
                setHintTextColor(Color.parseColor("#94A3B8"))
                setTextColor(Color.parseColor("#0F172A"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.MONOSPACE
                gravity = Gravity.CENTER
                setSingleLine(true)
                filters = arrayOf(android.text.InputFilter.LengthFilter(3))
                setPadding(dp(8), dp(8), dp(8), dp(8))
                background = createInputBorderDrawable()
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(4) }
            }
            col.addView(lbl)
            col.addView(et)
            return col to et
        }
        val (colXxlPref, etXxl) = buildPrefixInputCol("XXL Prefix (4-dig)", initialNamingPrefs.xxlSymbol, "X", 6)
        val (colXxsPref, etXxs) = buildPrefixInputCol("XXS Prefix (3-dig)", initialNamingPrefs.xxsSymbol, "x", 0)
        etXxlPrefix = etXxl
        etXxsPrefix = etXxs
        prefixInputsRow.addView(colXxlPref)
        prefixInputsRow.addView(colXxsPref)

        etXxlPrefix.addTextChangedListener(simpleWatcher { raw ->
            if (!suppressPrefixWatchers) {
                val cur = ShowcaseEngine.loadNamingPreferences(this)
                saveNamingPreferences(cur.copy(xxlSymbol = ShowcaseEngine.takeCodePoints(raw, 3)))
                PokeScaleOverlayService.refreshOverlayPrefsOnMainThread()
                refreshNamingPreview()
            }
        })
        etXxsPrefix.addTextChangedListener(simpleWatcher { raw ->
            if (!suppressPrefixWatchers) {
                val cur = ShowcaseEngine.loadNamingPreferences(this)
                saveNamingPreferences(cur.copy(xxsSymbol = ShowcaseEngine.takeCodePoints(raw, 3)))
                PokeScaleOverlayService.refreshOverlayPrefsOnMainThread()
                refreshNamingPreview()
            }
        })

        val xxlPresetsLabel = TextView(this).apply {
            text = "XXL Quick Presets"
            setTextColor(Color.parseColor("#64748B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setPadding(0, 0, 0, dp(4))
        }
        val symbolRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        xxlSymbolChipViews.clear()
        val xxlSymbols = listOf("X" to "X", "⇑" to "⇑", "⇈" to "⇈", "▲" to "▲", "" to "None")
        for ((idx, pair) in xxlSymbols.withIndex()) {
            val (symVal, symLabel) = pair
            val chip = TextView(this).apply {
                text = symLabel
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(8), dp(8), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < xxlSymbols.lastIndex) marginEnd = dp(5)
                }
                setOnClickListener {
                    val curPrefs = ShowcaseEngine.loadNamingPreferences(this@MainActivity)
                    saveNamingPreferences(curPrefs.copy(xxlSymbol = symVal))
                    PokeScaleOverlayService.refreshOverlayPrefsOnMainThread()
                    refreshNamingPreview()
                }
            }
            xxlSymbolChipViews[symVal] = chip
            symbolRow.addView(chip)
        }

        val xxsPresetsLabel = TextView(this).apply {
            text = "XXS Quick Presets"
            setTextColor(Color.parseColor("#64748B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setPadding(0, 0, 0, dp(4))
        }
        val xxsSymbolRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        xxsSymbolChipViews.clear()
        val xxsSymbols = listOf("x" to "x", "⇓" to "⇓", "⇊" to "⇊", "▽" to "▽", "▾" to "▾", "" to "None")
        for ((idx, pair) in xxsSymbols.withIndex()) {
            val (symVal, symLabel) = pair
            val chip = TextView(this).apply {
                text = symLabel
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(8), dp(8), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < xxsSymbols.lastIndex) marginEnd = dp(5)
                }
                setOnClickListener {
                    val curPrefs = ShowcaseEngine.loadNamingPreferences(this@MainActivity)
                    saveNamingPreferences(curPrefs.copy(xxsSymbol = symVal))
                    PokeScaleOverlayService.refreshOverlayPrefsOnMainThread()
                    refreshNamingPreview()
                }
            }
            xxsSymbolChipViews[symVal] = chip
            xxsSymbolRow.addView(chip)
        }

        val xxsDigitsLabel = TextView(this).apply {
            text = "XXS Score Zero-Padding (Default: 3 digits)"
            setTextColor(Color.parseColor("#475569"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(4))
        }
        val xxsDigitsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        xxsDigitsChipViews.clear()
        val xxsDigitOptions = listOf(0 to "None", 2 to "2-dig", 3 to "3 (085)", 4 to "4 (0085)")
        for ((idx, pair) in xxsDigitOptions.withIndex()) {
            val (digits, label) = pair
            val chip = TextView(this).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(6), dp(8), dp(6), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < xxsDigitOptions.lastIndex) marginEnd = dp(5)
                }
                setOnClickListener {
                    val curPrefs = ShowcaseEngine.loadNamingPreferences(this@MainActivity)
                    saveNamingPreferences(curPrefs.copy(xxsScoreDigits = digits))
                    PokeScaleOverlayService.refreshOverlayPrefsOnMainThread()
                    refreshNamingPreview()
                }
            }
            xxsDigitsChipViews[digits] = chip
            xxsDigitsRow.addView(chip)
        }

        namingCard.addView(namingTitle)
        namingCard.addView(tvNamingPreview)
        namingCard.addView(hexIvRow)
        namingCard.addView(ivFormatOptionsContainer)
        namingCard.addView(prefixInputsRow)
        namingCard.addView(xxlPresetsLabel)
        namingCard.addView(symbolRow)
        namingCard.addView(xxsPresetsLabel)
        namingCard.addView(xxsSymbolRow)
        namingCard.addView(xxsDigitsLabel)
        namingCard.addView(xxsDigitsRow)
        settingsSection.addView(namingCard)

        // Native PvP IV Naming Convention Card (Great & Ultra League Prefixes, 2nd Move, Legacy, XXL Combo + Live Preview)
        settingsSection.addView(buildPvpNamingCard())

        // Native Floating HUD Behavior Card (Opacity, Auto-Collapse, Haptics, Position Reset)
        settingsSection.addView(buildFloatingHudSettingsCard())

        // Tasker / Automation Intents & Deep Links Card
        settingsSection.addView(buildTaskerAutomationCard())

        // Flavor-Specific Distribution Card (GitHub Release Checker on GitHub vs Remove Ads / Restore Purchase on Google Play)
        distributionCardHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        settingsSection.addView(distributionCardHost)

        // About, Companion Links & Unofficial Fan Utility Disclaimer Card
        settingsSection.addView(buildAboutLegalCard(catalog.size))

        rootScroll.addView(container)
        rootWrapper.addView(rootScroll)
        rootWrapper.addView(bannerHost)
        setContentView(rootWrapper)
        WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightStatusBars = true
        ViewCompat.setOnApplyWindowInsetsListener(rootWrapper) { view, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(insets.left, insets.top, insets.right, insets.bottom)
            windowInsets
        }
        ViewCompat.requestApplyInsets(rootWrapper)

        DistributionHooks.onActivityCreated(this) {
            refreshDistributionUi()
        }
        refreshDistributionUi()
        refreshStatusLabels()
        refreshNamingPreview()
        refreshPvpScansList()
        handleOAuthRedirectIfPresent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOAuthRedirectIfPresent(intent)
    }

    private fun handleOAuthRedirectIfPresent(intent: Intent?) {
        val uri = intent?.data ?: return
        val scheme = uri.scheme.orEmpty()
        val isSupportedScheme =
            scheme == "app.pokescale.scanner" || scheme.startsWith("com.googleusercontent.apps.")
        if (isSupportedScheme && (uri.path == "/oauth2redirect" || uri.host == "oauth2redirect")) {
            isDriveSyncBusy = true
            refreshPvpScansList()
            activityScope.launch {
                val res = GoogleDrivePvpSync.handleAuthRedirectIntent(this@MainActivity, uri)
                isDriveSyncBusy = false
                res.onSuccess {
                    val email = GoogleDrivePvpSync.getConnectedEmail(this@MainActivity)
                    val who = if (!email.isNullOrBlank()) email else "Google Drive"
                    Toast.makeText(
                        this@MainActivity,
                        "Connected $who · Synced ${it.size} PvP scan(s) ✓",
                        Toast.LENGTH_SHORT
                    ).show()
                }.onFailure { err ->
                    Toast.makeText(this@MainActivity, err.message ?: "Google Drive auth failed", Toast.LENGTH_LONG).show()
                }
                refreshPvpScansList()
                refreshNamingPreview()
            }
        }
    }

    private fun buildPvpNamingCard(): LinearLayout {
        val card = createCardLayout()
        val title = TextView(this).apply {
            text = "PvP IV Naming Convention (Great & Ultra)"
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val subtitle = TextView(this).apply {
            text = "Tap any Great/Ultra pill in the floating overlay to copy using these rules."
            setTextColor(Color.parseColor("#64748B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(0, dp(3), 0, dp(8))
        }
        tvPvpNamingPreview = TextView(this).apply {
            setTextColor(Color.parseColor("#1D4ED8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.MONOSPACE
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#EFF6FF"))
                setStroke(dp(1), Color.parseColor("#BFDBFE"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(10)
            }
        }

        val initialPrefs = ShowcaseEngine.loadNamingPreferences(this)
        val inputsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }

        fun makeSmallSymbolField(label: String, initialValue: String, marginEndDp: Int): Pair<LinearLayout, EditText> {
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(marginEndDp)
                }
            }
            val lbl = TextView(this).apply {
                text = label
                setTextColor(Color.parseColor("#475569"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                typeface = Typeface.DEFAULT_BOLD
            }
            val et = EditText(this).apply {
                setText(initialValue)
                setTextColor(Color.parseColor("#0F172A"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.MONOSPACE
                gravity = Gravity.CENTER
                setSingleLine(true)
                filters = arrayOf(android.text.InputFilter.LengthFilter(2))
                setPadding(dp(6), dp(8), dp(6), dp(8))
                background = createInputBorderDrawable()
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(4) }
            }
            col.addView(lbl)
            col.addView(et)
            return col to et
        }

        val (colGreat, etGreat) = makeSmallSymbolField("Great", initialPrefs.pvpGreatPrefix, 6)
        val (colUltra, etUltra) = makeSmallSymbolField("Ultra", initialPrefs.pvpUltraPrefix, 6)
        val (colDual, etDual) = makeSmallSymbolField("2nd Move", initialPrefs.pvpDualMoveSymbol, 6)
        val (colLegacy, etLegacy) = makeSmallSymbolField("Legacy", initialPrefs.pvpLegacyMoveSymbol, 0)
        etPvpGreatPrefix = etGreat
        etPvpUltraPrefix = etUltra
        etPvpDualSymbol = etDual
        etPvpLegacySymbol = etLegacy
        inputsRow.addView(colGreat)
        inputsRow.addView(colUltra)
        inputsRow.addView(colDual)
        inputsRow.addView(colLegacy)

        val saveFromInputs = {
            if (!suppressPvpNamingWatchers) {
                val cur = ShowcaseEngine.loadNamingPreferences(this)
                saveNamingPreferences(
                    cur.copy(
                        pvpGreatPrefix = etPvpGreatPrefix.text.toString().ifEmpty { "G" },
                        pvpUltraPrefix = etPvpUltraPrefix.text.toString().ifEmpty { "U" },
                        pvpDualMoveSymbol = etPvpDualSymbol.text.toString(),
                        pvpLegacyMoveSymbol = etPvpLegacySymbol.text.toString(),
                        pvpShadowPrefix = ShowcaseEngine.takeCodePoints(etPvpShadowPrefix.text.toString(), 2),
                        pvpPurifiedPrefix = ShowcaseEngine.takeCodePoints(etPvpPurifiedPrefix.text.toString(), 2)
                    )
                )
                PokeScaleOverlayService.refreshOverlayPrefsOnMainThread()
                refreshNamingPreview()
            }
        }
        etPvpGreatPrefix.addTextChangedListener(simpleWatcher { saveFromInputs() })
        etPvpUltraPrefix.addTextChangedListener(simpleWatcher { saveFromInputs() })
        etPvpDualSymbol.addTextChangedListener(simpleWatcher { saveFromInputs() })
        etPvpLegacySymbol.addTextChangedListener(simpleWatcher { saveFromInputs() })

        val statusTitle = TextView(this).apply {
            text = "Shadow & Purified Prefix"
            setTextColor(Color.parseColor("#475569"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(4))
        }
        val statusPresetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        pvpStatusPresetChipViews.clear()
        val statusPresets = listOf(
            Triple("circled", "Ⓢ / Ⓟ", "Ⓢ" to "Ⓟ"),
            Triple("dots", "● / ○", "●" to "○"),
            Triple("letters", "S / P", "S" to "P"),
            Triple("off", "Off", "" to "")
        )
        for ((idx, item) in statusPresets.withIndex()) {
            val (presetId, label, pair) = item
            val (shdSym, purSym) = pair
            val chip = TextView(this).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.MONOSPACE
                gravity = Gravity.CENTER
                setPadding(dp(6), dp(7), dp(6), dp(7))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < statusPresets.lastIndex) marginEnd = dp(6)
                }
                setOnClickListener {
                    suppressPvpNamingWatchers = true
                    etPvpShadowPrefix.setText(shdSym)
                    etPvpShadowPrefix.setSelection(etPvpShadowPrefix.text.length)
                    etPvpPurifiedPrefix.setText(purSym)
                    etPvpPurifiedPrefix.setSelection(etPvpPurifiedPrefix.text.length)
                    suppressPvpNamingWatchers = false
                    val cur = ShowcaseEngine.loadNamingPreferences(this@MainActivity)
                    saveNamingPreferences(cur.copy(pvpShadowPrefix = shdSym, pvpPurifiedPrefix = purSym))
                    PokeScaleOverlayService.refreshOverlayPrefsOnMainThread()
                    refreshNamingPreview()
                }
            }
            pvpStatusPresetChipViews[presetId] = chip
            statusPresetRow.addView(chip)
        }

        val statusInputsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        val (colShadow, etShadow) = makeSmallSymbolField("Shadow", initialPrefs.pvpShadowPrefix, 8)
        val (colPurified, etPurified) = makeSmallSymbolField("Purified", initialPrefs.pvpPurifiedPrefix, 0)
        etShadow.hint = "Off"
        etShadow.filters = arrayOf(android.text.InputFilter.LengthFilter(4))
        etPurified.hint = "Off"
        etPurified.filters = arrayOf(android.text.InputFilter.LengthFilter(4))
        etPvpShadowPrefix = etShadow
        etPvpPurifiedPrefix = etPurified
        etPvpShadowPrefix.addTextChangedListener(simpleWatcher { saveFromInputs() })
        etPvpPurifiedPrefix.addTextChangedListener(simpleWatcher { saveFromInputs() })
        statusInputsRow.addView(colShadow)
        statusInputsRow.addView(colPurified)

        val padLabel = TextView(this).apply {
            text = "Rank Zero-Padding"
            setTextColor(Color.parseColor("#475569"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(4))
        }
        val padRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        pvpRankPadChipViews.clear()
        val padOptions = listOf(0 to "None (G10)", 2 to "2-dig (G01)", 3 to "3-dig (G010)")
        for ((idx, pair) in padOptions.withIndex()) {
            val (digits, label) = pair
            val chip = TextView(this).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(8), dp(8), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < padOptions.lastIndex) marginEnd = dp(6)
                }
                setOnClickListener {
                    val cur = ShowcaseEngine.loadNamingPreferences(this@MainActivity)
                    saveNamingPreferences(cur.copy(pvpRankDigits = digits))
                    PokeScaleOverlayService.refreshOverlayPrefsOnMainThread()
                    refreshNamingPreview()
                }
            }
            pvpRankPadChipViews[digits] = chip
            padRow.addView(chip)
        }

        val xxlComboRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        val xxlComboLabel = TextView(this).apply {
            text = "Default XXL + PvP Combo (X####G###Name2+) on XXL scans"
            setTextColor(Color.parseColor("#334155"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(10)
            }
        }
        switchPvpDefaultXxlCombo = SwitchCompat(this).apply {
            isChecked = initialPrefs.pvpDefaultXxlCombo
            setOnCheckedChangeListener { _, isChecked ->
                if (!suppressSwitchCallback) {
                    val cur = ShowcaseEngine.loadNamingPreferences(this@MainActivity)
                    saveNamingPreferences(cur.copy(pvpDefaultXxlCombo = isChecked))
                    PokeScaleOverlayService.refreshOverlayPrefsOnMainThread()
                    refreshNamingPreview()
                }
            }
        }
        xxlComboRow.addView(xxlComboLabel)
        xxlComboRow.addView(switchPvpDefaultXxlCombo)

        val xxsComboRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val xxsComboLabel = TextView(this).apply {
            text = "Default XXS + PvP Combo (x###G###Name2+) on XXS scans"
            setTextColor(Color.parseColor("#334155"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(10)
            }
        }
        switchPvpDefaultXxsCombo = SwitchCompat(this).apply {
            isChecked = initialPrefs.pvpDefaultXxsCombo
            setOnCheckedChangeListener { _, isChecked ->
                if (!suppressSwitchCallback) {
                    val cur = ShowcaseEngine.loadNamingPreferences(this@MainActivity)
                    saveNamingPreferences(cur.copy(pvpDefaultXxsCombo = isChecked))
                    PokeScaleOverlayService.refreshOverlayPrefsOnMainThread()
                    refreshNamingPreview()
                }
            }
        }
        xxsComboRow.addView(xxsComboLabel)
        xxsComboRow.addView(switchPvpDefaultXxsCombo)

        card.addView(title)
        card.addView(subtitle)
        card.addView(tvPvpNamingPreview)
        card.addView(inputsRow)
        card.addView(statusTitle)
        card.addView(statusPresetRow)
        card.addView(statusInputsRow)
        card.addView(padLabel)
        card.addView(padRow)
        card.addView(xxlComboRow)
        card.addView(xxsComboRow)
        return card
    }

    private fun buildFloatingHudSettingsCard(): LinearLayout {
        val card = createCardLayout()
        val initialHud = PokeScaleOverlayService.loadHudPrefs(this)

        val title = TextView(this).apply {
            text = "Floating HUD Behavior"
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val subtitle = TextView(this).apply {
            text = "Customize overlay transparency, copy feedback, and collapse behavior."
            setTextColor(Color.parseColor("#64748B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(0, dp(3), 0, dp(10))
        }

        val opacityHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) }
        }
        val opacityLabel = TextView(this).apply {
            text = "Overlay Opacity"
            setTextColor(Color.parseColor("#1E293B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val tvOpacityValue = TextView(this).apply {
            text = "${initialHud.opacityPercent}%"
            setTextColor(Color.parseColor("#2563EB"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        opacityHeaderRow.addView(opacityLabel)
        opacityHeaderRow.addView(tvOpacityValue)

        val previewBg = GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            setStroke(dp(1), Color.parseColor("#6638BDF8"))
        }
        fun applyPreviewAlpha(opacityPct: Int) {
            val alpha = ((opacityPct.coerceIn(50, 95) / 100f) * 255f).roundToInt().coerceIn(128, 242)
            previewBg.setColor(Color.argb(alpha, 13, 19, 33))
        }
        applyPreviewAlpha(initialHud.opacityPercent)

        val previewChip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = previewBg
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
                bottomMargin = dp(10)
            }
        }
        val previewLeft = TextView(this).apply {
            text = "⋮⋮  ▲1084PidgeEFF"
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.MONOSPACE
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val previewRight = TextView(this).apply {
            text = "1,084 pts"
            setTextColor(Color.parseColor("#FBBF24"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.MONOSPACE
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        previewChip.addView(previewLeft)
        previewChip.addView(previewRight)

        val opacitySeekBar = SeekBar(this).apply {
            max = 45
            progress = (initialHud.opacityPercent - 50).coerceIn(0, 45)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val pct = (progress + 50).coerceIn(50, 95)
                    tvOpacityValue.text = "$pct%"
                    applyPreviewAlpha(pct)
                    if (fromUser) {
                        val cur = PokeScaleOverlayService.loadHudPrefs(this@MainActivity)
                        PokeScaleOverlayService.saveHudPrefs(this@MainActivity, cur.copy(opacityPercent = pct))
                        PokeScaleOverlayService.refreshOverlayPrefsOnMainThread()
                    }
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }

        fun makeHudToggleRow(
            label: String,
            description: String,
            initialChecked: Boolean,
            extraControl: View? = null,
            onToggle: (Boolean) -> Unit
        ): LinearLayout {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(9), 0, dp(9))
            }
            val textCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(10)
                }
            }
            val lblView = TextView(this).apply {
                text = label
                setTextColor(Color.parseColor("#0F172A"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.DEFAULT_BOLD
            }
            val descView = TextView(this).apply {
                text = description
                setTextColor(Color.parseColor("#64748B"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding(0, dp(2), 0, 0)
            }
            textCol.addView(lblView)
            textCol.addView(descView)

            val toggle = SwitchCompat(this).apply {
                isChecked = initialChecked
                setOnCheckedChangeListener { _, isChecked -> onToggle(isChecked) }
            }
            row.addView(textCol)
            if (extraControl != null) {
                row.addView(extraControl)
            }
            row.addView(toggle)
            return row
        }

        val autoCollapseRow = makeHudToggleRow(
            label = "Auto-Collapse on Copy",
            description = "Shrinks to Mini-Pill after tapping any copy pill (recommended for quick renaming).",
            initialChecked = initialHud.autoCollapseOnCopy
        ) { checked ->
            val cur = PokeScaleOverlayService.loadHudPrefs(this)
            PokeScaleOverlayService.saveHudPrefs(this, cur.copy(autoCollapseOnCopy = checked))
            PokeScaleOverlayService.refreshOverlayPrefsOnMainThread()
        }

        val testHapticBtn = TextView(this).apply {
            text = "Test"
            setTextColor(Color.parseColor("#2563EB"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(Color.parseColor("#EFF6FF"))
                setStroke(dp(1), Color.parseColor("#BFDBFE"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dp(8)
            }
            setOnClickListener {
                val ok = PokeScaleOverlayService.performHapticTick(this@MainActivity, it)
                if (!ok) {
                    Toast.makeText(
                        this@MainActivity,
                        "No vibration motor available on this device",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }

        val hapticRow = makeHudToggleRow(
            label = "Haptic Tick on IV Lock & Copy",
            description = "Subtle vibration when Appraisal IVs lock or a nickname is copied.",
            initialChecked = initialHud.hapticOnLockOrCopy,
            extraControl = testHapticBtn
        ) { checked ->
            val cur = PokeScaleOverlayService.loadHudPrefs(this)
            PokeScaleOverlayService.saveHudPrefs(this, cur.copy(hapticOnLockOrCopy = checked))
            PokeScaleOverlayService.refreshOverlayPrefsOnMainThread()
            if (checked) {
                PokeScaleOverlayService.performHapticTick(this)
            }
        }

        val resetPosBtn = TextView(this).apply {
            text = "Reset Saved HUD Position"
            setTextColor(Color.parseColor("#334155"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#F1F5F9"))
                setStroke(dp(1), Color.parseColor("#CBD5E1"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
            setOnClickListener {
                PokeScaleOverlayService.resetHudPosition(this@MainActivity)
                Toast.makeText(this@MainActivity, "HUD position reset to top default ✓", Toast.LENGTH_SHORT).show()
            }
        }

        card.addView(title)
        card.addView(subtitle)
        card.addView(opacityHeaderRow)
        card.addView(opacitySeekBar)
        card.addView(previewChip)
        card.addView(autoCollapseRow)
        card.addView(hapticRow)
        card.addView(resetPosBtn)
        return card
    }

    private fun buildTaskerAutomationCard(): LinearLayout {
        val card = createCardLayout()
        card.addView(TextView(this).apply {
            text = "Tasker & Automation Intents"
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
        })
        card.addView(TextView(this).apply {
            text = "Use Send Intent (Activity or Broadcast) in Tasker or MacroDroid with Package app.pokescale.scanner. Android requires confirming the screen capture dialog on Start. Tap any row to copy."
            setTextColor(Color.parseColor("#64748B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setLineSpacing(dp(2).toFloat(), 1.05f)
            setPadding(0, dp(3), 0, dp(10))
        })

        fun makeCopyableIntentRow(label: String, value: String, isLast: Boolean = false): LinearLayout {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = GradientDrawable().apply {
                    cornerRadius = dp(10).toFloat()
                    setColor(Color.parseColor("#F8FAFC"))
                    setStroke(dp(1), Color.parseColor("#E2E8F0"))
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (!isLast) bottomMargin = dp(6)
                }
            }
            val textCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                }
            }
            textCol.addView(TextView(this).apply {
                text = label
                setTextColor(Color.parseColor("#475569"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                typeface = Typeface.DEFAULT_BOLD
            })
            textCol.addView(TextView(this).apply {
                text = value
                setTextColor(Color.parseColor("#0F172A"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.MONOSPACE
                setPadding(0, dp(2), 0, 0)
            })
            val copyBadge = TextView(this).apply {
                text = "Copy"
                setTextColor(Color.parseColor("#2563EB"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.DEFAULT_BOLD
            }
            row.addView(textCol)
            row.addView(copyBadge)
            row.setOnClickListener {
                val cb = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cb.setPrimaryClip(ClipData.newPlainText(label, value))
                if (PokeScaleOverlayService.loadHudPrefs(this@MainActivity).hapticOnLockOrCopy) {
                    PokeScaleOverlayService.performHapticTick(this@MainActivity, it)
                }
                Toast.makeText(this@MainActivity, "Copied $value", Toast.LENGTH_SHORT).show()
            }
            return row
        }

        val entries = listOf(
            "Package Name" to packageName,
            "Start Action (Activity / Broadcast)" to PokeScaleOverlayService.ACTION_START,
            "Stop Action (Broadcast / Activity)" to PokeScaleOverlayService.ACTION_STOP,
            "Toggle Action (Activity / Broadcast)" to PokeScaleOverlayService.ACTION_TOGGLE,
            "Deep Link · Start" to "pokescale://overlay/start",
            "Deep Link · Stop" to "pokescale://overlay/stop",
            "Deep Link · Toggle" to "pokescale://overlay/toggle"
        )
        entries.forEachIndexed { idx, (lbl, valStr) ->
            card.addView(makeCopyableIntentRow(lbl, valStr, idx == entries.lastIndex))
        }
        return card
    }

    private fun refreshDistributionUi() {
        if (::bannerHost.isInitialized) {
            DistributionHooks.attachBottomBannerIfEligible(this, bannerHost)
        }
        if (::mainSupportCardHost.isInitialized) {
            val supportCard = DistributionHooks.buildMainPageSupportCard(
                activity = this,
                onEntitlementChanged = { refreshDistributionUi() }
            )
            mainSupportCardHost.removeAllViews()
            if (supportCard != null) {
                mainSupportCardHost.addView(supportCard)
                mainSupportCardHost.visibility = View.VISIBLE
            } else {
                mainSupportCardHost.visibility = View.GONE
            }
        }
        if (::distributionCardHost.isInitialized) {
            val (verName, verCode) = getInstalledVersionPair()
            distributionCardHost.removeAllViews()
            distributionCardHost.addView(
                DistributionHooks.buildDistributionSettingsCard(
                    activity = this,
                    scope = activityScope,
                    installedVersionName = verName,
                    installedVersionCode = verCode,
                    onEntitlementChanged = { refreshDistributionUi() }
                )
            )
        }
    }

    private fun openExternalUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            Toast.makeText(this, "Could not open link: $url", Toast.LENGTH_SHORT).show()
        }
    }

    private fun makeSubtleLinkText(
        prefix: String,
        linkText: String,
        linkColorHex: String = "#475569"
    ): SpannableString {
        val full = prefix + linkText
        val span = SpannableString(full)
        if (prefix.isNotEmpty()) {
            span.setSpan(
                ForegroundColorSpan(Color.parseColor("#64748B")),
                0,
                prefix.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        if (linkText.isNotEmpty()) {
            span.setSpan(
                ForegroundColorSpan(Color.parseColor(linkColorHex)),
                prefix.length,
                full.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            span.setSpan(
                UnderlineSpan(),
                prefix.length,
                full.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        return span
    }

    private fun buildAboutLegalCard(speciesCount: Int): LinearLayout {
        val (verName, _) = getInstalledVersionPair()
        val card = createCardLayout()
        card.addView(TextView(this).apply {
            text = "About PokeScale"
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
        })
        card.addView(TextView(this).apply {
            text = "Version $verName · ${DistributionHooks.FLAVOR_LABEL} · $speciesCount species bundled offline"
            setTextColor(Color.parseColor("#475569"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(3), 0, dp(8))
        })
        card.addView(TextView(this).apply {
            text = "Independent unofficial companion utility — not affiliated with, endorsed, or sponsored by Niantic, Nintendo, or The Pokémon Company. Operates strictly via read-only screen capture and system clipboard copy."
            setTextColor(Color.parseColor("#64748B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setLineSpacing(dp(2).toFloat(), 1.05f)
            setPadding(0, 0, 0, dp(10))
        })
        val linksRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun makeLinkBtn(label: String, url: String, marginEndDp: Int): TextView = TextView(this).apply {
            text = label
            setTextColor(Color.parseColor("#2563EB"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minHeight = dp(38)
            setPadding(dp(8), dp(7), dp(8), dp(7))
            background = GradientDrawable().apply {
                cornerRadius = dp(9).toFloat()
                setColor(Color.parseColor("#F8FAFC"))
                setStroke(dp(1), Color.parseColor("#CBD5E1"))
            }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (marginEndDp > 0) marginEnd = dp(marginEndDp)
            }
            setOnClickListener { openExternalUrl(url) }
        }
        linksRow.addView(makeLinkBtn("SilphScope ↗", "https://silphscopepvp.com", 6))
        linksRow.addView(makeLinkBtn("Privacy Policy", "https://pokescale-app.pages.dev/privacy", 6))
        linksRow.addView(makeLinkBtn("Terms", "https://pokescale-app.pages.dev/terms", 0))
        card.addView(linksRow)
        return card
    }

    private fun saveNamingPreferences(symbol: String, appendHexIvs: Boolean) {
        val cur = ShowcaseEngine.loadNamingPreferences(this)
        saveNamingPreferences(cur.copy(xxlSymbol = symbol, appendHexIvs = appendHexIvs))
    }

    private fun saveNamingPreferences(prefs: NamingPreferences) {
        ShowcaseEngine.saveNamingPreferences(this, prefs)
        GoogleDrivePvpSync.scheduleSync(this) {
            refreshPvpScansList()
            refreshNamingPreview()
        }
    }

    private fun refreshNamingPreview() {
        val prefs = ShowcaseEngine.loadNamingPreferences(this)
        suppressSwitchCallback = true
        switchAppendHexIvs.isChecked = prefs.appendHexIvs
        if (::switchPvpDefaultXxlCombo.isInitialized) {
            switchPvpDefaultXxlCombo.isChecked = prefs.pvpDefaultXxlCombo
        }
        if (::switchPvpDefaultXxsCombo.isInitialized) {
            switchPvpDefaultXxsCombo.isChecked = prefs.pvpDefaultXxsCombo
        }
        suppressSwitchCallback = false

        if (::ivFormatOptionsContainer.isInitialized) {
            ivFormatOptionsContainer.visibility = if (prefs.appendHexIvs) View.VISIBLE else View.GONE
        }
        if (::circledStyleContainer.isInitialized) {
            circledStyleContainer.visibility =
                if (prefs.appendHexIvs && prefs.ivFormat == "circled") View.VISIBLE else View.GONE
        }

        suppressPrefixWatchers = true
        if (::etXxlPrefix.isInitialized && etXxlPrefix.text.toString() != prefs.xxlSymbol) {
            etXxlPrefix.setText(prefs.xxlSymbol)
            etXxlPrefix.setSelection(etXxlPrefix.text.length)
        }
        if (::etXxsPrefix.isInitialized && etXxsPrefix.text.toString() != prefs.xxsSymbol) {
            etXxsPrefix.setText(prefs.xxsSymbol)
            etXxsPrefix.setSelection(etXxsPrefix.text.length)
        }
        if (::etPerfectIvSymbol.isInitialized && etPerfectIvSymbol.text.toString() != prefs.perfectIvSymbol) {
            etPerfectIvSymbol.setText(prefs.perfectIvSymbol)
            etPerfectIvSymbol.setSelection(etPerfectIvSymbol.text.length)
        }
        suppressPrefixWatchers = false

        for ((fmtVal, chip) in ivFormatChipViews) {
            val active = prefs.ivFormat == fmtVal
            chip.setTextColor(if (active) Color.WHITE else Color.parseColor("#0F172A"))
            chip.background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(Color.parseColor(if (active) "#2563EB" else "#FFFFFF"))
                setStroke(dp(1), Color.parseColor(if (active) "#2563EB" else "#CBD5E1"))
            }
        }
        for ((styleVal, chip) in circledStyleChipViews) {
            val active = prefs.circledIvStyle == styleVal
            chip.setTextColor(Color.parseColor("#0F172A"))
            chip.background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(Color.parseColor(if (active) "#DBEAFE" else "#FFFFFF"))
                setStroke(dp(if (active) 2 else 1), Color.parseColor(if (active) "#2563EB" else "#CBD5E1"))
            }
        }
        for ((perfVal, chip) in perfectSymbolChipViews) {
            val active = prefs.perfectIvSymbol == perfVal
            chip.setTextColor(if (active) Color.WHITE else Color.parseColor("#0F172A"))
            chip.background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(Color.parseColor(if (active) "#0F172A" else "#FFFFFF"))
                setStroke(dp(1), Color.parseColor(if (active) "#0F172A" else "#CBD5E1"))
            }
        }
        for ((sym, chip) in xxlSymbolChipViews) {
            val active = prefs.xxlSymbol == sym
            chip.setTextColor(if (active) Color.WHITE else Color.parseColor("#0F172A"))
            chip.background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor(if (active) "#0F172A" else "#F1F5F9"))
                setStroke(dp(1), Color.parseColor(if (active) "#0F172A" else "#CBD5E1"))
            }
        }
        for ((sym, chip) in xxsSymbolChipViews) {
            val active = prefs.xxsSymbol == sym
            chip.setTextColor(if (active) Color.WHITE else Color.parseColor("#0F172A"))
            chip.background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor(if (active) "#0F172A" else "#F1F5F9"))
                setStroke(dp(1), Color.parseColor(if (active) "#0F172A" else "#CBD5E1"))
            }
        }
        for ((digits, chip) in xxsDigitsChipViews) {
            val active = prefs.xxsScoreDigits == digits
            chip.setTextColor(if (active) Color.WHITE else Color.parseColor("#334155"))
            chip.background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(Color.parseColor(if (active) "#2563EB" else "#F1F5F9"))
                setStroke(dp(1), Color.parseColor(if (active) "#2563EB" else "#CBD5E1"))
            }
        }

        val xxlSample = ShowcaseEngine.formatShowcaseNickname(
            speciesName = "Pidgey",
            sizeClass = "XXL",
            totalScore = 1077,
            config = prefs,
            ivAttack = 9,
            ivDefense = 14,
            ivHp = 12,
            includeHexIvs = true
        )
        val xxsSample = ShowcaseEngine.formatShowcaseNickname(
            speciesName = "Pidgey",
            sizeClass = "XXS",
            totalScore = 85,
            config = prefs,
            ivAttack = 9,
            ivDefense = 14,
            ivHp = 12,
            includeHexIvs = true
        )
        val perfectSample = ShowcaseEngine.formatShowcaseNickname(
            speciesName = "Pidgey",
            sizeClass = "XXL",
            totalScore = 1178,
            config = prefs,
            ivAttack = 15,
            ivDefense = 15,
            ivHp = 15,
            includeHexIvs = true
        )
        tvNamingPreview.text = "XXL: $xxlSample · XXS: $xxsSample · 100%: $perfectSample"

        if (::tvPvpNamingPreview.isInitialized) {
            val glSample = PvpRankingEngine.formatPvpNickname(
                speciesName = "Bulbasaur",
                league = "G",
                rank = 10,
                dualMoved = true,
                legacyMove = true,
                xxlScore = null,
                xxlSymbol = prefs.xxlSymbol.ifEmpty { "X" },
                scoreDigits = prefs.scoreDigits,
                maxLength = prefs.maxLength,
                greatPrefix = prefs.pvpGreatPrefix,
                ultraPrefix = prefs.pvpUltraPrefix,
                dualMoveSymbol = prefs.pvpDualMoveSymbol,
                legacyMoveSymbol = prefs.pvpLegacyMoveSymbol,
                rankDigits = prefs.pvpRankDigits
            )
            val glShadowSample = PvpRankingEngine.formatPvpNickname(
                speciesName = "Pikachu",
                league = "G",
                rank = 24,
                dualMoved = false,
                legacyMove = false,
                isShadow = true,
                isPurified = false,
                shadowPrefix = prefs.pvpShadowPrefix,
                purifiedPrefix = prefs.pvpPurifiedPrefix,
                maxLength = prefs.maxLength,
                greatPrefix = prefs.pvpGreatPrefix,
                ultraPrefix = prefs.pvpUltraPrefix,
                dualMoveSymbol = prefs.pvpDualMoveSymbol,
                legacyMoveSymbol = prefs.pvpLegacyMoveSymbol,
                rankDigits = prefs.pvpRankDigits
            )
            val glPurifiedSample = PvpRankingEngine.formatPvpNickname(
                speciesName = "Pikachu",
                league = "G",
                rank = 24,
                dualMoved = false,
                legacyMove = false,
                isShadow = false,
                isPurified = true,
                shadowPrefix = prefs.pvpShadowPrefix,
                purifiedPrefix = prefs.pvpPurifiedPrefix,
                maxLength = prefs.maxLength,
                greatPrefix = prefs.pvpGreatPrefix,
                ultraPrefix = prefs.pvpUltraPrefix,
                dualMoveSymbol = prefs.pvpDualMoveSymbol,
                legacyMoveSymbol = prefs.pvpLegacyMoveSymbol,
                rankDigits = prefs.pvpRankDigits
            )
            val ulSample = PvpRankingEngine.formatPvpNickname(
                speciesName = "Mimikyu",
                league = "U",
                rank = 200,
                dualMoved = false,
                legacyMove = false,
                xxlScore = null,
                xxlSymbol = prefs.xxlSymbol.ifEmpty { "X" },
                scoreDigits = prefs.scoreDigits,
                maxLength = prefs.maxLength,
                greatPrefix = prefs.pvpGreatPrefix,
                ultraPrefix = prefs.pvpUltraPrefix,
                dualMoveSymbol = prefs.pvpDualMoveSymbol,
                legacyMoveSymbol = prefs.pvpLegacyMoveSymbol,
                rankDigits = prefs.pvpRankDigits
            )
            val xxlComboSample = PvpRankingEngine.formatPvpNickname(
                speciesName = "Bulbasaur",
                league = "G",
                rank = 10,
                dualMoved = true,
                legacyMove = true,
                xxlScore = 1080,
                xxlSymbol = prefs.xxlSymbol.ifEmpty { "X" },
                scoreDigits = prefs.scoreDigits,
                maxLength = prefs.maxLength,
                greatPrefix = prefs.pvpGreatPrefix,
                ultraPrefix = prefs.pvpUltraPrefix,
                dualMoveSymbol = prefs.pvpDualMoveSymbol,
                legacyMoveSymbol = prefs.pvpLegacyMoveSymbol,
                rankDigits = prefs.pvpRankDigits
            )
            val xxsComboSample = PvpRankingEngine.formatPvpNickname(
                speciesName = "Bulbasaur",
                league = "G",
                rank = 10,
                dualMoved = true,
                legacyMove = true,
                xxlScore = 240,
                xxlSymbol = prefs.xxsSymbol.ifEmpty { "x" },
                scoreDigits = prefs.xxsScoreDigits,
                maxLength = prefs.maxLength,
                greatPrefix = prefs.pvpGreatPrefix,
                ultraPrefix = prefs.pvpUltraPrefix,
                dualMoveSymbol = prefs.pvpDualMoveSymbol,
                legacyMoveSymbol = prefs.pvpLegacyMoveSymbol,
                rankDigits = prefs.pvpRankDigits
            )
            tvPvpNamingPreview.text =
                "Great (2+):  $glSample\nShadow/Pur:  $glShadowSample · $glPurifiedSample\nUltra (1m):  $ulSample\nXXL + PvP:   $xxlComboSample\nXXS + PvP:   $xxsComboSample"

            suppressPvpNamingWatchers = true
            if (::etPvpShadowPrefix.isInitialized && etPvpShadowPrefix.text.toString() != prefs.pvpShadowPrefix) {
                etPvpShadowPrefix.setText(prefs.pvpShadowPrefix)
                etPvpShadowPrefix.setSelection(etPvpShadowPrefix.text.length)
            }
            if (::etPvpPurifiedPrefix.isInitialized && etPvpPurifiedPrefix.text.toString() != prefs.pvpPurifiedPrefix) {
                etPvpPurifiedPrefix.setText(prefs.pvpPurifiedPrefix)
                etPvpPurifiedPrefix.setSelection(etPvpPurifiedPrefix.text.length)
            }
            suppressPvpNamingWatchers = false

            val presetMap = mapOf(
                "circled" to ("Ⓢ" to "Ⓟ"),
                "dots" to ("●" to "○"),
                "letters" to ("S" to "P"),
                "off" to ("" to "")
            )
            for ((presetId, chip) in pvpStatusPresetChipViews) {
                val pair = presetMap[presetId]
                val active = pair != null && prefs.pvpShadowPrefix == pair.first && prefs.pvpPurifiedPrefix == pair.second
                chip.setTextColor(if (active) Color.WHITE else Color.parseColor("#334155"))
                chip.background = GradientDrawable().apply {
                    cornerRadius = dp(8).toFloat()
                    setColor(Color.parseColor(if (active) "#0F172A" else "#F1F5F9"))
                    setStroke(dp(1), Color.parseColor(if (active) "#0F172A" else "#CBD5E1"))
                }
            }

            for ((digits, chip) in pvpRankPadChipViews) {
                val active = prefs.pvpRankDigits == digits
                chip.setTextColor(if (active) Color.WHITE else Color.parseColor("#334155"))
                chip.background = GradientDrawable().apply {
                    cornerRadius = dp(8).toFloat()
                    setColor(Color.parseColor(if (active) "#2563EB" else "#F1F5F9"))
                    setStroke(dp(1), Color.parseColor(if (active) "#2563EB" else "#CBD5E1"))
                }
            }
        }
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
        manualGreatCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(3)
            }
        }
        manualUltraCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(3)
                marginEnd = dp(3)
            }
        }
        manualIvCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(3)
            }
        }
        manualThreeColRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(10)
            }
            addView(manualGreatCol)
            addView(manualUltraCol)
            addView(manualIvCol)
        }
        val btnCopyManual = createActionButton("Copy Active Nickname", "#2563EB") {
            if (manualCurrentNickname.isNotEmpty()) {
                val cb = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cb.setPrimaryClip(ClipData.newPlainText("PokeScale Nickname", manualCurrentNickname))
                Toast.makeText(this, "Copied $manualCurrentNickname", Toast.LENGTH_SHORT).show()
            }
        }
        resultCard.addView(resultTopRow)
        resultCard.addView(tvManualBreakdown)
        resultCard.addView(manualThreeColRow)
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

        val flagsStripLabel = TextView(this).apply {
            text = "Move & Special Traits (for PvP Tap-to-Log)"
            setTextColor(Color.parseColor("#475569"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(10), 0, dp(5))
        }
        val manualFlagsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun makeManualFlagBtn(label: String, marginEndDp: Int, onClick: () -> Unit): TextView =
            TextView(this).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(7), dp(7), dp(7), dp(7))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (marginEndDp > 0) marginEnd = dp(marginEndDp)
                }
                setOnClickListener { onClick() }
            }
        btnManualDualChip = makeManualFlagBtn("2nd", 4) {
            manualDualMoveFlag = !manualDualMoveFlag
            recalculateManualWhatIf()
        }
        btnManualLegacyChip = makeManualFlagBtn("Legacy", 4) {
            manualLegacyFlag = !manualLegacyFlag
            recalculateManualWhatIf()
        }
        btnManualShadowChip = makeManualFlagBtn("Shadow", 4) {
            manualShadowFlag = !manualShadowFlag
            if (manualShadowFlag) manualPurifiedFlag = false
            recalculateManualWhatIf()
        }
        btnManualPurifiedChip = makeManualFlagBtn("Purified", 4) {
            manualPurifiedFlag = !manualPurifiedFlag
            if (manualPurifiedFlag) manualShadowFlag = false
            recalculateManualWhatIf()
        }
        btnManualLuckyChip = makeManualFlagBtn("Lucky", 0) {
            manualLuckyFlag = !manualLuckyFlag
            recalculateManualWhatIf()
        }
        manualFlagsRow.addView(btnManualDualChip)
        manualFlagsRow.addView(btnManualLegacyChip)
        manualFlagsRow.addView(btnManualShadowChip)
        manualFlagsRow.addView(btnManualPurifiedChip)
        manualFlagsRow.addView(btnManualLuckyChip)
        formCard.addView(flagsStripLabel)
        formCard.addView(manualFlagsRow)

        manualGenderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        val genderLbl = TextView(this).apply {
            text = "Gender:"
            setTextColor(Color.parseColor("#475569"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, dp(8), 0)
        }
        manualGenderRow.addView(genderLbl)
        manualGenderChipViews.clear()
        val genderOpts = listOf(
            PokemonGender.UNKNOWN to "All",
            PokemonGender.MALE to "♂ Male",
            PokemonGender.FEMALE to "♀ Female"
        )
        for ((idx, pair) in genderOpts.withIndex()) {
            val (gVal, gLabel) = pair
            val chip = TextView(this).apply {
                text = gLabel
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(6), dp(8), dp(6))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < genderOpts.lastIndex) marginEnd = dp(5)
                }
                setOnClickListener {
                    manualGenderOverride = gVal
                    val curSp = manualSelectedSpecies
                    if (curSp != null && gVal != PokemonGender.UNKNOWN) {
                        val targetSibling = manualSpeciesCatalog.firstOrNull {
                            it.dexNumber == curSp.dexNumber && it.form.equals(gVal.name, ignoreCase = true)
                        }
                        if (targetSibling != null) {
                            manualSelectedSpecies = targetSibling
                            suppressManualWatchers = true
                            acManualSpeciesView.setText(targetSibling.name, false)
                            suppressManualWatchers = false
                        }
                    }
                    recalculateManualWhatIf()
                }
            }
            manualGenderChipViews[gVal] = chip
            manualGenderRow.addView(chip)
        }
        formCard.addView(manualGenderRow)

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
                manualGenderOverride = ShowcaseEngine.requiredGenderForSpecies(found)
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
        if (manualSizeClass != "XL" && manualSelectedOptionKey == "xl-size") {
            manualSelectedOptionKey = "default"
        }

        val prefs = ShowcaseEngine.loadNamingPreferences(this)
        val effShadow = !manualPurifiedFlag && manualShadowFlag
        val effPurified = manualPurifiedFlag
        val effGender = when {
            manualGenderOverride != PokemonGender.UNKNOWN -> manualGenderOverride
            sp != null -> ShowcaseEngine.requiredGenderForSpecies(sp)
            else -> PokemonGender.UNKNOWN
        }
        val showGenderRow = sp != null && PvpRankingEngine.isGenderSensitivePvpSpecies(sp, manualSpeciesCatalog)
        if (::manualGenderRow.isInitialized) {
            manualGenderRow.visibility = if (showGenderRow) View.VISIBLE else View.GONE
            for ((gVal, chip) in manualGenderChipViews) {
                val active = effGender == gVal
                val bgHex = when {
                    active && gVal == PokemonGender.MALE -> "#0284C7"
                    active && gVal == PokemonGender.FEMALE -> "#DB2777"
                    active -> "#0F172A"
                    else -> "#F1F5F9"
                }
                chip.setTextColor(Color.parseColor(if (active) "#FFFFFF" else "#334155"))
                chip.background = GradientDrawable().apply {
                    cornerRadius = dp(8).toFloat()
                    setColor(Color.parseColor(bgHex))
                    setStroke(dp(1), Color.parseColor(if (active) bgHex else "#CBD5E1"))
                }
            }
        }
        val manualComboScore = when {
            manualSizeClass == "XXL" && prefs.pvpDefaultXxlCombo && score.totalScore > 0 -> score.totalScore
            manualSizeClass == "XXS" && prefs.pvpDefaultXxsCombo && score.totalScore > 0 -> score.totalScore
            else -> null
        }
        val manualComboSymbol = if (manualSizeClass == "XXS") {
            prefs.xxsSymbol.ifEmpty { "x" }
        } else {
            prefs.xxlSymbol.ifEmpty { "X" }
        }
        val manualComboDigits = if (manualSizeClass == "XXS") {
            prefs.xxsScoreDigits
        } else {
            prefs.scoreDigits
        }
        val defaultNick = ShowcaseEngine.formatShowcaseNickname(
            speciesName = spName,
            sizeClass = manualSizeClass,
            totalScore = score.totalScore,
            config = prefs,
            ivAttack = atk,
            ivDefense = def,
            ivHp = hp,
            includeHexIvs = true,
            dualMoved = manualDualMoveFlag,
            legacyMove = manualLegacyFlag,
            isShadow = effShadow,
            isPurified = effPurified
        )
        val ivsOnlyNick = ShowcaseEngine.formatShowcaseNickname(
            speciesName = spName,
            sizeClass = manualSizeClass,
            totalScore = score.totalScore,
            config = prefs,
            ivAttack = atk,
            ivDefense = def,
            ivHp = hp,
            includeHexIvs = true,
            ivsOnly = true,
            dualMoved = manualDualMoveFlag,
            legacyMove = manualLegacyFlag,
            isShadow = effShadow,
            isPurified = effPurified
        )
        val xlSizeNick = if (manualSizeClass == "XL") {
            ShowcaseEngine.formatShowcaseNickname(
                speciesName = spName,
                sizeClass = "XL",
                totalScore = score.totalScore,
                config = prefs,
                ivAttack = atk,
                ivDefense = def,
                ivHp = hp,
                includeHexIvs = true,
                forceIncludeSize = true,
                dualMoved = manualDualMoveFlag,
                legacyMove = manualLegacyFlag,
                isShadow = effShadow,
                isPurified = effPurified
            )
        } else {
            ""
        }

        fun styleManualFlagBtn(btn: TextView, active: Boolean, activeBg: String) {
            btn.setTextColor(Color.parseColor(if (active) "#FFFFFF" else "#334155"))
            btn.background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(Color.parseColor(if (active) activeBg else "#F1F5F9"))
                setStroke(dp(1), Color.parseColor(if (active) activeBg else "#CBD5E1"))
            }
        }
        if (::btnManualDualChip.isInitialized) {
            styleManualFlagBtn(btnManualDualChip, manualDualMoveFlag, "#059669")
            styleManualFlagBtn(btnManualLegacyChip, manualLegacyFlag, "#0284C7")
            styleManualFlagBtn(btnManualShadowChip, manualShadowFlag, "#6D28D9")
            styleManualFlagBtn(btnManualPurifiedChip, manualPurifiedFlag, "#0369A1")
            styleManualFlagBtn(btnManualLuckyChip, manualLuckyFlag, "#D97706")
        }

        val ivTotal = atk + def + hp
        val isMasterEligible = PvpCandidateStore.isMasterLeagueEligibleIv(atk, def, hp)
        val ivPctInt = ((ivTotal / 45.0) * 100.0).roundToInt()
        val manualScanSnapshot = ActivePokemonScan(
            speciesName = spName,
            cp = null,
            baseHeight = speciesBaseH,
            baseWeight = speciesBaseW,
            xxlMaxRatio = speciesK,
            heightM = hVal,
            weightKg = wVal,
            sizeClass = manualSizeClass,
            ivAttack = atk,
            ivDefense = def,
            ivHp = hp,
            ivLinked = true,
            stepBadge = "Manual What-If",
            score = score,
            nickname = defaultNick,
            dualMoved = manualDualMoveFlag,
            legacyMove = manualLegacyFlag,
            isShadow = manualShadowFlag,
            isPurified = manualPurifiedFlag,
            isLucky = manualLuckyFlag,
            gender = effGender
        )

        fun buildManualColHeader(title: String, colorHex: String): TextView =
            TextView(this).apply {
                text = title
                setTextColor(Color.parseColor(colorHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
                setPadding(dp(2), 0, dp(2), dp(3))
            }

        fun buildManualOptionBtn(
            topLabel: String,
            subLabel: String,
            optKey: String,
            targetNick: String,
            bgHex: String,
            strokeHex: String,
            textHex: String,
            onBeforeCopyLog: (() -> String?)? = null
        ): TextView {
            val isSelected = manualSelectedOptionKey == optKey
            return TextView(this).apply {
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
                setPadding(dp(6), dp(5), dp(6), dp(5))
                background = GradientDrawable().apply {
                    cornerRadius = dp(8).toFloat()
                    setColor(Color.parseColor(if (isSelected) "#059669" else bgHex))
                    setStroke(dp(1), Color.parseColor(if (isSelected) "#34D399" else strokeHex))
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(5) }
                setOnClickListener {
                    manualSelectedOptionKey = optKey
                    val cb = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cb.setPrimaryClip(ClipData.newPlainText("PokeScale Nickname", targetNick))
                    val logNote = onBeforeCopyLog?.invoke()
                    Toast.makeText(
                        this@MainActivity,
                        if (logNote != null) "Copied $targetNick · $logNote" else "Copied $targetNick",
                        Toast.LENGTH_SHORT
                    ).show()
                    recalculateManualWhatIf()
                }
            }
        }

        // Populate Three-Column Layout: Col 1 = Great | Col 2 = Ultra | Col 3 = IVs (+ Conditional Size)
        manualGreatCol.removeAllViews()
        manualUltraCol.removeAllViews()
        manualIvCol.removeAllViews()

        manualGreatCol.addView(buildManualColHeader("Great", "#7DD3FC"))
        manualUltraCol.addView(buildManualColHeader("Ultra", "#FCD34D"))
        manualIvCol.addView(buildManualColHeader("IVs", "#CBD5E1"))

        manualIvCol.addView(
            buildManualOptionBtn(
                topLabel = if (isMasterEligible) "$ivPctInt% ML" else "IVs Only",
                subLabel = ivsOnlyNick,
                optKey = "ivs-only",
                targetNick = ivsOnlyNick,
                bgHex = if (isMasterEligible) "#78350F" else "#1E293B",
                strokeHex = if (isMasterEligible) "#FBBF24" else "#64748B",
                textHex = if (isMasterEligible) "#FEF3C7" else "#F1F5F9"
            ) {
                if (!isMasterEligible) return@buildManualOptionBtn null
                val mlRec = PvpCandidateStore.buildFromIvsOnlyTap(
                    scan = manualScanSnapshot,
                    ivsOnlyNickname = ivsOnlyNick,
                    dualMoved = manualDualMoveFlag,
                    legacyMove = manualLegacyFlag,
                    isShadow = manualShadowFlag,
                    isPurified = manualPurifiedFlag,
                    isLucky = manualLuckyFlag,
                    catalog = manualSpeciesCatalog,
                    namingPrefs = prefs,
                    sourceDevice = "android-manual"
                )
                if (mlRec != null) {
                    PvpCandidateStore.upsert(this, mlRec)
                    GoogleDrivePvpSync.scheduleSync(this) { refreshPvpScansList() }
                    refreshPvpScansList()
                    "Logged ML #${mlRec.rank}"
                } else {
                    null
                }
            }
        )
        val shadowSym = ShowcaseEngine.takeCodePoints(prefs.pvpShadowPrefix, 2)
        val purifiedSym = ShowcaseEngine.takeCodePoints(prefs.pvpPurifiedPrefix, 2)
        val activeStatusSym = when {
            effPurified -> purifiedSym
            effShadow -> shadowSym
            else -> ""
        }
        val purEval = if (effShadow && sp != null) {
            PvpRankingEngine.evaluatePurifiedPvpStages(sp, atk, def, hp, manualSpeciesCatalog, null, effGender)
        } else {
            null
        }
        var purIvsOnlyNick = ""
        if (purEval != null && PvpCandidateStore.isMasterLeagueEligibleIv(purEval.purifiedAtk, purEval.purifiedDef, purEval.purifiedHp)) {
            val purIvPct = (((purEval.purifiedAtk + purEval.purifiedDef + purEval.purifiedHp) / 45.0) * 100.0).roundToInt()
            purIvsOnlyNick = ShowcaseEngine.formatShowcaseNickname(
                speciesName = spName,
                sizeClass = manualSizeClass,
                totalScore = score.totalScore,
                config = prefs,
                ivAttack = purEval.purifiedAtk,
                ivDefense = purEval.purifiedDef,
                ivHp = purEval.purifiedHp,
                includeHexIvs = true,
                ivsOnly = true,
                dualMoved = manualDualMoveFlag,
                legacyMove = manualLegacyFlag,
                isShadow = false,
                isPurified = true
            )
            manualIvCol.addView(
                buildManualOptionBtn(
                    topLabel = "Pur $purIvPct% ML",
                    subLabel = purIvsOnlyNick,
                    optKey = "ivs-only-purified",
                    targetNick = purIvsOnlyNick,
                    bgHex = "#0369A1",
                    strokeHex = "#38BDF8",
                    textHex = "#E0F2FE"
                ) {
                    val purScan = manualScanSnapshot.copy(
                        cp = purEval.purifiedCurrentCp,
                        ivAttack = purEval.purifiedAtk,
                        ivDefense = purEval.purifiedDef,
                        ivHp = purEval.purifiedHp,
                        isShadow = false,
                        isPurified = true
                    )
                    val mlRec = PvpCandidateStore.buildFromIvsOnlyTap(
                        scan = purScan,
                        ivsOnlyNickname = purIvsOnlyNick,
                        dualMoved = manualDualMoveFlag,
                        legacyMove = manualLegacyFlag,
                        isShadow = false,
                        isPurified = true,
                        isLucky = manualLuckyFlag,
                        catalog = manualSpeciesCatalog,
                        namingPrefs = prefs,
                        sourceDevice = "android-manual"
                    )
                    if (mlRec != null) {
                        PvpCandidateStore.upsert(this, mlRec)
                        GoogleDrivePvpSync.scheduleSync(this) { refreshPvpScansList() }
                        refreshPvpScansList()
                        "Logged Pur ML #${mlRec.rank}"
                    } else {
                        null
                    }
                }
            )
        }

        if (manualSizeClass == "XL" && xlSizeNick.isNotEmpty()) {
            manualIvCol.addView(
                buildManualOptionBtn(
                    topLabel = "XL Size",
                    subLabel = xlSizeNick,
                    optKey = "xl-size",
                    targetNick = xlSizeNick,
                    bgHex = "#78350F",
                    strokeHex = "#FBBF24",
                    textHex = "#FEF3C7"
                )
            )
        } else if (manualSizeClass == "XXL" || manualSizeClass == "XXS") {
            manualIvCol.addView(
                buildManualOptionBtn(
                    topLabel = "$manualSizeClass Size",
                    subLabel = defaultNick,
                    optKey = "default",
                    targetNick = defaultNick,
                    bgHex = "#0F172A",
                    strokeHex = "#38BDF8",
                    textHex = "#BAE6FD"
                )
            )
        }

        var resolvedPvpNick: String? = null
        var greatCount = 0
        var ultraCount = 0
        if (sp != null) {
            val eval = PvpRankingEngine.evaluatePvpStages(
                species = sp,
                ivAttack = atk,
                ivDefense = def,
                ivHp = hp,
                catalog = manualSpeciesCatalog,
                observedCp = null,
                gender = effGender
            )
            for (stage in eval.stages) {
                val shortName = PvpRankingEngine.formatPvpStageLabel(stage.species.name)
                for (entry in stage.leagues) {
                    val formatted = PvpRankingEngine.formatPvpNickname(
                        speciesName = stage.species.name,
                        league = entry.league,
                        rank = entry.rank,
                        dualMoved = manualDualMoveFlag,
                        legacyMove = manualLegacyFlag,
                        isShadow = effShadow,
                        isPurified = effPurified,
                        shadowPrefix = prefs.pvpShadowPrefix,
                        purifiedPrefix = prefs.pvpPurifiedPrefix,
                        xxlScore = manualComboScore,
                        xxlSymbol = manualComboSymbol,
                        scoreDigits = manualComboDigits,
                        maxLength = prefs.maxLength,
                        greatPrefix = prefs.pvpGreatPrefix,
                        ultraPrefix = prefs.pvpUltraPrefix,
                        dualMoveSymbol = prefs.pvpDualMoveSymbol,
                        legacyMoveSymbol = prefs.pvpLegacyMoveSymbol,
                        rankDigits = prefs.pvpRankDigits
                    )
                    val optKey = "pvp:${stage.species.name}:${entry.league}"
                    if (manualSelectedOptionKey == optKey) {
                        resolvedPvpNick = formatted
                    }
                    val isGreat = entry.league == "G"
                    val leagueTag = if (isGreat) prefs.pvpGreatPrefix else prefs.pvpUltraPrefix
                    val targetCol = if (isGreat) manualGreatCol else manualUltraCol
                    targetCol.addView(
                        buildManualOptionBtn(
                            topLabel = "$leagueTag$activeStatusSym#${entry.rank} $shortName @${entry.targetCp}CP",
                            subLabel = formatted,
                            optKey = optKey,
                            targetNick = formatted,
                            bgHex = if (isGreat) "#1E3A8A" else "#78350F",
                            strokeHex = if (isGreat) "#38BDF8" else "#FBBF24",
                            textHex = if (isGreat) "#E0F2FE" else "#FEF3C7"
                        ) {
                            val rec = PvpCandidateStore.buildFromPvpLeagueTap(
                                scan = manualScanSnapshot,
                                targetStageSpecies = stage.species,
                                leagueEntry = entry,
                                pvpNickname = formatted,
                                dualMoved = manualDualMoveFlag,
                                legacyMove = manualLegacyFlag,
                                isShadow = effShadow,
                                isPurified = effPurified,
                                isLucky = manualLuckyFlag,
                                catalog = manualSpeciesCatalog,
                                namingPrefs = prefs,
                                sourceDevice = "android-manual"
                            )
                            if (rec != null) {
                                PvpCandidateStore.upsert(this, rec)
                                GoogleDrivePvpSync.scheduleSync(this) { refreshPvpScansList() }
                                refreshPvpScansList()
                                "Logged ${rec.league}L #${rec.rank}"
                            } else {
                                null
                            }
                        }
                    )
                    if (isGreat) greatCount++ else ultraCount++
                }
            }
            if (purEval != null) {
                var addedPurGreat = false
                var addedPurUltra = false
                for (stage in purEval.evaluation.stages) {
                    val shortName = PvpRankingEngine.formatPvpStageLabel(stage.species.name)
                    for (entry in stage.leagues) {
                        val isGreat = entry.league == "G"
                        val targetCol = if (isGreat) manualGreatCol else manualUltraCol
                        if (isGreat && !addedPurGreat) {
                            addedPurGreat = true
                            manualGreatCol.addView(
                                buildManualColHeader(
                                    "Purify (+2) ${purEval.purifiedAtk}/${purEval.purifiedDef}/${purEval.purifiedHp}",
                                    "#38BDF8"
                                )
                            )
                        } else if (!isGreat && !addedPurUltra) {
                            addedPurUltra = true
                            manualUltraCol.addView(
                                buildManualColHeader(
                                    "Purify (+2) ${purEval.purifiedAtk}/${purEval.purifiedDef}/${purEval.purifiedHp}",
                                    "#38BDF8"
                                )
                            )
                        }
                        val formatted = PvpRankingEngine.formatPvpNickname(
                            speciesName = stage.species.name,
                            league = entry.league,
                            rank = entry.rank,
                            dualMoved = manualDualMoveFlag,
                            legacyMove = manualLegacyFlag,
                            isShadow = false,
                            isPurified = true,
                            shadowPrefix = prefs.pvpShadowPrefix,
                            purifiedPrefix = prefs.pvpPurifiedPrefix,
                            xxlScore = manualComboScore,
                            xxlSymbol = manualComboSymbol,
                            scoreDigits = manualComboDigits,
                            maxLength = prefs.maxLength,
                            greatPrefix = prefs.pvpGreatPrefix,
                            ultraPrefix = prefs.pvpUltraPrefix,
                            dualMoveSymbol = prefs.pvpDualMoveSymbol,
                            legacyMoveSymbol = prefs.pvpLegacyMoveSymbol,
                            rankDigits = prefs.pvpRankDigits
                        )
                        val optKey = "pvp-pur:${stage.species.name}:${entry.league}"
                        if (manualSelectedOptionKey == optKey) {
                            resolvedPvpNick = formatted
                        }
                        val leagueTag = if (isGreat) prefs.pvpGreatPrefix else prefs.pvpUltraPrefix
                        targetCol.addView(
                            buildManualOptionBtn(
                                topLabel = "$leagueTag$purifiedSym#${entry.rank} $shortName @${entry.targetCp}CP",
                                subLabel = formatted,
                                optKey = optKey,
                                targetNick = formatted,
                                bgHex = "#0369A1",
                                strokeHex = "#38BDF8",
                                textHex = "#E0F2FE"
                            ) {
                                val purScan = manualScanSnapshot.copy(
                                    cp = purEval.purifiedCurrentCp,
                                    ivAttack = purEval.purifiedAtk,
                                    ivDefense = purEval.purifiedDef,
                                    ivHp = purEval.purifiedHp,
                                    isShadow = false,
                                    isPurified = true
                                )
                                val rec = PvpCandidateStore.buildFromPvpLeagueTap(
                                    scan = purScan,
                                    targetStageSpecies = stage.species,
                                    leagueEntry = entry,
                                    pvpNickname = formatted,
                                    dualMoved = manualDualMoveFlag,
                                    legacyMove = manualLegacyFlag,
                                    isShadow = false,
                                    isPurified = true,
                                    isLucky = manualLuckyFlag,
                                    catalog = manualSpeciesCatalog,
                                    namingPrefs = prefs,
                                    sourceDevice = "android-manual"
                                )
                                if (rec != null) {
                                    PvpCandidateStore.upsert(this, rec)
                                    GoogleDrivePvpSync.scheduleSync(this) { refreshPvpScansList() }
                                    refreshPvpScansList()
                                    "Logged Pur ${rec.league}L #${rec.rank}"
                                } else {
                                    null
                                }
                            }
                        )
                        if (isGreat) greatCount++ else ultraCount++
                    }
                }
            }
        }
        if (greatCount == 0) {
            manualGreatCol.addView(
                TextView(this).apply {
                    text = "—"
                    setTextColor(Color.parseColor("#94A3B8"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    typeface = Typeface.MONOSPACE
                    setPadding(dp(4), dp(6), dp(4), dp(6))
                }
            )
        }
        if (ultraCount == 0) {
            manualUltraCol.addView(
                TextView(this).apply {
                    text = "Max ≤1500"
                    setTextColor(Color.parseColor("#94A3B8"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    typeface = Typeface.MONOSPACE
                    setPadding(dp(4), dp(6), dp(4), dp(6))
                }
            )
        }

        val activeNick = when (manualSelectedOptionKey) {
            "ivs-only" -> ivsOnlyNick
            "ivs-only-purified" -> purIvsOnlyNick.ifEmpty { defaultNick }
            "xl-size" -> xlSizeNick.ifEmpty { defaultNick }
            else -> resolvedPvpNick ?: defaultNick
        }
        manualCurrentNickname = activeNick
        tvManualNickname.text = activeNick

        val showScore = ShowcaseEngine.shouldShowShowcaseScore(
            manualSizeClass,
            manualSelectedOptionKey == "xl-size"
        )
        if (showScore) {
            tvManualScore.text = String.format(Locale.US, "%,d pts", score.totalScore)
            tvManualBreakdown.text =
                "H ${score.heightPoints} · W ${score.weightPoints} · IV ${score.ivPoints} · XXL +${score.xxlBonus} (Range ${score.minScore}–${score.maxScore})"
        } else {
            tvManualScore.text = "IVs $atk/$def/$hp"
            tvManualBreakdown.text = if (manualSizeClass == "XL") {
                "XL omits sizing by default · Tap 'XL Size' in IVs column to show & include XL score"
            } else {
                "$manualSizeClass · Sizing & Showcase score omitted"
            }
        }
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
        DistributionHooks.onActivityResumed(this) {
            refreshDistributionUi()
        }
        refreshDistributionUi()
        refreshStatusLabels()
        refreshNamingPreview()
        refreshPvpScansList()
        if (GoogleDrivePvpSync.isConnected(this) && !isDriveSyncBusy) {
            triggerDriveSyncNow(silent = true)
        }
    }

    private fun buildPvpScansSection(catalog: List<PokemonSpeciesEntry>): LinearLayout {
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        // 1. Status Header + Google Drive Sync + Import Card
        val statusCard = createCardLayout()
        val headerTitle = TextView(this).apply {
            text = "PvP Candidate Log & SilphScope Sync"
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
        }
        tvPvpCountStatus = TextView(this).apply {
            setTextColor(Color.parseColor("#334155"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, dp(4), 0, dp(2))
        }
        tvDriveSyncStatus = TextView(this).apply {
            setTextColor(Color.parseColor("#475569"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10), dp(7), dp(10), dp(7))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(4)
                bottomMargin = dp(8)
            }
        }

        val syncActionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        fun smallHeaderBtn(label: String, bgHex: String, fgHex: String, marginEndDp: Int, onClick: () -> Unit): TextView =
            TextView(this).apply {
                text = label
                setTextColor(Color.parseColor(fgHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(9), dp(8), dp(9))
                background = GradientDrawable().apply {
                    cornerRadius = dp(9).toFloat()
                    setColor(Color.parseColor(bgHex))
                    if (bgHex == "#F1F5F9") setStroke(dp(1), Color.parseColor("#CBD5E1"))
                }
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (marginEndDp > 0) marginEnd = dp(marginEndDp)
                }
                setOnClickListener { onClick() }
            }

        btnDriveSyncNow = smallHeaderBtn("Sign in & Sync Drive", "#0284C7", "#FFFFFF", 5) {
            triggerDriveSyncNow(silent = false)
        }
        btnDriveToggleSetup = smallHeaderBtn("Drive Options", "#F1F5F9", "#0F172A", 5) {
            pvpDriveSetupBox.visibility = if (pvpDriveSetupBox.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        val btnImportCsv = smallHeaderBtn("Import CSV", "#F1F5F9", "#0F172A", 0) {
            openCsvImportDialog(catalog)
        }
        syncActionRow.addView(btnDriveSyncNow)
        syncActionRow.addView(btnDriveToggleSetup)
        syncActionRow.addView(btnImportCsv)

        // Collapsible Google Drive Account & Optional Custom Client ID Override (drive.file scope)
        pvpDriveSetupBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#F8FAFC"))
                setStroke(dp(1), Color.parseColor("#CBD5E1"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        }
        val driveSetupHint = TextView(this).apply {
            text = "Syncs PokeScale_PvP_Scans_v1.json in your own Google Drive (drive.file scope only). Built-in Client ID is pre-configured—leave override blank unless using a custom Google Cloud project."
            setTextColor(Color.parseColor("#475569"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(0, 0, 0, dp(6))
        }
        etDriveClientId = EditText(this).apply {
            setText(GoogleDrivePvpSync.getCustomSavedClientId(this@MainActivity))
            hint = "Built-in default active (optional custom Client ID)"
            setHintTextColor(Color.parseColor("#94A3B8"))
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.MONOSPACE
            setSingleLine(true)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = createInputBorderDrawable()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        val driveSetupBtnsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val btnConnectDrive = smallHeaderBtn("Sign in with Google", "#2563EB", "#FFFFFF", 6) {
            GoogleDrivePvpSync.saveClientId(this, etDriveClientId.text.toString())
            startNativeDriveAuthorization()
        }
        val btnDisconnectDrive = smallHeaderBtn("Disconnect", "#F1F5F9", "#B91C1C", 0) {
            GoogleDrivePvpSync.disconnect(this)
            refreshPvpScansList()
            Toast.makeText(this, "Disconnected Google Drive sync (local scans kept)", Toast.LENGTH_SHORT).show()
        }
        driveSetupBtnsRow.addView(btnConnectDrive)
        driveSetupBtnsRow.addView(btnDisconnectDrive)
        pvpDriveSetupBox.addView(driveSetupHint)
        pvpDriveSetupBox.addView(etDriveClientId)
        pvpDriveSetupBox.addView(driveSetupBtnsRow)

        statusCard.addView(headerTitle)
        statusCard.addView(tvPvpCountStatus)
        statusCard.addView(tvDriveSyncStatus)
        statusCard.addView(syncActionRow)
        statusCard.addView(pvpDriveSetupBox)
        wrapper.addView(statusCard)

        // 2. Filter Chips & Search Card
        val filterCard = createCardLayout()
        val filterScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        val filterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        pvpFilterChipViews.clear()
        val filterDefs = listOf(
            "all" to "All",
            "G" to "Great",
            "U" to "Ultra",
            "M" to "Master >93%",
            "unsent" to "Unsent Only"
        )
        for ((key, label) in filterDefs) {
            val chip = TextView(this).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(11), dp(7), dp(11), dp(7))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6) }
                setOnClickListener {
                    pvpFilterMode = key
                    refreshPvpScansList()
                }
            }
            pvpFilterChipViews[key] = chip
            filterRow.addView(chip)
        }
        btnPvpGroupChip = TextView(this).apply {
            text = "Group Species"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(11), dp(7), dp(11), dp(7))
            setOnClickListener {
                pvpGroupBySpecies = !pvpGroupBySpecies
                refreshPvpScansList()
            }
        }
        filterRow.addView(btnPvpGroupChip)
        filterScroll.addView(filterRow)

        etPvpSearch = EditText(this).apply {
            hint = "Search species, nickname, or move…"
            setHintTextColor(Color.parseColor("#94A3B8"))
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setSingleLine(true)
            setPadding(dp(11), dp(9), dp(11), dp(9))
            background = createInputBorderDrawable()
            addTextChangedListener(simpleWatcher { q ->
                pvpSearchQuery = q.trim()
                refreshPvpScansList()
            })
        }
        filterCard.addView(filterScroll)
        filterCard.addView(etPvpSearch)
        wrapper.addView(filterCard)

        // 3. Export & Selection Controls Card
        val exportCard = createCardLayout()
        val selRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        val btnSelectUnsent = smallHeaderBtn("Select Unsent", "#F1F5F9", "#0F172A", 5) {
            val filtered = getFilteredPvpCandidates()
            val unsent = filtered.filter { it.sentToSilphScopeAtMs == null }.map { it.id }
            pvpSelectedIds.clear()
            if (unsent.isNotEmpty()) {
                pvpSelectedIds.addAll(unsent)
            } else {
                pvpSelectedIds.addAll(filtered.map { it.id })
            }
            refreshPvpScansList()
        }
        val btnSelectAllFiltered = smallHeaderBtn("Select All", "#F1F5F9", "#0F172A", 5) {
            pvpSelectedIds.clear()
            pvpSelectedIds.addAll(getFilteredPvpCandidates().map { it.id })
            refreshPvpScansList()
        }
        val btnClearSelection = smallHeaderBtn("Clear", "#F1F5F9", "#475569", 0) {
            pvpSelectedIds.clear()
            refreshPvpScansList()
        }
        selRow.addView(btnSelectUnsent)
        selRow.addView(btnSelectAllFiltered)
        selRow.addView(btnClearSelection)

        btnPvpSendSilphScope = createActionButton("Send Selected to SilphScope", "#059669") {
            val selected = resolveSelectedOrFilteredCandidates()
            if (selected.isEmpty()) {
                Toast.makeText(this, "No logged PvP candidates yet", Toast.LENGTH_SHORT).show()
                return@createActionButton
            }
            val res = PvpCandidateStore.sendSelectedToSilphScope(this, selected)
            if (res.sentCount > 0) {
                GoogleDrivePvpSync.scheduleSync(this) { refreshPvpScansList() }
                if (res.launchedApp) {
                    Toast.makeText(this, res.message, Toast.LENGTH_SHORT).show()
                }
                refreshPvpScansList()
            } else {
                Toast.makeText(this, res.message, Toast.LENGTH_SHORT).show()
            }
        }

        val secondaryExportRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        val btnCopyJson = smallHeaderBtn("Copy JSON", "#F1F5F9", "#0F172A", 4) {
            val selected = resolveSelectedOrFilteredCandidates()
            if (selected.isEmpty()) {
                Toast.makeText(this, "No candidates to copy", Toast.LENGTH_SHORT).show()
                return@smallHeaderBtn
            }
            val payload = PvpCandidateStore.buildExportPayloadJson(selected, pretty = true)
            PvpCandidateStore.copyToClipboard(this, "PokeScale PvP JSON", payload)
            Toast.makeText(this, "Copied ${selected.size} candidates (pokescale_pvp_v1 JSON)", Toast.LENGTH_SHORT).show()
        }
        val btnDownloadJson = smallHeaderBtn(".json", "#F1F5F9", "#0F172A", 4) {
            val selected = resolveSelectedOrFilteredCandidates()
            if (selected.isEmpty()) {
                Toast.makeText(this, "No candidates to export", Toast.LENGTH_SHORT).show()
                return@smallHeaderBtn
            }
            pendingDocumentText = PvpCandidateStore.buildExportPayloadJson(selected, pretty = true)
            saveJsonDocumentLauncher.launch("pokescale_pvp_candidates.json")
        }
        val btnExportCsv = smallHeaderBtn("CSV", "#F1F5F9", "#0F172A", 4) {
            val selected = resolveSelectedOrFilteredCandidates()
            if (selected.isEmpty()) {
                Toast.makeText(this, "No candidates to export", Toast.LENGTH_SHORT).show()
                return@smallHeaderBtn
            }
            pendingDocumentText = PvpCandidateStore.buildPokegenieCsv(selected)
            saveCsvDocumentLauncher.launch("pokescale_pvp_export.csv")
        }
        btnPvpPruneSent = smallHeaderBtn("Prune Sent", "#FEF2F2", "#B91C1C", 0) {
            val (_, removed) = PvpCandidateStore.pruneSent(this)
            pvpSelectedIds.clear()
            if (removed > 0) {
                GoogleDrivePvpSync.scheduleSync(this) { refreshPvpScansList() }
            }
            refreshPvpScansList()
            Toast.makeText(this, "Pruned $removed sent candidate(s)", Toast.LENGTH_SHORT).show()
        }
        secondaryExportRow.addView(btnCopyJson)
        secondaryExportRow.addView(btnDownloadJson)
        secondaryExportRow.addView(btnExportCsv)
        secondaryExportRow.addView(btnPvpPruneSent)

        val companionLinksRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(10)
                bottomMargin = dp(2)
            }
        }
        val silphScopeCompanionLink = TextView(this).apply {
            text = makeSubtleLinkText("Companion IV Lab: ", "silphscopepvp.com ↗")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { openExternalUrl("https://silphscopepvp.com") }
        }
        val silphScopeIvLabLink = TextView(this).apply {
            text = makeSubtleLinkText("", "IV Lab ↗")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) }
            setOnClickListener { openExternalUrl("https://silphscopepvp.com/?view=ivlab") }
        }
        companionLinksRow.addView(silphScopeCompanionLink)
        companionLinksRow.addView(silphScopeIvLabLink)

        exportCard.addView(selRow)
        exportCard.addView(btnPvpSendSilphScope)
        exportCard.addView(secondaryExportRow)
        exportCard.addView(companionLinksRow)
        wrapper.addView(exportCard)

        // 4. Candidate Rows List Container
        pvpRowsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        wrapper.addView(pvpRowsContainer)

        pvpScansInitialized = true
        return wrapper
    }

    private fun triggerDriveSyncNow(silent: Boolean) {
        if (!GoogleDrivePvpSync.isConnected(this)) {
            if (!silent) {
                if (GoogleDrivePvpSync.getClientId(this).isNotEmpty()) {
                    startNativeDriveAuthorization()
                    return
                } else {
                    pvpDriveSetupBox.visibility = View.VISIBLE
                    Toast.makeText(this, "Connect Google Drive first", Toast.LENGTH_LONG).show()
                }
            }
            refreshPvpScansList()
            return
        }
        if (isDriveSyncBusy) return
        isDriveSyncBusy = true
        refreshPvpScansList()
        activityScope.launch {
            val res = GoogleDrivePvpSync.syncNow(this@MainActivity)
            isDriveSyncBusy = false
            res.onSuccess { merged ->
                if (!silent) {
                    val email = GoogleDrivePvpSync.getConnectedEmail(this@MainActivity)
                    val who = if (!email.isNullOrBlank()) email else "Google Drive"
                    Toast.makeText(
                        this@MainActivity,
                        "Synced ${merged.size} PvP scan(s) with $who ✓",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                refreshPvpScansList()
                refreshNamingPreview()
            }.onFailure { err ->
                if (!silent && err.message?.contains("expired", ignoreCase = true) == true) {
                    startNativeDriveAuthorization()
                } else {
                    if (!silent) {
                        Toast.makeText(this@MainActivity, err.message ?: "Drive sync failed", Toast.LENGTH_LONG).show()
                    }
                    refreshPvpScansList()
                }
            }
        }
    }

    private fun getFilteredPvpCandidates(): List<PvpCandidateRecord> {
        val q = pvpSearchQuery.lowercase(Locale.US)
        return pvpActiveList.filter { rec ->
            val leagueOk = when (pvpFilterMode) {
                "G" -> rec.league == "G"
                "U" -> rec.league == "U"
                "M" -> rec.league == "M"
                "unsent" -> rec.sentToSilphScopeAtMs == null
                else -> true
            }
            if (!leagueOk) return@filter false
            if (q.isEmpty()) return@filter true
            rec.scannedSpecies.lowercase(Locale.US).contains(q) ||
                rec.targetSpecies.lowercase(Locale.US).contains(q) ||
                rec.pvpNickname.lowercase(Locale.US).contains(q) ||
                rec.detectedMoves.any { it.lowercase(Locale.US).contains(q) }
        }
    }

    private fun resolveSelectedOrFilteredCandidates(): List<PvpCandidateRecord> {
        val filtered = getFilteredPvpCandidates()
        val chosen = filtered.filter { it.id in pvpSelectedIds }
        return if (chosen.isNotEmpty()) chosen else filtered
    }

    private fun refreshPvpScansList() {
        if (!pvpScansInitialized) return
        pvpActiveList = PvpCandidateStore.getActiveCandidates(this)
        val activeIds = pvpActiveList.map { it.id }.toSet()
        pvpSelectedIds.retainAll(activeIds)

        val unsentCount = pvpActiveList.count { it.sentToSilphScopeAtMs == null }
        tvPvpCountStatus.text = "${pvpActiveList.size} logged candidate(s) · $unsentCount unsent · Tap GL/UL or ≥94% ML IVs Only to log"

        val driveSnap = GoogleDrivePvpSync.getStatusSnapshot(this)
        tvDriveSyncStatus.text = if (isDriveSyncBusy) {
            "↻ Authorizing & syncing with Google Drive…"
        } else {
            driveSnap.statusText
        }
        val (badgeBg, badgeBorder, badgeText) = when {
            isDriveSyncBusy -> Triple("#E0F2FE", "#7DD3FC", "#0369A1")
            driveSnap.connected -> Triple("#ECFDF5", "#6EE7B7", "#047857")
            else -> Triple("#F1F5F9", "#CBD5E1", "#475569")
        }
        tvDriveSyncStatus.setTextColor(Color.parseColor(badgeText))
        tvDriveSyncStatus.background = GradientDrawable().apply {
            cornerRadius = dp(9).toFloat()
            setColor(Color.parseColor(badgeBg))
            setStroke(dp(1), Color.parseColor(badgeBorder))
        }
        btnDriveSyncNow.text = when {
            isDriveSyncBusy -> "Syncing…"
            driveSnap.connected -> "↻ Sync Now"
            else -> "Sign in & Sync Drive"
        }
        btnDriveSyncNow.background = GradientDrawable().apply {
            cornerRadius = dp(9).toFloat()
            setColor(Color.parseColor(if (driveSnap.connected) "#0F172A" else "#0284C7"))
        }

        for ((key, chip) in pvpFilterChipViews) {
            val active = pvpFilterMode == key
            chip.setTextColor(Color.parseColor(if (active) "#FFFFFF" else "#334155"))
            chip.background = GradientDrawable().apply {
                cornerRadius = dp(9).toFloat()
                setColor(Color.parseColor(if (active) "#0F172A" else "#F1F5F9"))
                setStroke(dp(1), Color.parseColor(if (active) "#0F172A" else "#CBD5E1"))
            }
        }
        btnPvpGroupChip.setTextColor(Color.parseColor(if (pvpGroupBySpecies) "#FFFFFF" else "#334155"))
        btnPvpGroupChip.background = GradientDrawable().apply {
            cornerRadius = dp(9).toFloat()
            setColor(Color.parseColor(if (pvpGroupBySpecies) "#0284C7" else "#F1F5F9"))
            setStroke(dp(1), Color.parseColor(if (pvpGroupBySpecies) "#0284C7" else "#CBD5E1"))
        }

        val filtered = getFilteredPvpCandidates()
        val selectedFilteredCount = filtered.count { it.id in pvpSelectedIds }
        btnPvpSendSilphScope.text = if (selectedFilteredCount > 0) {
            "Send $selectedFilteredCount Selected to SilphScope"
        } else {
            "Send Filtered (${filtered.size}) to SilphScope"
        }

        pvpRowsContainer.removeAllViews()
        if (filtered.isEmpty()) {
            val emptyCard = createCardLayout()
            emptyCard.addView(
                TextView(this).apply {
                    text = if (pvpActiveList.isEmpty()) {
                        "No PvP scans logged yet.\nTap a Great League, Ultra League, or ≥94% Master League (ML) option in the Scanner HUD or What-If calculator, or tap Import CSV to import PokéGenie / Calcy IV scans."
                    } else {
                        "No logged PvP candidates match the active filter."
                    }
                    setTextColor(Color.parseColor("#64748B"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                }
            )
            if (pvpActiveList.isEmpty()) {
                emptyCard.addView(
                    TextView(this).apply {
                        text = makeSubtleLinkText("Analyze exported rosters at ", "silphscopepvp.com ↗")
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        setPadding(0, dp(8), 0, 0)
                        setOnClickListener { openExternalUrl("https://silphscopepvp.com") }
                    }
                )
            }
            pvpRowsContainer.addView(emptyCard)
            return
        }

        val orderedRows = if (pvpGroupBySpecies) {
            filtered.sortedWith(compareBy<PvpCandidateRecord>({ it.targetSpecies }, { it.rank }))
        } else {
            filtered
        }

        var lastGroupSpecies: String? = null
        for (rec in orderedRows) {
            if (pvpGroupBySpecies && rec.targetSpecies != lastGroupSpecies) {
                lastGroupSpecies = rec.targetSpecies
                pvpRowsContainer.addView(
                    TextView(this).apply {
                        text = rec.targetSpecies
                        setTextColor(Color.parseColor("#0F172A"))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        typeface = Typeface.DEFAULT_BOLD
                        setPadding(dp(4), dp(6), dp(4), dp(4))
                    }
                )
            }

            val card = createCardLayout().apply {
                setPadding(dp(12), dp(11), dp(12), dp(11))
            }
            val topLine = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val cb = CheckBox(this).apply {
                isChecked = rec.id in pvpSelectedIds
                setOnCheckedChangeListener { _, checked ->
                    if (checked) pvpSelectedIds.add(rec.id) else pvpSelectedIds.remove(rec.id)
                    val countNow = getFilteredPvpCandidates().count { it.id in pvpSelectedIds }
                    btnPvpSendSilphScope.text = if (countNow > 0) {
                        "Send $countNow Selected to SilphScope"
                    } else {
                        "Send Filtered (${filtered.size}) to SilphScope"
                    }
                }
            }
            val titleText = if (rec.targetSpecies.equals(rec.scannedSpecies, true)) {
                rec.scannedSpecies
            } else {
                "${rec.scannedSpecies} → ${rec.targetSpecies}"
            }
            val tvTitle = TextView(this).apply {
                text = titleText
                setTextColor(Color.parseColor("#0F172A"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = Typeface.DEFAULT_BOLD
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val leagueTagText = when (rec.league) {
                "G" -> "GL"
                "U" -> "UL"
                else -> "ML"
            }
            val leagueColor = when (rec.league) {
                "G" -> "#2563EB"
                "U" -> "#D97706"
                else -> "#B45309"
            }
            val tvLeagueBadge = TextView(this).apply {
                text = leagueTagText
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(7), dp(3), dp(7), dp(3))
                background = GradientDrawable().apply {
                    cornerRadius = dp(6).toFloat()
                    setColor(Color.parseColor(leagueColor))
                }
            }
            topLine.addView(cb)
            topLine.addView(tvTitle)
            topLine.addView(tvLeagueBadge)
            if (rec.sentToSilphScopeAtMs != null) {
                topLine.addView(
                    TextView(this).apply {
                        text = "Sent ✓"
                        setTextColor(Color.parseColor("#047857"))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                        typeface = Typeface.DEFAULT_BOLD
                        setPadding(dp(6), dp(3), 0, dp(3))
                    }
                )
            }

            val cpStr = rec.currentCp?.let { "CP $it" } ?: "CP ?"
            val curLvStr = rec.currentLevel?.let { String.format(Locale.US, "Lv%.1f", it) } ?: "Lv?"
            val tvStats = TextView(this).apply {
                text = String.format(
                    Locale.US,
                    "#%d (%.2f%%) · IVs %d/%d/%d (%.1f%%) · %s %s → L%.1f %d CP",
                    rec.rank,
                    rec.statProductPct,
                    rec.atkIv,
                    rec.defIv,
                    rec.staIv,
                    rec.ivPercent,
                    cpStr,
                    curLvStr,
                    rec.targetLevel,
                    rec.targetCp
                )
                setTextColor(Color.parseColor("#334155"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.MONOSPACE
                setPadding(dp(6), dp(4), 0, dp(4))
            }

            val badges = ArrayList<String>()
            if (rec.isShadow) badges.add("Shadow")
            if (rec.isPurified) badges.add("Purified")
            if (rec.isLucky) badges.add("Lucky")
            if (rec.dualMoved) badges.add("2nd Move")
            if (rec.legacyMove) badges.add("Legacy")
            if (rec.evolveCandyCost != null) badges.add("Evo ${rec.evolveCandyCost}c")
            if (rec.detectedMoves.isNotEmpty()) badges.add(rec.detectedMoves.joinToString("/"))
            val tvMeta = TextView(this).apply {
                val badgePart = if (badges.isNotEmpty()) " · ${badges.joinToString(" · ")}" else ""
                text = "Name: ${rec.pvpNickname}$badgePart"
                setTextColor(Color.parseColor("#475569"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding(dp(6), 0, 0, dp(6))
            }

            val rowActions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
            }
            val btnCopyNick = TextView(this).apply {
                text = "Copy ${rec.pvpNickname}"
                setTextColor(Color.parseColor("#2563EB"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(8), dp(4), dp(8), dp(4))
                setOnClickListener {
                    PvpCandidateStore.copyToClipboard(this@MainActivity, "PokeScale Nickname", rec.pvpNickname)
                    Toast.makeText(this@MainActivity, "Copied ${rec.pvpNickname}", Toast.LENGTH_SHORT).show()
                }
            }
            val btnDeleteRow = TextView(this).apply {
                text = "Delete"
                setTextColor(Color.parseColor("#DC2626"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(8), dp(4), dp(4), dp(4))
                setOnClickListener {
                    PvpCandidateStore.softDelete(this@MainActivity, setOf(rec.id))
                    pvpSelectedIds.remove(rec.id)
                    GoogleDrivePvpSync.scheduleSync(this@MainActivity) { refreshPvpScansList() }
                    refreshPvpScansList()
                }
            }
            rowActions.addView(btnCopyNick)
            rowActions.addView(btnDeleteRow)

            card.addView(topLine)
            card.addView(tvStats)
            card.addView(tvMeta)
            card.addView(rowActions)
            pvpRowsContainer.addView(card)
        }
    }

    private fun openCsvImportDialog(catalog: List<PokemonSpeciesEntry>) {
        var filterMode = "pvp-marked"
        val dialogRoot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(8))
        }
        val infoTxt = TextView(this).apply {
            text = "Import PokéGenie or Calcy IV CSV exports. Little Cup (500 CP) rows are skipped automatically."
            setTextColor(Color.parseColor("#475569"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, 0, 0, dp(8))
        }
        val btnPickFile = createActionButton("Choose .csv File", "#1E293B") {
            csvImportDocumentLauncher.launch(arrayOf("text/*", "text/csv", "text/comma-separated-values"))
        }
        val etCsvPaste = EditText(this).apply {
            hint = "Or paste PokéGenie / Calcy IV CSV text here…"
            setHintTextColor(Color.parseColor("#94A3B8"))
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.MONOSPACE
            minLines = 4
            maxLines = 7
            gravity = Gravity.TOP or Gravity.START
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = createInputBorderDrawable()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
                bottomMargin = dp(8)
            }
        }
        val filterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        val tvPreview = TextView(this).apply {
            text = "Paste or pick a CSV to preview candidates."
            setTextColor(Color.parseColor("#0369A1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val filterButtons = LinkedHashMap<String, TextView>()
        val prefs = ShowcaseEngine.loadNamingPreferences(this)
        val refreshPreview = {
            for ((k, b) in filterButtons) {
                val active = k == filterMode
                b.setTextColor(Color.parseColor(if (active) "#FFFFFF" else "#334155"))
                b.background = GradientDrawable().apply {
                    cornerRadius = dp(8).toFloat()
                    setColor(Color.parseColor(if (active) "#2563EB" else "#F1F5F9"))
                    setStroke(dp(1), Color.parseColor(if (active) "#2563EB" else "#CBD5E1"))
                }
            }
            val raw = etCsvPaste.text.toString()
            if (raw.isBlank()) {
                tvPreview.text = "Paste or pick a CSV to preview candidates."
            } else {
                val res = PvpCandidateStore.parseImportedPvpCsv(raw, catalog, prefs, filterMode)
                tvPreview.text = "Preview: ${res.imported.size} candidate(s) ready · ${res.skippedLittleCup} Little Cup skipped · ${res.skippedFiltered} filtered out"
            }
        }
        for ((k, lbl) in listOf("pvp-marked" to "PvP Marked", "top-50" to "Top 50", "all-valid" to "All Valid")) {
            val btn = TextView(this).apply {
                text = lbl
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(7), dp(8), dp(7))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (k != "all-valid") marginEnd = dp(5)
                }
                setOnClickListener {
                    filterMode = k
                    refreshPreview()
                }
            }
            filterButtons[k] = btn
            filterRow.addView(btn)
        }
        etCsvPaste.addTextChangedListener(simpleWatcher { refreshPreview() })
        activeCsvImportInput = etCsvPaste
        activeCsvImportRefresh = refreshPreview
        refreshPreview()

        dialogRoot.addView(infoTxt)
        dialogRoot.addView(btnPickFile)
        dialogRoot.addView(etCsvPaste)
        dialogRoot.addView(filterRow)
        dialogRoot.addView(tvPreview)

        AlertDialog.Builder(this)
            .setTitle("Import PokéGenie / Calcy IV CSV")
            .setView(dialogRoot)
            .setNegativeButton("Cancel") { _, _ ->
                activeCsvImportInput = null
                activeCsvImportRefresh = null
            }
            .setPositiveButton("Import Candidates") { _, _ ->
                val raw = etCsvPaste.text.toString()
                val parsed = PvpCandidateStore.parseImportedPvpCsv(raw, catalog, prefs, filterMode)
                if (parsed.imported.isNotEmpty()) {
                    PvpCandidateStore.upsertAll(this, parsed.imported)
                    pvpSelectedIds.addAll(parsed.imported.map { it.id })
                    GoogleDrivePvpSync.scheduleSync(this) { refreshPvpScansList() }
                    refreshPvpScansList()
                    Toast.makeText(
                        this,
                        "Imported ${parsed.imported.size} PvP candidate(s) ✓",
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    Toast.makeText(this, "No matching PvP candidates found in CSV", Toast.LENGTH_SHORT).show()
                }
                activeCsvImportInput = null
                activeCsvImportRefresh = null
            }
            .show()
    }

    override fun onDestroy() {
        DistributionHooks.onActivityDestroyed()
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
        PokeScaleOverlayService.stopRunningOverlay(this)
        refreshStatusLabels()
    }

    private fun openOverlayPermissionSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        startActivity(intent)
    }

    private fun refreshStatusLabels() {
        val overlayOk = Settings.canDrawOverlays(this)
        if (::step1PermissionCard.isInitialized) {
            step1PermissionCard.visibility = if (overlayOk) View.GONE else View.VISIBLE
        }
        tvOverlayStatus.text = if (overlayOk) {
            "Floating HUD Permission: Granted ✓ (Clipboard Auto-Copy Active)"
        } else {
            "Floating HUD Permission: Required"
        }
        tvOverlayStatus.setTextColor(
            Color.parseColor(if (overlayOk) "#059669" else "#B45309")
        )

        val running = PokeScaleOverlayService.isRunning
        btnStartStopOverlay.text = if (running) {
            "Stop Real-Time Floating Scanner"
        } else {
            "Start Real-Time Floating Scanner"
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
            val vName = pkgInfo.versionName ?: "1.4.0"
            val vCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.longVersionCode
            } else {
                pkgInfo.versionCode.toLong()
            }
            vName to vCode
        } catch (_: Exception) {
            "1.4.0" to 0L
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
        fun isOverlayRunning(): Boolean = PokeScaleOverlayService.isRunning

        @JavascriptInterface
        fun openOverlaySettings() {
            runOnUiThread { openOverlayPermissionSettings() }
        }

        @JavascriptInterface
        fun syncNamingConfig(json: String) {
            val parsed = ShowcaseEngine.parseNamingPreferencesJson(json)
            if (parsed != null) {
                ShowcaseEngine.saveNamingPreferences(this@MainActivity, parsed)
            } else {
                getSharedPreferences("pokescale_prefs", Context.MODE_PRIVATE)
                    .edit()
                    .putString(ShowcaseEngine.NAMING_CONFIG_JSON_KEY, json)
                    .putLong(ShowcaseEngine.NAMING_CONFIG_UPDATED_AT_MS_KEY, System.currentTimeMillis())
                    .apply()
            }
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
        fun openGithubApkDownload() {
            runOnUiThread { switchToSettingsTab?.invoke() }
        }
    }
}
