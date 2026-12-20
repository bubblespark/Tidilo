package me.bubblespark.tidilo.ui.screens.library

import android.content.Context

import me.bubblespark.tidilo.ui.theme.ThemeCorner
import me.bubblespark.tidilo.ui.theme.themeCorner
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import me.bubblespark.tidilo.ui.components.DomainWatermark
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LocalContentColor
import me.bubblespark.tidilo.ui.theme.ThemeSurfaceState
import me.bubblespark.tidilo.ui.theme.SurfaceTone
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import me.bubblespark.tidilo.ui.components.TidiloSurface
import me.bubblespark.tidilo.ui.theme.SurfaceRole
import me.bubblespark.tidilo.ui.theme.currentThemeSurfaces
import me.bubblespark.tidilo.ui.components.TidiloBadgeSurface
import me.bubblespark.tidilo.ui.theme.ChipResolvedColors
import me.bubblespark.tidilo.ui.theme.resolveChipColors
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.config.AppLanguage
import me.bubblespark.tidilo.data.Category
import me.bubblespark.tidilo.data.Subcategory

/**
 * Bookmark item card (supports keyword highlighting and tag icon matching).
 *
 * A non-null [onLongClick] adds a Peek long-press with haptic feedback, matching Library cards. With a [selection], tap
 * and long-press toggle instead, and the heart leaves its space empty so the title does not rewrap.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BookmarkItemCard(
    bookmark: BookmarkItem,
    modifier: Modifier = Modifier,
    wordKeywords: List<String> = emptyList(),
    tagKeywords: List<String> = emptyList(),
    currentLanguage: AppLanguage = AppLanguage.ENGLISH,
    context: Context = LocalContext.current,
    onClick: () -> Unit = {},
    onToggleLike: () -> Unit = {},
    onLongClick: (() -> Unit)? = null,
    selection: CardSelection? = null,
    highlightSpec: AnimationSpec<Float> = snap()
) {
    // Localized category and subcategory labels
    val localizedCategory = remember(bookmark.tag.category, context) {
        bookmark.tag.category?.let { Category.toLocalized(it, context) } ?: ""
    }
    val localizedSubcategory = remember(bookmark.tag.subcategory, context) {
        bookmark.tag.subcategory?.let { Subcategory.toLocalized(it, context) } ?: ""
    }

    // Tag match evaluation (category and subcategory)
    val isCategoryMatched = remember(tagKeywords, bookmark.tag.category, localizedCategory) {
        if (tagKeywords.isEmpty()) false
        else tagKeywords.any {
            it.equals(bookmark.tag.category, ignoreCase = true) ||
                    it.equals(localizedCategory, ignoreCase = true)
        }
    }
    val isSubcategoryMatched = remember(tagKeywords, bookmark.tag.subcategory, localizedSubcategory) {
        if (tagKeywords.isEmpty()) false
        else tagKeywords.any {
            it.equals(bookmark.tag.subcategory, ignoreCase = true) ||
                    it.equals(localizedSubcategory, ignoreCase = true)
        }
    }

    val haptic = LocalHapticFeedback.current
    val selected by rememberSelected(selection, bookmark.id)
    val highlight = animateFloatAsState(if (selected) 1f else 0f, highlightSpec, label = "selection_highlight")
    val selectedState = stringResource(if (selected) R.string.selection_selected else R.string.selection_not_selected)
    TidiloSurface(
        onClick = { if (selection == null) onClick() else selection.toggle(bookmark.id) },
        role = SurfaceRole.BOOKMARK_CARD,
        accent = LocalCardAccentColor.current,
        modifier = modifier.fillMaxWidth()
            .selectionHighlight({ highlight.value }, MaterialTheme.colorScheme.primary,
                currentThemeSurfaces().resolve(SurfaceRole.BOOKMARK_CARD).shape, over = true)
            .then(if (selection == null) Modifier else Modifier.semantics {
                // Outside the surface's own semantics, so this role replaces its Button.
                role = Role.Checkbox
                toggleableState = ToggleableState(selected)
                stateDescription = selectedState
            }),
        onLongClick = onLongClick?.let { peek ->
            {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                if (selection == null) peek() else selection.toggle(bookmark.id)
            }
        },
        onLongClickLabel = if (onLongClick != null && selection == null) stringResource(R.string.discover_peek) else null
    ) {
        val domain = bookmark.domain

        Box(
            modifier = Modifier
                .fillMaxWidth()
        ) {
            // Background watermark layer: domain icon (lightly displayed clipped in top-right)
            DomainWatermark(
                domain = domain,
                pageUrl = bookmark.url,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 36.dp, y = (-12).dp),
                context = context
            )

            Column(
                modifier = Modifier.padding(20.dp)
            ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                // In default state without query keywords, render plain String directly to avoid AnnotatedString overhead
                if (wordKeywords.isEmpty()) {
                    Text(
                        text = bookmark.title,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    val highlightedTitle = rememberHighlightedText(
                        text = bookmark.title,
                        keywords = wordKeywords
                    )
                    Text(
                        text = highlightedTitle,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                }

                if (selection != null) Spacer(Modifier.size(48.dp))
                else Box(modifier = Modifier.offset(x = 14.dp, y = (-12).dp).size(48.dp).clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null, role = Role.Button, onClick = onToggleLike
                ), contentAlignment = Alignment.Center) {
                    BookmarkLikeIndicator(bookmark.isLiked)
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            if (wordKeywords.isEmpty()) {
                Text(
                    text = bookmark.url,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            } else {
                val highlightedUrl = rememberHighlightedText(
                    text = bookmark.url,
                    keywords = wordKeywords
                )
                Text(
                    text = highlightedUrl,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (bookmark.description.isNotBlank()) {
                Spacer(modifier = Modifier.height(10.dp))

                if (wordKeywords.isEmpty()) {
                    Text(
                        text = bookmark.description,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    val highlightedDescription = rememberHighlightedText(
                        text = bookmark.description,
                        keywords = wordKeywords
                    )
                    Text(
                        text = highlightedDescription,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (localizedCategory.isNotBlank() || localizedSubcategory.isNotBlank() ||
                bookmark.isPrivate || bookmark.tag.entities.isNotEmpty()
            ) {
                Spacer(modifier = Modifier.height(14.dp))
                BookmarkTagSection(
                    tag = bookmark.tag,
                    localizedCategory = localizedCategory,
                    localizedSubcategory = localizedSubcategory,
                    isPrivate = bookmark.isPrivate,
                    isCategoryMatched = isCategoryMatched,
                    isSubcategoryMatched = isSubcategoryMatched,
                    tagKeywords = tagKeywords
                )
            }
        }
    }
}
}

/**
 * Shared tag badges layout displaying [category] > [subcategory] (+ [Private]) and entity chips.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BookmarkTagSection(
    tag: Tag,
    localizedCategory: String,
    localizedSubcategory: String,
    modifier: Modifier = Modifier,
    isPrivate: Boolean = false,
    isCategoryMatched: Boolean = false,
    isSubcategoryMatched: Boolean = false,
    tagKeywords: List<String> = emptyList()
) {
    val themeStyle = currentThemeSurfaces().preset

    val surfaces = currentThemeSurfaces()
    val chipNeutralContainer = surfaces.resolve(SurfaceRole.CLASSIFICATION_CHIP).containerColor
    val chipCategoryContent = surfaces.resolve(SurfaceRole.CLASSIFICATION_CHIP).contentColor
    val chipEntityContent = surfaces.resolve(SurfaceRole.ENTITY_CHIP).contentColor
    val folderIconTint = themeStyle.chipStyle.categoryIconTint
    val subcategoryIconTint = themeStyle.chipStyle.subcategoryIconTint

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        val hasCategoryLine = localizedCategory.isNotBlank() || localizedSubcategory.isNotBlank() || isPrivate
        if (hasCategoryLine) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                val categoryColors = resolveChipColors(
                    style = themeStyle.chipStyle,
                    categoryContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                    categoryContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    fallbackContainerColor = chipNeutralContainer,
                    fallbackContentColor = chipCategoryContent
                )
                val matchedCategoryColors = resolveChipColors(
                    style = themeStyle.chipStyle,
                    categoryContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    categoryContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    fallbackContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    fallbackContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
                val subcategoryColors = resolveChipColors(
                    style = themeStyle.chipStyle,
                    categoryContainerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                    categoryContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    fallbackContainerColor = chipNeutralContainer,
                    fallbackContentColor = chipCategoryContent
                )
                val matchedSubcategoryColors = resolveChipColors(
                    style = themeStyle.chipStyle,
                    categoryContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                    categoryContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    fallbackContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                    fallbackContentColor = MaterialTheme.colorScheme.onSecondaryContainer
                )

                if (localizedCategory.isNotBlank() && localizedSubcategory.isNotBlank()) {
                    CompactTagBadge(
                        icon = Icons.Default.Folder,
                        text = localizedCategory,
                        iconTint = folderIconTint,
                        isMatched = isCategoryMatched,
                        containerColor = categoryColors.containerColor,
                        contentColor = categoryColors.contentColor,
                        matchedContainerColor = matchedCategoryColors.containerColor,
                        matchedContentColor = matchedCategoryColors.contentColor
                    )

                    Text(
                        text = ">",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.outline
                    )

                    CompactTagBadge(
                        icon = Icons.AutoMirrored.Filled.Label,
                        text = localizedSubcategory,
                        iconTint = subcategoryIconTint,
                        isMatched = isSubcategoryMatched,
                        containerColor = subcategoryColors.containerColor,
                        contentColor = subcategoryColors.contentColor,
                        matchedContainerColor = matchedSubcategoryColors.containerColor,
                        matchedContentColor = matchedSubcategoryColors.contentColor
                    )
                } else if (localizedCategory.isNotBlank()) {
                    CompactTagBadge(
                        icon = Icons.Default.Folder,
                        text = localizedCategory,
                        iconTint = folderIconTint,
                        isMatched = isCategoryMatched,
                        containerColor = categoryColors.containerColor,
                        contentColor = categoryColors.contentColor,
                        matchedContainerColor = matchedCategoryColors.containerColor,
                        matchedContentColor = matchedCategoryColors.contentColor
                    )
                } else if (localizedSubcategory.isNotBlank()) {
                    CompactTagBadge(
                        icon = Icons.AutoMirrored.Filled.Label,
                        text = localizedSubcategory,
                        iconTint = subcategoryIconTint,
                        isMatched = isSubcategoryMatched,
                        containerColor = subcategoryColors.containerColor,
                        contentColor = subcategoryColors.contentColor,
                        matchedContainerColor = matchedSubcategoryColors.containerColor,
                        matchedContentColor = matchedSubcategoryColors.contentColor
                    )
                }

                val sourceColors = resolveChipColors(
                    style = themeStyle.chipStyle,
                    categoryContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                    categoryContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    fallbackContainerColor = chipNeutralContainer,
                    fallbackContentColor = chipCategoryContent
                )
                if (isPrivate) {
                    CompactTagBadge(
                        icon = Icons.Default.Lock,
                        text = stringResource(R.string.detail_tag_private_label),
                        tone = SurfaceTone.NORMAL,
                        isMatched = false,
                        containerColor = sourceColors.containerColor,
                        contentColor = sourceColors.contentColor,
                        matchedContainerColor = sourceColors.containerColor,
                        matchedContentColor = sourceColors.contentColor
                    )
                }
            }
        }

        if (tag.entities.isNotEmpty()) {
            BookmarkEntityChipsFlow(
                entities = tag.entities,
                tagKeywords = tagKeywords,
                boundedPreview = true
            )
        }
    }
}

/**
 * Shared entity chips FlowRow used by both [BookmarkTagSection] and [BookmarkDetailScreen].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BookmarkEntityChipsFlow(
    entities: List<String>,
    modifier: Modifier = Modifier,
    tagKeywords: List<String> = emptyList(),
    boundedPreview: Boolean = false
) {
    if (entities.isEmpty()) return
    val surfaces = currentThemeSurfaces()
    val themeStyle = surfaces.preset
    val chipNeutralContainer = surfaces.resolve(SurfaceRole.CLASSIFICATION_CHIP).containerColor
    val chipEntityContent = surfaces.resolve(SurfaceRole.ENTITY_CHIP).contentColor
    val entityColors = resolveChipColors(
        style = themeStyle.chipStyle,
        categoryContainerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.65f),
        categoryContentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        fallbackContainerColor = chipNeutralContainer,
        fallbackContentColor = chipEntityContent
    )
    val matchedEntityColors = resolveChipColors(
        style = themeStyle.chipStyle,
        categoryContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
        categoryContentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        fallbackContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
        fallbackContentColor = MaterialTheme.colorScheme.onTertiaryContainer
    )

    val chips: @Composable () -> Unit = {
        entities.forEach { entity ->
            val cleanEntity = entity.removePrefix("#")
            val isEntityMatched = if (tagKeywords.isEmpty()) false else tagKeywords.any { it.equals(cleanEntity, ignoreCase = true) }
            CompactTagBadge(
                icon = Icons.Default.Tag,
                text = cleanEntity,
                role = SurfaceRole.ENTITY_CHIP,
                iconTint = surfaces.entityChipIconTint,
                isMatched = isEntityMatched,
                containerColor = entityColors.containerColor,
                contentColor = entityColors.contentColor,
                matchedContainerColor = matchedEntityColors.containerColor,
                matchedContentColor = matchedEntityColors.contentColor,
                preview = boundedPreview
            )
        }
    }

    if (boundedPreview && entities.size > MAX_ENTITY_PREVIEW_ROWS) {
        EntityTagPreview(modifier.fillMaxWidth(), chips)
    } else {
        FlowRow(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ENTITY_TAG_HORIZONTAL_GAP),
            verticalArrangement = Arrangement.spacedBy(ENTITY_TAG_VERTICAL_GAP)
        ) { chips() }
    }
}

/**
 * Lightweight tag badge optimized for list item rendering.
 */
