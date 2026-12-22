package me.bubblespark.tidilo.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.view.ViewGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import java.io.ByteArrayOutputStream
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import me.bubblespark.tidilo.data.cache.IconDownloadResult
import me.bubblespark.tidilo.data.cache.IconHtmlDiscoveryResult
import me.bubblespark.tidilo.data.cache.MediaCacheLayout
import me.bubblespark.tidilo.data.cache.MediaCacheStore
import me.bubblespark.tidilo.data.cache.MediaColorPalette
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.db.RssFeedEntity
import me.bubblespark.tidilo.ui.components.CacheVisualSource
import me.bubblespark.tidilo.ui.screens.library.LibraryViewModel
import me.bubblespark.tidilo.ui.screens.library.RepositoryLibraryStore
import me.bubblespark.tidilo.ui.screens.library.SelectionStore

/** PNG bytes of a tiny solid bitmap, so visual-cache stubs never allocate full-size artwork. */
internal fun tinyPng(width: Int, height: Int, color: Int = Color.GREEN): ByteArray {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    return try {
        bitmap.eraseColor(color)
        ByteArrayOutputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it); it.toByteArray() }
    } finally {
        bitmap.recycle()
    }
}

/**
 * A media cache owned by one test: its own temp directory and fakes, so bytes and cached images
 * never reach other tests. Provide [source] through `LocalCacheVisualSource` inside `TidiloTheme`.
 */
internal class TestMediaCache(
    context: Context,
    ogImage: suspend (String) -> ByteArray? = { null },
    iconDownload: (String) -> IconDownloadResult = { IconDownloadResult(null, hasServerContact = true) },
    iconDiscovery: (String) -> IconHtmlDiscoveryResult = { IconHtmlDiscoveryResult(emptyList(), hasServerContact = true) }
) : AutoCloseable {
    private val root = Files.createTempDirectory(context.cacheDir.toPath(), "media-test-").toFile()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    val store = MediaCacheStore(
        cacheRootDir = root,
        ogImageDownloader = ogImage,
        iconHttpDownloader = iconDownload,
        iconHtmlDiscoverer = iconDiscovery,
        emissionScope = scope
    )
    val source: CacheVisualSource = StoreCacheVisualSource(store)

    override fun close() {
        try {
            runBlocking { withContext(NonCancellable) { store.clearCache() } }
        } finally {
            scope.cancel()
            root.deleteRecursively()
        }
    }
}

/** [CacheVisualSource] over one [MediaCacheStore] instead of the process-wide instance. */
internal class StoreCacheVisualSource(private val store: MediaCacheStore) : CacheVisualSource {
    override val cacheGenerationState get() = store.revisionBus.cacheGenerationState

    override fun extractDomain(url: String) = MediaCacheLayout.extractDomain(url)
    override fun getCachedIconBitmap(domain: String) = store.domainIcons.getCachedIconBitmap(domain)
    override fun getCachedDominantColor(domain: String) = store.domainIcons.getCachedDominantColor(domain)
    override fun generateDomainAccentColor(domain: String) = MediaColorPalette.generateDomainAccentColor(domain)
    override suspend fun getDominantColor(context: Context?, domain: String) =
        withContext(Dispatchers.IO) { store.domainIcons.getDominantColor(domain) }
    override suspend fun loadIconFromDisk(context: Context?, domain: String) =
        withContext(Dispatchers.IO) { store.domainIcons.loadIconFromDisk(domain) }
    override suspend fun loadOrFetchIcon(context: Context?, domain: String, pageUrl: String?) =
        store.domainIcons.loadOrFetchIcon(domain, pageUrl)
    override fun observeIconUpdates(domain: String?) = store.revisionBus.observeIconUpdates(domain)

    override fun feedIconKey(feed: RssFeedEntity) = MediaCacheLayout.feedIconKey(feed)
    override fun feedPublisherDomain(feed: RssFeedEntity) = MediaCacheLayout.feedPublisherDomain(feed)
    override suspend fun loadOrFetchFeedIcon(context: Context?, feed: RssFeedEntity) =
        store.domainIcons.loadOrFetchFeedIcon(feed)

    override fun getCachedOgImageBitmap(domain: String, imageKey: String?) =
        store.ogImages.getCachedOgImageBitmap(domain, imageKey)
    override suspend fun loadOrFetchOgImage(context: Context?, pageUrl: String, domain: String, ogImageUrl: String?) =
        store.ogImages.loadOrFetchOgImage(pageUrl, domain, ogImageUrl)
    override fun observeExactImageUpdates(imageKey: String) = store.revisionBus.observeExactImageUpdates(imageKey)
    override suspend fun getDetailHeroPalette(domain: String, imageKey: String?, bitmap: ImageBitmap) =
        store.ogImages.getDetailHeroPalette(domain, imageKey, bitmap)
}

/** The production Library store over an in-memory database, isolated from the app's on-disk data. */
internal class InMemoryLibrary(private val context: Context) : AutoCloseable {
    private val ioScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val uiScope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private val prefsName = "library-test-${UUID.randomUUID()}"
    val db: AppDatabase = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val policies = DomainPolicyStore(db, storeScope = ioScope)
    val repository = BookmarkRepository(db, repositoryScope = ioScope, domainPolicyStore = policies)
    val store = RepositoryLibraryStore(
        repository, CollectionRepository(db), policies,
        context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
    )

    /** A ViewModel whose coroutines end with [close]. */
    fun viewModel(collectionSort: StateFlow<CollectionSort> = MutableStateFlow(CollectionSort.NEWEST)): LibraryViewModel =
        LibraryViewModel(store, SavedStateHandle(), MutableStateFlow(true), uiScope, collectionSort = collectionSort)

    suspend fun awaitReady() = repository.retryInitializationAndAwait()

    override fun close() {
        uiScope.cancel()
        ioScope.cancel()
        db.close()
        context.deleteSharedPreferences(prefsName)
    }
}

/** For `LibraryStore` fakes of tests that never select bookmarks. */
internal fun unusedSelectionStore(): SelectionStore = Proxy.newProxyInstance(
    SelectionStore::class.java.classLoader, arrayOf(SelectionStore::class.java)
) { _, method, _ -> error("Unexpected ${method.name}") } as SelectionStore

/** Test tag of the [ViewportBox] container. */
internal const val VIEWPORT_TAG = "test_viewport"

/**
 * A [widthDp] × [heightDp] viewport that fits the test window by lowering the density,
 * so landscape and portrait layouts are measured without rotating the device.
 *
 * The viewport has no system bars: the test window's insets are in device pixels and would not
 * scale with the lowered density, so they are replaced with empty insets while it is shown.
 */
@Composable
internal fun ViewportBox(widthDp: Int, heightDp: Int, fontScale: Float, content: @Composable () -> Unit) {
    val contentView = LocalView.current.rootView.findViewById<ViewGroup>(android.R.id.content)
    DisposableEffect(contentView) {
        ViewCompat.setOnApplyWindowInsetsListener(contentView) { _, _ -> WindowInsetsCompat.Builder().build() }
        contentView.requestApplyInsets()
        onDispose { ViewCompat.setOnApplyWindowInsetsListener(contentView, null) }
    }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopStart) {
        val density = minOf(
            LocalDensity.current.density,
            constraints.maxWidth / widthDp.toFloat(),
            constraints.maxHeight / heightDp.toFloat()
        )
        CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
            Box(Modifier.size(widthDp.dp, heightDp.dp).testTag(VIEWPORT_TAG)) { content() }
        }
    }
}
