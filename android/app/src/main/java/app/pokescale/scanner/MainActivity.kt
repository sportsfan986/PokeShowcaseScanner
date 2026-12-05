package app.pokescale.scanner

import android.app.Activity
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
import android.util.TypedValue
import java.security.MessageDigest
import java.util.Locale
import android.view.Gravity
import android.webkit.JavascriptInterface
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import app.pokescale.scanner.engine.ShowcaseEngine
import app.pokescale.scanner.overlay.PokeScaleOverlayService
import app.pokescale.scanner.paste.PokeScalePasteAccessibilityService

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

    private lateinit var tvOverlayStatus: TextView
    private lateinit var tvAccessibilityStatus: TextView
    private lateinit var switchAutoPaste: SwitchCompat
    private lateinit var switchAppendHexIvs: SwitchCompat
    private lateinit var tvAutoPasteToggleState: TextView
    private lateinit var btnStartStopOverlay: TextView
    private lateinit var tvNamingPreview: TextView
    private var suppressSwitchCallback: Boolean = false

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
            text = "${getInstalledBuildSummary()} · Offline ML Kit OCR + IV bar scanner (${catalog.size} species loaded)."
            setTextColor(Color.parseColor("#475569"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, dp(4), 0, dp(18))
        }
        container.addView(title)
        container.addView(subtitle)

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
        container.addView(autoPasteToggleCard)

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
        container.addView(step1Card)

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
        container.addView(step2Card)

        // Step 3 Primary Launch Button: Start Real-Time Scanner + Switch to Pokémon GO
        btnStartStopOverlay = createActionButton("Start Real-Time Scanner & Open Pokémon GO", "#2563EB") {
            if (PokeScaleOverlayService.isRunning) {
                stopOverlayService()
            } else {
                requestAndStartOverlay()
            }
        }
        container.addView(btnStartStopOverlay)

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
            text = "Append Hex IVs at end (e.g. 9/14/12 → 9EC)"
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
    }

    override fun onResume() {
        super.onResume()
        refreshStatusLabels()
        refreshNamingPreview()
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
    private fun getInstalledBuildSummary(): String {
        return try {
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                PackageManager.GET_SIGNATURES
            }
            val pkgInfo = packageManager.getPackageInfo(packageName, flags)
            val vName = pkgInfo.versionName ?: "1.2.5"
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
            "v1.2.5"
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
    }
}
