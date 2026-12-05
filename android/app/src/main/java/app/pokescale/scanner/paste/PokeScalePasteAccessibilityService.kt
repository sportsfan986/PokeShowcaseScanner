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
 * Engineered for Pokémon GO's Unity `SoftInput` dialog window:
 * 1. Inspects `event.source`, `rootInActiveWindow`, AND all interactive `windows` (`flagRetrieveInteractiveWindows`)
 *    so Unity's separate soft-input overlay `EditText` is always found.
 * 2. Injects `latestNickname` via `ACTION_SET_TEXT`, and if Unity's input requires clipboard paste,
 *    selects all existing characters (`ACTION_SET_SELECTION` 0..len) before `ACTION_PASTE` so the new
 *    nickname cleanly overwrites the old name instead of appending.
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
                eventType == AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED ||
                eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                eventType == AccessibilityEvent.TYPE_VIEW_CLICKED ||
                eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED

        if (!relevantEvent) return

        val now = System.currentTimeMillis()
        if (nickname == lastAutoPastedValue && (now - lastAutoPasteTimestampMs) < 1400L) {
            return
        }

        if (pasteNicknameIntoActiveInput(nickname, event.source, forceOverwriteSame = false)) {
            lastAutoPastedValue = nickname
            lastAutoPasteTimestampMs = now
        }
    }

    /**
     * Triggered manually when the user taps "Paste / Copy" on the floating PokeScale HUD bubble.
     */
    fun pasteIntoFocusedFieldNow(): Boolean {
        val nickname = latestNickname
        if (nickname.isBlank()) return false
        return pasteNicknameIntoActiveInput(nickname, eventSource = null, forceOverwriteSame = true)
    }

    private fun pasteNicknameIntoActiveInput(
        nickname: String,
        eventSource: AccessibilityNodeInfo?,
        forceOverwriteSame: Boolean
    ): Boolean {
        val targetNode = resolveEditableTargetNode(eventSource) ?: return false

        val existingText = targetNode.text?.toString().orEmpty()
        if (!forceOverwriteSame && existingText == nickname) {
            return false
        }

        // Sync system clipboard first so both ACTION_SET_TEXT, ACTION_PASTE, and Gboard chip match
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("PokeScale Nickname", nickname))

        val setTextArgs = Bundle().apply {
            putCharSequence(
                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                nickname
            )
        }
        if (targetNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, setTextArgs)) {
            targetNode.refresh()
            if (targetNode.text?.toString() == nickname) {
                return true
            }
        }

        // Unity SoftInput fallback: focus, select all existing characters, then paste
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
