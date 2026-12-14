package me.bubblespark.tidilo.data.backup

import android.content.ContentResolver
import android.content.SharedPreferences
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.OsConstants
import androidx.core.content.edit
import androidx.core.net.toUri
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Documents the user chose in the system file picker, addressed by URI. */
internal class ContentResolverBackupDestination(private val resolver: ContentResolver) : BackupDestination {
    override fun displayName(target: String): String? =
        query(target, OpenableColumns.DISPLAY_NAME) { it.getString(0) }

    override fun isEmpty(target: String): Boolean =
        query(target, OpenableColumns.SIZE) { if (it.isNull(0)) null else it.getLong(0) } == 0L

    // "wt": with "w", a longer existing file can keep its old end.
    override fun open(target: String): OutputStream =
        resolver.openOutputStream(target.toUri(), "wt") ?: throw IOException("The storage app returned no stream")

    override fun read(target: String): InputStream =
        resolver.openInputStream(target.toUri()) ?: throw IOException("The storage app returned no stream")

    override fun delete(target: String) {
        DocumentsContract.deleteDocument(resolver, target.toUri())
    }

    private fun <T> query(target: String, column: String, read: (Cursor) -> T?): T? {
        val uri: Uri = target.toUri()
        return resolver.query(uri, arrayOf(column), null, null, null)?.use { if (it.moveToFirst()) read(it) else null }
    }
}

internal class PreferencesBackupMarkerStore(private val preferences: SharedPreferences) : BackupMarkerStore {
    override fun read(): BackupMarker? {
        val kind = preferences.getString(KIND, null) ?: return null
        return BackupMarker(kind, preferences.getString(FILE_NAME, null).orEmpty())
    }

    /** On disk when this returns, since it has to survive a kill. */
    override fun write(marker: BackupMarker) {
        // Not the KTX edit(commit = true), which hides a failed commit.
        val saved = preferences.edit().putString(KIND, marker.kind).putString(FILE_NAME, marker.fileName).commit()
        if (!saved) throw IOException("The backup marker was not saved")
    }

    override fun clear() = preferences.edit { clear() }

    private companion object {
        const val KIND = "kind"
        const val FILE_NAME = "file_name"
    }
}

internal fun isNoSpaceError(error: Throwable): Boolean =
    generateSequence(error) { it.cause }.any { it is ErrnoException && it.errno == OsConstants.ENOSPC }
