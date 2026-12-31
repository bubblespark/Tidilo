package me.bubblespark.tidilo.data.browserimport

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.discover.DiscoverRepository
import me.bubblespark.tidilo.data.keywordmodel.KeywordTaggingJob
import me.bubblespark.tidilo.data.keywordmodel.keywordTagging
import me.bubblespark.tidilo.data.losesJobAtStart
import me.bubblespark.tidilo.data.rss.RssPreferences
import me.bubblespark.tidilo.data.rss.isValidatedWifi
import me.bubblespark.tidilo.data.rss.validatedNetworks
import me.bubblespark.tidilo.parser.DirectArticleNetwork
import me.bubblespark.tidilo.parser.WebArticleExtractor

/** Fills in the page details of added browser bookmarks; see [BookmarkEnricher]. */
class BookmarkEnrichmentWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val context = applicationContext
        // Before any request, because one that is cut off by a freeze would count as a failed attempt.
        if (losesJobAtStart(context, id)) {
            BookmarkEnrichmentScheduler.schedule(context, finishingWorkId = id)
            return Result.success()
        }
        val preferences = RssPreferences.getInstance(context).also { it.initialize() }
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        // Own transports, apart from the shared one of manual saves and shares, so those never wait behind a fill.
        val transports = mutableMapOf<Network, DirectArticleNetwork>()
        val network = GatedArticleNetwork(
            candidates = { validatedNetworks(connectivity) },
            isWifi = { isValidatedWifi(connectivity, it) },
            wifiOnly = { preferences.state.value.wifiOnly },
            open = { synchronized(transports) { transports.getOrPut(it) { DirectArticleNetwork(context, it) } } }
        )
        val waitingForNetwork = try {
            val enricher = BookmarkEnricher(AppDatabase.getInstance(context),
                fetch = { url -> WebArticleExtractor.extract(url, network) },
                markDiscoverStale = { DiscoverRepository.getInstance(context).markStale() },
                keywordTagging = keywordTagging(context))
            !enricher.run()
        } finally {
            synchronized(transports) { transports.values.forEach { it.shutdown() } }
        }
        BookmarkEnrichmentScheduler.schedule(context, finishingWorkId = id, waitingForNetwork = waitingForNetwork)
        KeywordTaggingJob.startIfWaiting(context)
        return Result.success()
    }
}
