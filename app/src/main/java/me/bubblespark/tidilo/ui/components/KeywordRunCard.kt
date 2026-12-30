package me.bubblespark.tidilo.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.keywordmodel.KeywordRunCard

/**
 * The card for existing bookmarks, on the surface of the screen that shows it. [onOpenModel] is null on the Keyword model
 * screen itself, where an offer cannot be closed.
 */
@Composable
internal fun KeywordRunCardContent(
    card: KeywordRunCard,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onClose: (KeywordRunCard) -> Unit,
    onOpenModel: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    Column(modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // TalkBack reads a new title, so each change of the state, but never the progress.
        Text(keywordRunTitle(card), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite })
        Text(keywordRunText(card), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (card is KeywordRunCard.Running) {
            LinearWavyProgressIndicator(progress = { card.done.toFloat() / card.total },
                modifier = Modifier.fillMaxWidth().clearAndSetSemantics { })
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            when (card) {
                is KeywordRunCard.Offer -> {
                    TonalButton(R.string.keyword_run_start, onStart)
                    if (onOpenModel != null) PlainButton(R.string.common_close) { onClose(card) }
                }
                is KeywordRunCard.Running -> TonalButton(R.string.keyword_model_stop, onStop)
                is KeywordRunCard.Waiting -> if (onOpenModel == null) TonalButton(R.string.keyword_model_stop, onStop) else {
                    TonalButton(R.string.keyword_model_open, onOpenModel)
                    PlainButton(R.string.keyword_model_stop, onStop)
                }
                is KeywordRunCard.Finished -> PlainButton(R.string.common_close) { onClose(card) }
                is KeywordRunCard.ModelNeeded, KeywordRunCard.NoModel -> {
                    if (onOpenModel != null) TonalButton(R.string.keyword_model_open, onOpenModel)
                    PlainButton(if (card == KeywordRunCard.NoModel) R.string.discover_peek_never else R.string.common_close) { onClose(card) }
                }
            }
        }
    }
}

@Composable
private fun TonalButton(label: Int, onClick: () -> Unit) = FilledTonalButton(onClick) { Text(stringResource(label)) }

@Composable
private fun PlainButton(label: Int, onClick: () -> Unit) = TextButton(onClick) { Text(stringResource(label)) }

@Composable
private fun keywordRunTitle(card: KeywordRunCard): String = stringResource(when (card) {
    is KeywordRunCard.Offer -> R.string.keyword_run_offer_title
    is KeywordRunCard.Running -> R.string.keyword_run_running_title
    is KeywordRunCard.Waiting ->
        if (card.reload) R.string.keyword_run_waiting_reload_title else R.string.keyword_run_waiting_update_title
    is KeywordRunCard.Finished -> R.string.keyword_run_finished_title
    is KeywordRunCard.ModelNeeded -> if (card.reload) R.string.keyword_model_not_loadable else R.string.keyword_model_update_needed
    KeywordRunCard.NoModel -> R.string.keyword_model_intro_title
})

@Composable
private fun keywordRunText(card: KeywordRunCard): String = when (card) {
    is KeywordRunCard.Offer -> pluralStringResource(R.plurals.keyword_run_offer_text, card.count, card.count)
    is KeywordRunCard.Running -> stringResource(R.string.keyword_run_running_text, card.done, card.total)
    is KeywordRunCard.Waiting -> pluralStringResource(
        if (card.reload) R.plurals.keyword_run_waiting_reload_text else R.plurals.keyword_run_waiting_update_text, card.left, card.left, card.total)
    is KeywordRunCard.Finished -> {
        val added = pluralStringResource(R.plurals.keyword_run_finished_added, card.added, card.added)
        when {
            card.added == 0 -> stringResource(R.string.keyword_run_finished_none)
            card.emptyBefore == card.emptyAfter -> added
            else -> stringResource(R.string.keyword_run_finished_both, added,
                stringResource(R.string.keyword_run_finished_empty, card.emptyBefore, card.emptyAfter))
        }
    }
    is KeywordRunCard.ModelNeeded -> pluralStringResource(
        if (card.reload) R.plurals.keyword_run_needed_reload_text else R.plurals.keyword_run_needed_update_text, card.count, card.count)
    KeywordRunCard.NoModel -> stringResource(R.string.keyword_run_no_model_text)
}
