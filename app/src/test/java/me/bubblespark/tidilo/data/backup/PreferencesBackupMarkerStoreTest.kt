package me.bubblespark.tidilo.data.backup

import android.content.SharedPreferences
import java.io.IOException
import java.lang.reflect.Proxy
import org.junit.Assert.assertThrows
import org.junit.Test

class PreferencesBackupMarkerStoreTest {
    private inline fun <reified T> proxy(crossinline call: (proxy: Any, method: String) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { self, method, _ -> call(self, method.name) } as T

    @Test fun refusedCommitIsAnError() {
        val editor = proxy<SharedPreferences.Editor> { self, method -> if (method == "commit") false else self }
        val preferences = proxy<SharedPreferences> { _, _ -> editor }
        assertThrows(IOException::class.java) {
            PreferencesBackupMarkerStore(preferences).write(BackupMarker(BackupMarker.BACKUP, "a.json"))
        }
    }
}
