package app.pokescale.scanner.paste

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import app.pokescale.scanner.engine.ShowcaseEngine

/**
 * Real-Time Nickname Auto-Paste Service scoped strictly to Pokémon GO (`com.nianticlabs.pokemongo`).
 *
 * Strictly enforces ONCE PER UNIQUE NAME auto-pasting:
 * 1. Maintains a persistent unique-name ledger (`ShowcaseEngine.hasAutoPastedUniqueName` /
 *    `markUniqueNameAutoPasted`) so each unique `X####Name` string is auto-pasted at most ONCE —
 *    even if you swipe away and back, re-open the rename dialog, or open Pokémon GO's search bar.
 * 2. Respects the persistent `auto_paste_enabled` toggle controlled from the Main PokeScale App
 *    (`MainActivity`) and the floating HUD bubble.
 * 3. Returns immediately when `ACTION_SET_TEXT` succeeds so `ACTION_PASTE` never double-pastes.
 */
class PokeScalePasteAccessibilityService : AccessibilityService() {

    companion object {
        private const val POKEMON_GO_PACKAGE = "com.nianticlabs.pokemongo"

        @Volatile
        var instance: PokeScalePasteAccessibilityService? = null
            private set

        @Volatile
        var latestNickname: String = ""
            private set

        @Volatile
        var autoPasteEnabled: Boolean = true

        @Volatile
        private var autoPasteArmed: Boolean = false

        @Volatile
        private var pastedInCurrentInputSession: Boolean = false

        /**
         * Updates the active scanned nickname and arms auto-paste ONLY if this exact unique name
         * has never been auto-pasted before and Auto-Paste is enabled.
         */
        fun updateCandidateNickname(context: Context, nickname: String) {
            if (nickname.isBlank()) return
            latestNickname = nickname
            val enabled = ShowcaseEngine.isAutoPasteEnabled(context)
            autoPasteEnabled = enabled
            autoPasteArmed = enabled && !ShowcaseEngine.hasAutoPastedUniqueName(context, nickname)
        }

        fun syncAutoPastePreference(context: Context): Boolean {
            val enabled = ShowcaseEngine.isAutoPasteEnabled(context)
            autoPasteEnabled = enabled
            val current = latestNickname
            autoPasteArmed = enabled && current.isNotBlank() &&
                !ShowcaseEngine.hasAutoPastedUniqueName(context, current)
            return enabled
        }

        fun setAutoPastePreference(context: Context, enabled: Boolean) {
            ShowcaseEngine.setAutoPasteEnabled(context, enabled)
            autoPasteEnabled = enabled
            val current = latestNickname
            autoPasteArmed = enabled && current.isNotBlank() &&
                !ShowcaseEngine.hasAutoPastedUniqueName(context, current)
        }

        fun clearCandidateOnNewWeight() {
            latestNickname = ""
            autoPasteArmed = false
            pastedInCurrentInputSession = false
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        syncAutoPastePreference(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString().orEmpty()
        if (pkg.isNotEmpty() && pkg != POKEMON_GO_PACKAGE) return

        val eventType = event?.eventType ?: return

        // Reset input-session guard when Pokémon GO closes the rename dialog window
        if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            if (resolveEditableTargetNode(event.source) == null) {
                pastedInCurrentInputSession = false
                return
            }
        }

        // Check persistent main-app / HUD toggle
        if (!autoPasteEnabled || !ShowcaseEngine.isAutoPasteEnabled(this)) {
            autoPasteEnabled = false
            autoPasteArmed = false
            return
        }

        if (!autoPasteArmed || pastedInCurrentInputSession) return

        val nickname = latestNickname
        if (nickname.isBlank() || ShowcaseEngine.hasAutoPastedUniqueName(this, nickname)) {
            autoPasteArmed = false
            return
        }

        // Trigger ONLY on input focus / dialog open / click — never on text-change or content-change loops
        val isInputOpenTrigger =
            eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED ||
                eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                eventType == AccessibilityEvent.TYPE_VIEW_CLICKED

        if (!isInputOpenTrigger) return

        val targetNode = resolveEditableTargetNode(event.source) ?: return

        // Consume single-shot latch before performing action so concurrent events cannot double-fire
        autoPasteArmed = false
        pastedInCurrentInputSession = true

        if (pasteNicknameIntoNode(targetNode, nickname, forceOverwriteSame = false)) {
            // Permanently record this unique name so it will NEVER auto-paste a second time
            ShowcaseEngine.markUniqueNameAutoPasted(this, nickname)
        } else {
            // Node rejected focus mid-animation; re-arm for this unique name once dialog settles
            pastedInCurrentInputSession = false
            autoPasteArmed = true
        }
    }

    /**
     * Triggered manually when the user taps "Paste / Copy" on the floating PokeScale HUD bubble.
     * Works on demand even if Auto-Paste is turned OFF or this unique name was already auto-pasted.
     */
    fun pasteIntoFocusedFieldNow(): Boolean {
        val nickname = latestNickname
        if (nickname.isBlank()) return false
        val targetNode = resolveEditableTargetNode(null) ?: return false
        pastedInCurrentInputSession = true
        autoPasteArmed = false
        val ok = pasteNicknameIntoNode(targetNode, nickname, forceOverwriteSame = true)
        if (ok) {
            ShowcaseEngine.markUniqueNameAutoPasted(this, nickname)
        }
        return ok
    }

    private fun pasteNicknameIntoNode(
        targetNode: AccessibilityNodeInfo,
        nickname: String,
        forceOverwriteSame: Boolean
    ): Boolean {
        val existingText = targetNode.text?.toString().orEmpty()
        if (!forceOverwriteSame && existingText == nickname) {
            return true
        }

        // Sync system clipboard first so clipboard & Gboard chip always hold the exact nickname
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("PokeScale Nickname", nickname))

        // Primary path: ACTION_SET_TEXT replaces the entire EditText contents atomically in one shot.
        // Return immediately when performAction returns true so ACTION_PASTE never double-pastes!
        val setTextArgs = Bundle().apply {
            putCharSequence(
                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                nickname
            )
        }
        if (targetNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, setTextArgs)) {
            return true
        }