@Composable
fun CompactTagBadge(
    text: String,
    isMatched: Boolean,
    containerColor: Color,
    contentColor: Color,
    matchedContainerColor: Color,
    matchedContentColor: Color,
    modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    iconTint: Color? = null,
    role: SurfaceRole = SurfaceRole.CLASSIFICATION_CHIP,
    tone: SurfaceTone = SurfaceTone.NORMAL,
    preview: Boolean = false
) {
    TidiloBadgeSurface(
        role = role,
        state = ThemeSurfaceState(selected = isMatched, tone = tone),
        colors = ChipResolvedColors(if (isMatched) matchedContainerColor else containerColor,
            if (isMatched) matchedContentColor else contentColor),
        modifier = if (preview) modifier.heightIn(min = 26.dp) else modifier.height(26.dp)
    ) {
        Box(Modifier.padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
        Row(
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint ?: LocalContentColor.current.copy(alpha = if (isMatched) 1f else 0.75f),
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (isMatched) FontWeight.Bold else FontWeight.Medium,
                color = LocalContentColor.current,
                maxLines = 1,
                overflow = if (preview) TextOverflow.Ellipsis else TextOverflow.Clip
            )
        }
    }
    }
}

/**
 * Helper providing background and text color highlight for substring matches.
 */
