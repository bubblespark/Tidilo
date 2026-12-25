package me.bubblespark.tidilo.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import me.bubblespark.tidilo.R
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import me.bubblespark.tidilo.ui.theme.modernRaisedTextStyle

/** Single geometry source of truth for top-level and secondary screen header rows. */
@Composable
fun TidiloHeaderRow(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: (@Composable () -> Unit)? = null,
    navigationIcon: (@Composable () -> Unit)? = null,
    onTitleClick: (() -> Unit)? = null,
    bottomContent: (@Composable () -> Unit)? = null,
    actions: (@Composable RowScope.() -> Unit)? = null
) {
    val haptic = LocalHapticFeedback.current
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth()
                .windowInsetsPadding(screenSystemInsets().only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .height(HeaderDefaults.rowHeight())
                .padding(
                    start = headerRowStartPadding(navigationIcon != null),
                    end = headerRowEndPadding(actions != null)
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            navigationIcon?.let { navigation ->
                Box(contentAlignment = Alignment.Center) { navigation() }
            }
            Column(Modifier.weight(1f).then(if (onTitleClick != null) {
                Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onTitleClick()
                }
            } else Modifier)) {
                title()
                subtitle?.invoke()
            }
            actions?.let { actionContent ->
                Row(verticalAlignment = Alignment.CenterVertically, content = actionContent)
            }
        }
        bottomContent?.invoke()
    }
}

/** A stable toolbar row wrapped in a frosted background; title-specific typography and transitions belong to its slots. */
@Composable
fun TidiloFrostedHeader(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: (@Composable () -> Unit)? = null,
    navigationIcon: (@Composable () -> Unit)? = null,
    scrollState: ScrollableState? = null,
    onTitleClick: (() -> Unit)? = null,
    bottomContent: (@Composable () -> Unit)? = null,
    actions: (@Composable RowScope.() -> Unit)? = null
) {
    FrostedHeaderContainer(modifier, scrollState = scrollState) {
        TidiloHeaderRow(
            title = title,
            subtitle = subtitle,
            navigationIcon = navigationIcon,
            onTitleClick = onTitleClick,
            bottomContent = bottomContent,
            actions = actions
        )
    }
}

/** Standard secondary-page header, including loading and unavailable-content states. */
@Composable
fun TidiloPageHeader(
    title: String,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: (@Composable () -> Unit)? = null,
    scrollState: ScrollableState? = null,
    onTitleClick: (() -> Unit)? = null,
    raisedTitle: Boolean = false,
    actions: (@Composable RowScope.() -> Unit)? = null
) {
    TidiloFrostedHeader(
        title = {
            Text(title, style = modernRaisedTextStyle(MaterialTheme.typography.headlineMedium, raisedTitle), fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        modifier = modifier,
        subtitle = subtitle,
        scrollState = scrollState,
        onTitleClick = onTitleClick,
        navigationIcon = {
            IconButton(onNavigateBack, Modifier.padding(end = HeaderDefaults.NavigationTrailingGap).size(48.dp)) {
                Icon(ImageVector.vectorResource(R.drawable.ic_arrow_back), stringResource(R.string.common_back),
                    tint = MaterialTheme.colorScheme.onBackground)
            }
        },
        actions = actions
    )
}
