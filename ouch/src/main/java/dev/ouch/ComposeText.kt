package dev.ouch

import android.graphics.RectF
import android.view.View
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull

/**
 * Jetpack Compose draws a whole screen in one view, so what's under a finger is read from Compose itself.
 * Compiled against Compose but never bundled: in an app without it this class is never loaded.
 */
internal object ComposeText {
    fun at(v: View, x: Float, y: Float): Picked? {
        // Compose keeps an empty holder for classic views on top of its own, so look one step up as well.
        val root = ((v as? RootForTest) ?: (v.parent as? RootForTest))?.semanticsOwner?.rootSemanticsNode ?: return null
        var best: SemanticsNode? = null
        fun walk(n: SemanticsNode) {
            val b = n.boundsInWindow
            if (n.id != root.id && b.width > 0 && x >= b.left && x <= b.right && y >= b.top && y <= b.bottom && words(n) != null) best = n
            n.children.forEach(::walk)
        }
        walk(root)
        val n = best ?: return null
        val b = n.boundsInWindow
        val tag = n.config.getOrNull(SemanticsProperties.TestTag)
        return Picked("Compose" + (n.config.getOrNull(SemanticsProperties.Role)?.let { " $it" } ?: "") + (tag?.let { "#$it" } ?: ""), words(n), RectF(b.left, b.top, b.right, b.bottom))
    }

    /** Where the password fields are, in window pixels, so they can be blacked out. */
    fun secrets(v: View): List<RectF> {
        val out = ArrayList<RectF>()
        fun walk(n: SemanticsNode) {
            if (n.config.contains(SemanticsProperties.Password)) n.boundsInWindow.let { out.add(RectF(it.left, it.top, it.right, it.bottom)) }
            n.children.forEach(::walk)
        }
        (v as? RootForTest)?.semanticsOwner?.rootSemanticsNode?.let(::walk)
        return out
    }

    /** Labels only. What someone typed into a field stays out. */
    private fun words(n: SemanticsNode): String? {
        val text = n.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }?.trim()
        if (!text.isNullOrEmpty()) return text
        return n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ")?.trim()?.ifEmpty { null }
    }
}
