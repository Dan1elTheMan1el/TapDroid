package com.danielthemaniel.tapdroid.overlay

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/** Only used to set text in the focused field (ACTION_SET_TEXT), like MacroDroid's fill-text action. */
class TextAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() { instance = this }
    override fun onDestroy() { if (instance === this) instance = null; super.onDestroy() }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    private fun focusedField(displayId: Int): AccessibilityNodeInfo? {
        if (displayId != 0) {
            val ws = windowsOnAllDisplays.get(displayId) ?: return null
            for (w in ws) w.root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { if (it.isEditable) return it }
            return null
        }
        findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { if (it.isEditable) return it }
        // Fallback: search interactive windows for a focused editable node.
        for (w in windows) {
            val root = w.root ?: continue
            root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { if (it.isEditable) return it }
        }
        return null
    }

    /** Returns null on success, or a reason it failed. */
    fun setText(text: String, append: Boolean, displayId: Int = 0): String? {
        val node = focusedField(displayId) ?: return "No text field has focus. Tap the field first."
        val current = if (node.isShowingHintText) "" else node.text?.toString().orEmpty()
        val value = if (append) current + text else text
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
        }
        if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            return "This field doesn't accept text from accessibility. Try Paste or Type it."
        }
        val sel = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, value.length)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, value.length)
        }
        node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, sel)
        return null
    }

    companion object {
        @Volatile var instance: TextAccessibilityService? = null
            private set

        fun isEnabled(ctx: Context): Boolean {
            if (instance != null) return true
            val list = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            return list.contains("${ctx.packageName}/") && list.contains("TextAccessibilityService")
        }
    }
}
