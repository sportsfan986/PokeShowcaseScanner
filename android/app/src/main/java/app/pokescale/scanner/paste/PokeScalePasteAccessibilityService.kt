package app.pokescale.scanner.paste

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Real-Time Nickname Auto-Paste Service scoped strictly to Pokémon GO (`com.nianticlabs.pokemongo`).
 *
 * How it works in real time:
 * 1. `PokeScaleOverlayService` continuously updates `latestNickname` (e.g. `X1008Jigglyp`) and copies it
 *    to the Android clipboard as you scroll or appraise Pokémon.
 * 2. The instant you tap Pokémon GO's rename pencil icon and the `EditText` input opens,
 *    `onAccessibilityEvent` detects the editable text field and injects `latestNickname` directly
 *    via `ACTION_SET_TEXT` (with `ACTION_PASTE` fallback) — zero long-pressing required!
 * 3. You can also tap the "Paste" button on the floating HUD bubble at any time to force-paste on demand.
 */
class PokeScalePasteAccessibilityService : AccessibilityService() {

    companion object {
        private const val POKEMON_GO_PACKAGE = "com.nianticlabs.pokemongo"

        @Volatile
        var instance: PokeScalePasteAccessibilityService? = null
            private set

        @Volatile
        var latestNickname: String = ""

        @Volatile
        var autoPasteEnabled: Boolean = true

        private var lastAutoPastedValue: String = ""
        private var lastAutoPasteTimestampMs: Long = 0L
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!autoPasteEnabled) return
        val nickname = latestNickname
        if (nickname.isBlank()) return

        val pkg = event?.packageName?.toString().orEmpty()
        if (pkg.isNotEmpty() && pkg != POKEMON_GO_PACKAGE) return

        val eventType = event?.eventType ?: return
        val relevantEvent =
            eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED ||
                eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                eventType == AccessibilityEvent.TYPE_VIEW_CLICKED ||
                eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED

        if (!relevantEvent) return

        val now = System.currentTimeMillis()
        // Debounce repeated content-changed events on the exact same nickname within 1.4s
        if (nickname == lastAutoPastedValue && (now - lastAutoPasteTimestampMs) < 1400L) {
            return
        }

        if (pasteNicknameIntoActiveInput(nickname, forceOverwriteSame = false)) {
            lastAutoPastedValue = nickname
            lastAutoPasteTimestampMs = now
        }
    }

    /**
     * Triggered manually when the user taps "Paste" on the floating PokeScale HUD bubble.
     */
    fun pasteIntoFocusedFieldNow(): Boolean {
        val nickname = latestNickname
        if (nickname.isBlank()) return false
        return pasteNicknameIntoActiveInput(nickname, forceOverwriteSame = true)
    }

    private fun pasteNicknameIntoActiveInput(
        nickname: String,
        forceOverwriteSame: Boolean
    ): Boolean {
        val root = rootInActiveWindow ?: return false
        val targetNode = findFocusedOrEditableNode(root) ?: return false

        val existingText = targetNode.text?.toString().orEmpty()
        if (!forceOverwriteSame && existingText == nickname) {
            return false
        }

        // Copy to system clipboard first so both ACTION_SET_TEXT and ACTION_PASTE stay in sync
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("PokeScale Nickname", nickname))

        val args = Bundle().apply {
            putCharSequence(
                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                nickname
            )
        }
        val setTextSucceeded = targetNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (setTextSucceeded) {
            return true
        }

        targetNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        return targetNode.performAction(AccessibilityNodeInfo.ACTION_PASTE)
    }

    private fun findFocusedOrEditableNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { focused ->
            if (focused.isEditable || focused.className?.toString()?.contains("EditText") == true) {
                return focused
            }
        }

        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val cls = node.className?.toString().orEmpty()
            if (node.isEditable || cls.contains("EditText", ignoreCase = true)) {
                return node
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    override fun onInterrupt() {
        // Required override; no-op
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }
}
