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
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import app.pokescale.scanner.engine.NamingPreferences
import app.pokescale.scanner.engine.PokemonSpeciesEntry
import app.pokescale.scanner.engine.PvpRankingEngine
import app.pokescale.scanner.engine.ShowcaseEngine
import app.pokescale.scanner.overlay.PokeScaleOverlayService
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
 * 2. `MediaProjection` ("Start Real-Time Floating Scanner" -> launches Pokémon GO)
 * 3. Passive read-only screen OCR + system clipboard copy (zero input injection in Pokémon GO)
 */
class MainActivity : AppCompatActivity() {

    private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var tvOverlayStatus: TextView
    private lateinit var switchAppendHexIvs: SwitchCompat
    private lateinit var btnStartStopOverlay: TextView
    private lateinit var tvNamingPreview: TextView
    private lateinit var etXxlPrefix: EditText
    private lateinit var etXxsPrefix: EditText
    private val xxlSymbolChipViews = LinkedHashMap<String, TextView>()
    private val xxsSymbolChipViews = LinkedHashMap<String, TextView>()
    private val xxsDigitsChipViews = LinkedHashMap<Int, TextView>()
    private lateinit var tvPvpNamingPreview: TextView
    private lateinit var etPvpGreatPrefix: EditText
    private lateinit var etPvpUltraPrefix: EditText
    private lateinit var etPvpDualSymbol: EditText
    private lateinit var etPvpLegacySymbol: EditText
    private lateinit var switchPvpDefaultXxlCombo: SwitchCompat
    private val pvpRankPadChipViews = LinkedHashMap<Int, TextView>()
    private var suppressSwitchCallback: Boolean = false
    private var suppressPrefixWatchers: Boolean = false
    private var suppressPvpNamingWatchers: Boolean = false

    // GitHub Releases Direct APK Download & Optional Version Check State
    private lateinit var updateCardRoot: LinearLayout
    private lateinit var tvUpdateStatus: TextView
    private lateinit var tvDirectDownloadLink: TextView
    private lateinit var etGithubRepo: EditText
    private lateinit var btnDownloadFromGithub: TextView
    private lateinit var btnCheckGithubVersion: TextView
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
    private var manualSelectedOptionKey: String = "default"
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

        // Direct GitHub APK Download Card
        container.addView(buildGithubUpdateCard())

        // Step 1 Card: Display Over Other Apps (Read-Only HUD + Clipboard Copy)
        val step1Card = createCardLayout()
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

        // Primary Launch Button: Start Real-Time Scanner + Switch to Pokémon GO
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

