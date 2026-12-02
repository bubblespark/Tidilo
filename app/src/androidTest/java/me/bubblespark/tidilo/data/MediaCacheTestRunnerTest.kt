package me.bubblespark.tidilo.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.nio.file.Files
import me.bubblespark.tidilo.data.cache.MediaCacheStore
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MediaCacheTestRunnerTest {
    @Test
    fun runnerInstalledTheProcessStoreBeforeTests() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "runner-check-").toFile()
        try {
            assertThrows(IllegalStateException::class.java) { MediaCacheStore.initialize(MediaCacheStore(root)) }
        } finally {
            root.deleteRecursively()
        }
    }
}
