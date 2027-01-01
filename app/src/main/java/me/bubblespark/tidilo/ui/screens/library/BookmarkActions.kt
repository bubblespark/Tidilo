package me.bubblespark.tidilo.ui.screens.library

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import android.widget.Toast
import me.bubblespark.tidilo.R
import androidx.compose.foundation.layout.size
import me.bubblespark.tidilo.ui.components.TidiloSurface
import me.bubblespark.tidilo.ui.theme.SurfaceRole
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp

@Composable
internal fun BookmarkLikeIndicator(liked: Boolean, modifier: Modifier = Modifier) {
    TidiloSurface(role = SurfaceRole.LIKE_ACTION, modifier = modifier) {
    Icon(
        imageVector = ImageVector.vectorResource(if (liked) R.drawable.ic_favorite_filled else R.drawable.ic_favorite),
        contentDescription = stringResource(if (liked) R.string.bookmark_liked else R.string.bookmark_not_liked),
        tint = if (liked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(20.dp)
    )
    }
}

internal fun openBookmarkInBrowser(context: Context, url: String, onOpened: () -> Unit) {
    runCatching {
        // Saved URLs keep the case of their scheme, but Android finds no app for "HTTPS".
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri().normalizeScheme()).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        })
    }.onSuccess { onOpened() }.onFailure {
        Toast.makeText(context, context.getString(R.string.bookmark_could_not_open_browser), Toast.LENGTH_SHORT).show()
    }
}
