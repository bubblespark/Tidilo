package me.bubblespark.tidilo.data

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.ComposeTestRule

internal fun ComposeTestRule.awaitNode(matcher: SemanticsMatcher): SemanticsNode {
    waitUntil(8_000) { onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
    return onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().first()
}

/** Matches nodes whose window (a dialog, sheet, or the activity) shows [text] anywhere. */
internal fun inWindowShowing(text: String) = SemanticsMatcher("in window showing $text") { node ->
    var root = node
    while (root.parent != null) root = requireNotNull(root.parent)
    val pending = mutableListOf(root)
    var found = false
    while (pending.isNotEmpty() && !found) {
        val next = pending.removeAt(pending.lastIndex)
        found = next.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true
        pending.addAll(next.children)
    }
    found
}

/** Invokes the click action of [node] or its nearest clickable ancestor, then waits for idle. */
internal fun ComposeTestRule.clickNode(node: SemanticsNode) {
    val click = generateSequence(node) { it.parent }.firstNotNullOf { it.config.getOrNull(SemanticsActions.OnClick)?.action }
    runOnUiThread { check(click()) }
    waitForIdle()
}