@Composable
fun rememberHighlightedText(
    text: String,
    keywords: List<String>,
    highlightColor: Color = MaterialTheme.colorScheme.primary.copy(alpha = 0.28f),
    highlightTextColor: Color = MaterialTheme.colorScheme.primary
): AnnotatedString {
    return remember(text, keywords, highlightColor, highlightTextColor) {
        if (keywords.isEmpty() || text.isEmpty()) {
            AnnotatedString(text)
        } else {
            buildAnnotatedString {
                append(text)
                keywords.forEach { keyword ->
                    if (keyword.isNotBlank()) {
                        var startIndex = 0
                        while (startIndex < text.length) {
                            val index = text.indexOf(keyword, startIndex, ignoreCase = true)
                            if (index < 0) break
                            val endIndex = index + keyword.length
                            addStyle(
                                style = SpanStyle(
                                    background = highlightColor,
                                    color = highlightTextColor,
                                    fontWeight = FontWeight.Bold
                                ),
                                start = index,
                                end = endIndex
                            )
                            startIndex = endIndex
                        }
                    }
                }
            }
        }
    }
}

/**
 * Lightweight skeleton placeholder displayed during initial loading.
 */
@Composable
fun SkeletonBookmarkList(
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        repeat(3) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = themeCorner(ThemeCorner.PROMINENT_CARD),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                )
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth(0.7f)
                            .height(18.dp),
                        shape = themeCorner(ThemeCorner.SMALL),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.12f)
                    ) {}
                    Spacer(modifier = Modifier.height(10.dp))
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth(0.9f)
                            .height(14.dp),
                        shape = themeCorner(ThemeCorner.LINE),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.08f)
                    ) {}
                    Spacer(modifier = Modifier.height(8.dp))
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth(0.5f)
                            .height(14.dp),
                        shape = themeCorner(ThemeCorner.LINE),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.08f)
                    ) {}
                    Spacer(modifier = Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Surface(
                            modifier = Modifier
                                .width(70.dp)
                                .height(26.dp),
                            shape = themeCorner(ThemeCorner.CONTROL),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.1f)
                        ) {}
                        Surface(
                            modifier = Modifier
                                .width(90.dp)
                                .height(26.dp),
                            shape = themeCorner(ThemeCorner.CONTROL),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.1f)
                        ) {}
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(140.dp))
    }
}

/**
 * Placeholder displayed when search results are empty.
 */
@Composable
fun EmptySearchResult(query: String) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 24.dp),
        shape = themeCorner(ThemeCorner.CARD),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Outlined.Inbox,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.outline,
                modifier = Modifier.size(36.dp)
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = stringResource(R.string.search_empty_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.search_empty_hint, query),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline
            )
        }
    }
}
