package me.bubblespark.tidilo.data.backup

import android.content.Context
import android.net.Uri
import android.system.ErrnoException
import android.system.OsConstants
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidBackupStorageTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun openReplacesALongerFile() {
        val file = File.createTempFile("backup-target", ".json", context.cacheDir)
        try {
            file.writeText("a much longer older backup")
            ContentResolverBackupDestination(context.contentResolver).open(Uri.fromFile(file).toString())
                .use { it.write("new".toByteArray()) }
            assertEquals("new", file.readText())
        } finally {
            file.delete()
        }
    }

    @Test fun recognizesNoSpaceThroughCauses() {
        assertTrue(isNoSpaceError(IOException(IOException(ErrnoException("write", OsConstants.ENOSPC)))))
        assertFalse(isNoSpaceError(IOException(ErrnoException("write", OsConstants.EIO))))
    }

    @Test fun markerIsReadBackUntilCleared() {
        val name = "backup-marker-test"
        fun preferences() = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        val store = PreferencesBackupMarkerStore(preferences())
        try {
            val marker = BackupMarker(BackupMarker.BACKUP, "日本語.json")
            store.write(marker)
            assertEquals(marker, PreferencesBackupMarkerStore(preferences()).read())
            store.clear()
            assertNull(store.read())
        } finally {
            context.deleteSharedPreferences(name)
        }
    }
}
