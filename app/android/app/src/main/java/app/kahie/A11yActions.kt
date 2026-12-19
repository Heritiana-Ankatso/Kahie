package app.kahie

import android.view.View

/** Custom accessibility actions (TalkBack's actions menu) on a plain View. */
object A11yActions {
    /** Ids of the custom actions (fixed, so they stay the same across rebuilds). */
    const val MOVE_UP = 0x7f0a1001
    const val MOVE_DOWN = 0x7f0a1002
    const val ACTIONS = 0x7f0a1003

    fun add(v: View, id: Int, label: String, run: () -> Unit) {
        val previous = v.accessibilityDelegate
        v.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                if (previous != null) previous.onInitializeAccessibilityNodeInfo(host, info) else super.onInitializeAccessibilityNodeInfo(host, info)
                info.addAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(id, label))
            }
            override fun performAccessibilityAction(host: View, action: Int, args: android.os.Bundle?): Boolean {
                if (action == id) { run(); return true }
                return if (previous != null) previous.performAccessibilityAction(host, action, args) else super.performAccessibilityAction(host, action, args)
            }
        }
    }
}