        // Fallback ONLY if ACTION_SET_TEXT is unsupported: focus, select all existing chars, paste once
        targetNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val currentLen = targetNode.text?.length ?: existingText.length
        if (currentLen > 0) {
            val selectAllArgs = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, currentLen)
            }
            targetNode.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selectAllArgs)
        }
        return targetNode.performAction(AccessibilityNodeInfo.ACTION_PASTE)
    }

    private fun resolveEditableTargetNode(eventSource: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (eventSource != null && isEditableNode(eventSource)) {
            return eventSource
        }

        rootInActiveWindow?.let { activeRoot ->
            findFocusedOrEditableNode(activeRoot)?.let { return it }
        }

        // Traverse interactive overlay/dialog windows (Unity opens SoftInput in a separate window)
        val interactiveWindows = try {
            windows
        } catch (_: Exception) {
            emptyList()
        }
        for (win in interactiveWindows) {
            val winRoot = win.root ?: continue
            val winPkg = winRoot.packageName?.toString().orEmpty()
            if (winPkg.isNotEmpty() && winPkg != POKEMON_GO_PACKAGE) continue
            findFocusedOrEditableNode(winRoot)?.let { return it }
        }

        return null
    }

    private fun findFocusedOrEditableNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { focused ->
            if (isEditableNode(focused)) return focused
        }

        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (isEditableNode(node)) {
                return node
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private fun isEditableNode(node: AccessibilityNodeInfo): Boolean {
        if (node.isEditable) return true
        val cls = node.className?.toString().orEmpty()
        return cls.contains("EditText", ignoreCase = true)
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