        // Native Naming Convention Card (XXL & XXS Prefix Inputs + Presets + XXS 3-Digit Padding + Live Preview)
        val namingCard = createCardLayout().apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(16)
        }
        val namingTitle = TextView(this).apply {
            text = "XXL & XXS Prefix Format + Hex IVs (12-char limit)"
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
        }
        tvNamingPreview = TextView(this).apply {
            setTextColor(Color.parseColor("#2563EB"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.MONOSPACE
            setPadding(0, dp(6), 0, dp(10))
        }
        val initialNamingPrefs = ShowcaseEngine.loadNamingPreferences(this)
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
                saveNamingPreferences(cur.copy(xxlSymbol = raw.take(3)))
                PokeScaleOverlayService.refreshOverlayPrefsOnMainThread()
                refreshNamingPreview()
            }
        })
        etXxsPrefix.addTextChangedListener(simpleWatcher { raw ->
            if (!suppressPrefixWatchers) {
                val cur = ShowcaseEngine.loadNamingPreferences(this)
                saveNamingPreferences(cur.copy(xxsSymbol = raw.take(3)))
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
        val xxlSymbols = listOf("X", "♛", "★", "▲", "Ω")
        for ((idx, sym) in xxlSymbols.withIndex()) {
            val chip = TextView(this).apply {
                text = sym
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(8), dp(10), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < xxlSymbols.lastIndex) marginEnd = dp(5)
                }
                setOnClickListener {
                    val curPrefs = ShowcaseEngine.loadNamingPreferences(this@MainActivity)
                    saveNamingPreferences(curPrefs.copy(xxlSymbol = sym))
                    PokeScaleOverlayService.refreshOverlayPrefsOnMainThread()
                    refreshNamingPreview()
                }
            }
            xxlSymbolChipViews[sym] = chip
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
        val xxsSymbols = listOf("x" to "x", "s" to "s", "▾" to "▾", "μ" to "μ", "" to "None")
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
        namingCard.addView(prefixInputsRow)
        namingCard.addView(xxlPresetsLabel)
        namingCard.addView(symbolRow)
        namingCard.addView(xxsPresetsLabel)
        namingCard.addView(xxsSymbolRow)
        namingCard.addView(xxsDigitsLabel)
        namingCard.addView(xxsDigitsRow)
        container.addView(namingCard)

        // Native PvP IV Naming Convention Card (Great & Ultra League Prefixes, 2nd Move, Legacy, XXL Combo + Live Preview)
        container.addView(buildPvpNamingCard())

        rootScroll.addView(container)
        setContentView(rootScroll)
        refreshStatusLabels()
        refreshNamingPreview()
    }

    private fun buildPvpNamingCard(): LinearLayout {
        val card = createCardLayout().apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(16)
        }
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
                        pvpLegacyMoveSymbol = etPvpLegacySymbol.text.toString()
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

        card.addView(title)
        card.addView(subtitle)
        card.addView(tvPvpNamingPreview)
        card.addView(inputsRow)
        card.addView(padLabel)
        card.addView(padRow)
        card.addView(xxlComboRow)
        return card
    }

    private fun buildGithubUpdateCard(): LinearLayout {
        val card = createCardLayout()
        updateCardRoot = card

        val titleView = TextView(this).apply {
            text = "Download Latest APK from GitHub"
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
        }

        val effectiveRepo = GithubApkUpdater.getEffectiveRepo(this)
        val (verName, verCode) = getInstalledVersionPair()
        tvUpdateStatus = TextView(this).apply {
            text = if (effectiveRepo.isNotEmpty()) {
                "Installed v$verName (#$verCode) · Tap below to download the latest signed PokeScale.apk"
            } else {
                "Enter your GitHub owner/repo below for a direct PokeScale.apk download link"
            }
            setTextColor(Color.parseColor("#475569"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(4), 0, dp(6))
        }

        tvDirectDownloadLink = TextView(this).apply {
            setTextColor(Color.parseColor("#2563EB"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.MONOSPACE
            setPadding(0, 0, 0, dp(8))
            setOnClickListener { openDirectGithubApkDownload() }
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
                refreshGithubDownloadCardUi()
            })
        }

        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        btnDownloadFromGithub = TextView(this).apply {
            text = "Download Latest APK ↗"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(11), dp(12), dp(11))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.3f).apply {
                marginEnd = dp(6)
            }
            setOnClickListener { openDirectGithubApkDownload() }
        }
        btnCheckGithubVersion = TextView(this).apply {
            text = "Check"
            setTextColor(Color.parseColor("#334155"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(11), dp(11), dp(11), dp(11))
            background = GradientDrawable().apply {
                cornerRadius = dp(11).toFloat()
                setColor(Color.parseColor("#F1F5F9"))
                setStroke(dp(1), Color.parseColor("#CBD5E1"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(6) }
            setOnClickListener { performGithubUpdateCheck() }
        }
        val btnReleasesWeb = TextView(this).apply {
            text = "Releases ↗"
            setTextColor(Color.parseColor("#334155"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(11), dp(11), dp(11), dp(11))
            background = GradientDrawable().apply {
                cornerRadius = dp(11).toFloat()
                setColor(Color.parseColor("#F1F5F9"))
                setStroke(dp(1), Color.parseColor("#CBD5E1"))
            }
            setOnClickListener {
                val repo = resolveActiveGithubRepo()
                if (repo.isEmpty()) {
                    Toast.makeText(this@MainActivity, "Enter owner/repo first", Toast.LENGTH_SHORT).show()
                } else {
                    val url = latestReleaseInfo?.htmlUrl ?: GithubApkUpdater.buildReleasesPageUrl(repo)
                    GithubApkUpdater.openDirectApkDownload(this@MainActivity, url)
                }
            }
        }
        actionRow.addView(btnDownloadFromGithub)
        actionRow.addView(btnCheckGithubVersion)
        actionRow.addView(btnReleasesWeb)

        card.addView(titleView)
        card.addView(tvUpdateStatus)
        card.addView(tvDirectDownloadLink)
        card.addView(etGithubRepo)
        card.addView(actionRow)
        refreshGithubDownloadCardUi()
        return card
    }

    private fun resolveActiveGithubRepo(): String {
        val typed = if (::etGithubRepo.isInitialized) etGithubRepo.text.toString().trim() else ""
        return GithubApkUpdater.normalizeRepoSlug(typed).ifEmpty {
            GithubApkUpdater.getEffectiveRepo(this)
        }
    }

    private fun openDirectGithubApkDownload() {
        val repo = resolveActiveGithubRepo()
        if (repo.isEmpty()) {
            tvUpdateStatus.text = "Enter your GitHub repository as owner/repo first."
            tvUpdateStatus.setTextColor(Color.parseColor("#B45309"))
            Toast.makeText(this, "Enter owner/repo first", Toast.LENGTH_SHORT).show()
            return
        }
        val directUrl = latestReleaseInfo?.apkDownloadUrl ?: GithubApkUpdater.buildDirectLatestApkUrl(repo)
        if (!GithubApkUpdater.openDirectApkDownload(this, directUrl)) {
            Toast.makeText(this, "Could not open browser for GitHub download link", Toast.LENGTH_SHORT).show()
        }
    }

    private fun refreshGithubDownloadCardUi() {
        if (!::btnDownloadFromGithub.isInitialized) return
        val repo = resolveActiveGithubRepo()
        val info = latestReleaseInfo
        val directUrl = info?.apkDownloadUrl ?: GithubApkUpdater.buildDirectLatestApkUrl(repo)
        val hasNewer = info?.isUpdateAvailable == true

        if (directUrl.isNotEmpty()) {
            tvDirectDownloadLink.text = directUrl
            tvDirectDownloadLink.visibility = View.VISIBLE
        } else {
            tvDirectDownloadLink.visibility = View.GONE
        }

        btnDownloadFromGithub.text = when {
            hasNewer -> "Download v${info!!.remoteVersionName} APK ↗"
            else -> "Download Latest APK ↗"
        }
        btnDownloadFromGithub.background = GradientDrawable().apply {
            cornerRadius = dp(11).toFloat()
            setColor(
                Color.parseColor(
                    when {
                        repo.isEmpty() -> "#64748B"
                        hasNewer -> "#059669"
                        else -> "#2563EB"
                    }
                )
            )
        }
        btnCheckGithubVersion.text = if (isUpdateBusy) "…" else "Check"
        updateCardRoot.background = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(Color.WHITE)
            setStroke(
                dp(if (hasNewer) 2 else 1),
                Color.parseColor(if (hasNewer) "#10B981" else "#E2E8F0")
            )
        }
    }

    private fun performGithubUpdateCheck() {
        if (isUpdateBusy) return
        val effectiveRepo = resolveActiveGithubRepo()
        if (effectiveRepo.isEmpty()) {
            tvUpdateStatus.text = "Enter your GitHub repository as owner/repo first."
            tvUpdateStatus.setTextColor(Color.parseColor("#B45309"))
            return
        }

        val (installedVerName, installedVerCode) = getInstalledVersionPair()
        isUpdateBusy = true
        tvUpdateStatus.text = "Checking github.com/$effectiveRepo/releases/latest…"
        tvUpdateStatus.setTextColor(Color.parseColor("#475569"))
        refreshGithubDownloadCardUi()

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
                    tvUpdateStatus.text =
                        "New version available: v${info.remoteVersionName}$remoteCodeStr · Tap Download Latest APK"
                    tvUpdateStatus.setTextColor(Color.parseColor("#059669"))
                } else {
                    tvUpdateStatus.text =
                        "Up to date · Latest GitHub Release is v${info.remoteVersionName}$remoteCodeStr"
                    tvUpdateStatus.setTextColor(Color.parseColor("#475569"))
                }
            }.onFailure { err ->
                tvUpdateStatus.text = err.message ?: "Could not check release — tap Download Latest APK directly."
                tvUpdateStatus.setTextColor(Color.parseColor("#B45309"))
            }
            refreshGithubDownloadCardUi()
        }
    }

    private fun saveNamingPreferences(symbol: String, appendHexIvs: Boolean) {
        val cur = ShowcaseEngine.loadNamingPreferences(this)
        saveNamingPreferences(cur.copy(xxlSymbol = symbol, appendHexIvs = appendHexIvs))
    }

    private fun saveNamingPreferences(prefs: NamingPreferences) {
        fun esc(s: String): String = s.replace("\\", "\\\\").replace("\"", "\\\"")
        val json = """{"maxLength":${prefs.maxLength},"scoreDigits":${prefs.scoreDigits},"xxsScoreDigits":${prefs.xxsScoreDigits},"order":"${esc(prefs.order)}","separator":"${esc(prefs.separator)}","lettersOnly":${prefs.lettersOnly},"nameCase":"${esc(prefs.nameCase)}","appendHexIvs":${prefs.appendHexIvs},"symbols":{"XXL":"${esc(prefs.xxlSymbol)}","XL":"${esc(prefs.xlSymbol)}","Normal":"${esc(prefs.normalSymbol)}","XS":"${esc(prefs.xsSymbol)}","XXS":"${esc(prefs.xxsSymbol)}"},"pvpNaming":{"greatPrefix":"${esc(prefs.pvpGreatPrefix)}","ultraPrefix":"${esc(prefs.pvpUltraPrefix)}","dualMoveSymbol":"${esc(prefs.pvpDualMoveSymbol)}","legacyMoveSymbol":"${esc(prefs.pvpLegacyMoveSymbol)}","rankDigits":${prefs.pvpRankDigits},"defaultXxlCombo":${prefs.pvpDefaultXxlCombo}}}"""
        getSharedPreferences("pokescale_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("naming_config_json", json)
            .apply()
    }

    private fun refreshNamingPreview() {
        val prefs = ShowcaseEngine.loadNamingPreferences(this)
        suppressSwitchCallback = true
        switchAppendHexIvs.isChecked = prefs.appendHexIvs
        if (::switchPvpDefaultXxlCombo.isInitialized) {
            switchPvpDefaultXxlCombo.isChecked = prefs.pvpDefaultXxlCombo
        }
        suppressSwitchCallback = false

        suppressPrefixWatchers = true
        if (::etXxlPrefix.isInitialized && etXxlPrefix.text.toString() != prefs.xxlSymbol) {
            etXxlPrefix.setText(prefs.xxlSymbol)
            etXxlPrefix.setSelection(etXxlPrefix.text.length)
        }
        if (::etXxsPrefix.isInitialized && etXxsPrefix.text.toString() != prefs.xxsSymbol) {
            etXxsPrefix.setText(prefs.xxsSymbol)
            etXxsPrefix.setSelection(etXxsPrefix.text.length)
        }
        suppressPrefixWatchers = false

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
        tvNamingPreview.text = "XXL: $xxlSample  ·  XXS: $xxsSample"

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
            tvPvpNamingPreview.text =
                "Great (2+):  $glSample\nUltra (1m):  $ulSample\nXXL + PvP:   $xxlComboSample"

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
        if (manualSizeClass != "XL" && manualSelectedOptionKey == "xl-size") {
            manualSelectedOptionKey = "default"
        }

        val prefs = ShowcaseEngine.loadNamingPreferences(this)
        val defaultNick = ShowcaseEngine.formatShowcaseNickname(
            speciesName = spName,
            sizeClass = manualSizeClass,
            totalScore = score.totalScore,
            config = prefs,
            ivAttack = atk,
            ivDefense = def,
            ivHp = hp,
            includeHexIvs = true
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
            ivsOnly = true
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
                forceIncludeSize = true
            )
        } else {
            ""
        }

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
            textHex: String
        ): TextView {
            val isSelected = manualSelectedOptionKey == optKey
            return TextView(this).apply {
                val header = if (isSelected) "$topLabel ✓" else topLabel
                text = "$header\n$subLabel"
                setTextColor(Color.parseColor(if (isSelected) "#ECFDF5" else textHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                typeface = Typeface.MONOSPACE
                maxLines = 2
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
                    Toast.makeText(this@MainActivity, "Copied $targetNick", Toast.LENGTH_SHORT).show()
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
                topLabel = "IVs Only",
                subLabel = ivsOnlyNick,
                optKey = "ivs-only",
                targetNick = ivsOnlyNick,
                bgHex = "#1E293B",
                strokeHex = "#64748B",
                textHex = "#F1F5F9"
            )
        )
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
                observedCp = null
            )
            for (stage in eval.stages) {
                val shortName = stage.species.baseSpeciesName.let {
                    if (it.length > 5) it.take(4) else it
                }
                for (entry in stage.leagues) {
                    val formatted = PvpRankingEngine.formatPvpNickname(
                        speciesName = stage.species.name,
                        league = entry.league,
                        rank = entry.rank,
                        dualMoved = false,
                        legacyMove = false,
                        xxlScore = if (prefs.pvpDefaultXxlCombo && manualSizeClass == "XXL") score.totalScore else null,
                        xxlSymbol = prefs.xxlSymbol.ifEmpty { "X" },
                        scoreDigits = prefs.scoreDigits,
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
                            topLabel = "$leagueTag#${entry.rank} $shortName",
                            subLabel = formatted,
                            optKey = optKey,
                            targetNick = formatted,
                            bgHex = if (isGreat) "#1E3A8A" else "#78350F",
                            strokeHex = if (isGreat) "#38BDF8" else "#FBBF24",
                            textHex = if (isGreat) "#E0F2FE" else "#FEF3C7"
                        )
                    )
                    if (isGreat) greatCount++ else ultraCount++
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
        refreshStatusLabels()
        refreshNamingPreview()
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

    private fun launchPokemonGoIfInstalled() {
        val launchIntent = packageManager.getLaunchIntentForPackage("com.nianticlabs.pokemongo")
        if (launchIntent != null) {
            startActivity(launchIntent)
        }
    }

    private fun refreshStatusLabels() {
        val overlayOk = Settings.canDrawOverlays(this)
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
            val vName = pkgInfo.versionName ?: "1.2.16"
            val vCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.longVersionCode
            } else {
                pkgInfo.versionCode.toLong()
            }
            vName to vCode
        } catch (_: Exception) {
            "1.2.16" to 0L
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
            val vName = pkgInfo.versionName ?: "1.2.16"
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
            "v1.2.16"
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
        fun openGithubApkDownload() {
            runOnUiThread { openDirectGithubApkDownload() }
        }
    }
}
