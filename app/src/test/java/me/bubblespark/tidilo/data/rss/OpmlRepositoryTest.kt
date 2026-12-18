package me.bubblespark.tidilo.data.rss

import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.bubblespark.tidilo.data.backup.BackupDestination
import me.bubblespark.tidilo.data.backup.FakeDestination
import me.bubblespark.tidilo.data.db.RssFeedEntity
import me.bubblespark.tidilo.parser.OpmlFeed
import me.bubblespark.tidilo.parser.OpmlFormatException
import me.bubblespark.tidilo.parser.OpmlParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OpmlRepositoryTest {
    private val destination = FakeDestination()
    private val calls = mutableListOf<Pair<String, Boolean>>()
    private var subscribed = emptySet<String>()
    private var activeFeeds = emptyList<RssFeedEntity>()
    private var privateDomains = emptySet<String>()
    private var busy = false
    /** Default registration: lock taken at once, success. Tests replace it per URL. */
    private var onRegister: suspend (url: String, onLocked: () -> Unit) -> Unit = { _, onLocked -> onLocked() }

    private fun TestScope.repository() = OpmlRepository(
        scope = backgroundScope,
        register = { url, enabled, onLocked -> calls += url to enabled; onRegister(url, onLocked) },
        subscribedUrls = { subscribed },
        feeds = { activeFeeds },
        privateDomains = { privateDomains },
        storage = destination,
        backupBusy = { busy }
    )

    private fun url(n: Int) = "https://example.com/$n"
    private fun file(vararg urls: String) {
        destination.contents["file"] = ("""<opml version="2.0"><head/><body>""" +
            urls.joinToString("") { """<outline title="T $it" xmlUrl="$it"/>""" } + "</body></opml>").toByteArray()
    }

    private suspend fun TestScope.started(vararg urls: String, fetching: Boolean = true): OpmlRepository {
        file(*urls)
        return repository().apply {
            open("file")
            setFetching(fetching)
            assertNull(start())
        }
    }

    private fun OpmlRepository.result() = (state.value as OpmlState.Finished).result
    private fun List<OpmlFeed>.urls() = map { it.url }

    @Test fun open_groupsNewSubscribedInvalid() = runTest {
        subscribed = setOf(url(2))
        file(url(1), url(2), "ftp://example.com/x", url(3))
        val repo = repository()
        repo.open("file")
        val preview = (repo.state.value as OpmlState.Previewing).preview
        assertEquals("file.json", preview.fileName)
        assertEquals(listOf(url(1), url(3)), preview.newFeeds.urls())
        assertEquals(listOf(url(2)), preview.subscribed.urls())
        assertEquals(listOf("ftp://example.com/x"), preview.invalid.map { it.rawUrl })
        assertEquals(setOf(url(1), url(3)), preview.selected)
        assertTrue(preview.fetching)
    }

    @Test fun open_rejectsFormatErrors() = runTest {
        destination.contents["file"] = "<rss><channel/></rss>".toByteArray()
        val repo = repository()
        try {
            repo.open("file")
            fail("Not OPML")
        } catch (e: OpmlFormatException) {
            assertEquals(OpmlFormatException.Reason.NOT_OPML, e.reason)
        }
        assertEquals(OpmlState.Idle, repo.state.value)
    }

    @Test fun open_unreadableIsIoException() = runTest {
        destination.onRead = { throw SecurityException("No access") }
        try {
            repository().open("file")
            fail("Unreadable")
        } catch (_: IOException) {
        }
    }

    @Test fun start_refusedWhileBackupBusyOrNothingSelected() = runTest {
        file(url(1))
        val repo = repository()
        repo.open("file")
        busy = true
        assertEquals(OpmlStartRefusal.BACKUP_RUNNING, repo.start())
        busy = false
        repo.toggle(url(1))
        assertEquals(OpmlStartRefusal.NOTHING_SELECTED, repo.start())
        assertTrue(repo.state.value is OpmlState.Previewing)
        assertTrue(calls.isEmpty())
    }

    @Test fun fetchingChoice_decidesEnabled() = runTest {
        val off = started(url(1), url(2), fetching = false)
        runCurrent()
        assertEquals(listOf(url(1) to false, url(2) to false), calls)
        off.close()
        calls.clear()
        started(url(3))
        runCurrent()
        assertEquals(listOf(url(3) to true), calls)
    }

    @Test fun oneFailure_doesNotStopRun() = runTest {
        onRegister = { url, onLocked -> onLocked(); if (url == url(2)) throw RssHttpFailure(404) }
        val repo = started(url(1), url(2), url(3))
        runCurrent()
        val result = repo.result()
        assertEquals(2, result.added)
        assertEquals(listOf(url(2)), result.failed.map { it.feed.url })
        assertEquals("HTTP 404", result.failed.single().reason)
    }

    @Test fun urlSubscribedDuringRun_countsAsAlreadySubscribed() = runTest {
        onRegister = { _, onLocked -> onLocked(); throw RssAlreadySubscribed() }
        val repo = started(url(1))
        runCurrent()
        assertEquals(1, repo.result().alreadySubscribed)
        assertTrue(repo.result().failed.isEmpty())
    }

    @Test fun lostConnection_reportsRestNotAttempted() = runTest {
        onRegister = { url, onLocked -> onLocked(); if (url == url(2)) throw RssWifiUnavailable() }
        val repo = started(url(1), url(2), url(3))
        runCurrent()
        assertEquals(1, repo.result().added)
        assertEquals(listOf(url(2), url(3)), repo.result().notAttempted.urls())
        assertEquals(listOf(url(1) to true, url(2) to true), calls)
    }

    @Test fun cancelWhileWaitingForLock_stopsAtOnce() = runTest {
        val never = CompletableDeferred<Unit>()
        onRegister = { url, onLocked -> if (url == url(2)) never.await(); onLocked() }
        val repo = started(url(1), url(2), url(3))
        runCurrent()
        assertEquals(1, (repo.state.value as OpmlState.Running).done)
        repo.cancel()
        assertEquals(1, repo.result().added)
        assertEquals(listOf(url(2), url(3)), repo.result().notAttempted.urls())
        runCurrent()
        assertEquals(listOf(url(1), url(2)), calls.map { it.first })
    }

    @Test fun cancelInFlight_showsStoppingThenResult() = runTest {
        val request = CompletableDeferred<Unit>()
        onRegister = { _, onLocked -> onLocked(); request.await() }
        val repo = started(url(1), url(2))
        runCurrent()
        repo.cancel()
        assertTrue((repo.state.value as OpmlState.Running).stopping)
        request.complete(Unit)
        runCurrent()
        assertEquals(1, repo.result().added)
        assertEquals(listOf(url(2)), repo.result().notAttempted.urls())
        assertEquals(1, calls.size)
    }

    @Test fun cancelRacingLockAcquisition_isExactlyOneOutcome() = runTest {
        lateinit var repo: OpmlRepository
        onRegister = { _, onLocked -> repo.cancel(); onLocked() }
        repo = started(url(1), url(2))
        runCurrent()
        val result = repo.result()
        assertEquals(0, result.added)
        assertEquals(listOf(url(1), url(2)), result.notAttempted.urls())
        assertEquals(1, calls.size)
    }

    @Test fun retry_rerunsFailedAndNotAttemptedWithSameFetching() = runTest {
        onRegister = { url, onLocked ->
            onLocked()
            if (url == url(2)) throw RssHttpFailure(500)
            if (url == url(3)) throw RssWifiUnavailable()
        }
        val repo = started(url(1), url(2), url(3), fetching = false)
        runCurrent()
        calls.clear()
        onRegister = { _, onLocked -> onLocked() }
        assertNull(repo.retry())
        runCurrent()
        assertEquals(listOf(url(2) to false, url(3) to false), calls)
        val result = repo.result()
        assertEquals(3, result.added)
        assertTrue(result.failed.isEmpty() && result.notAttempted.isEmpty())
    }

    @Test fun localNetwork_waitsForAnswerThenRerunsOnlyThose() = runTest {
        onRegister = { url, onLocked -> onLocked(); if (url == url(2)) throw IOException(RssLocalNetworkPermissionRequired()) }
        val repo = started(url(1), url(2))
        runCurrent()
        assertEquals(listOf(url(2)), repo.result().localNetwork.urls())
        assertFalse(repo.result().askFirstFetch)
        calls.clear()
        onRegister = { _, onLocked -> onLocked() }
        repo.localNetworkAnswered(true)
        runCurrent()
        assertEquals(listOf(url(2) to true), calls)
        assertEquals(2, repo.result().added)
        assertTrue(repo.result().askFirstFetch)
    }

    @Test fun localNetworkDenied_movesFeedsToFailed() = runTest {
        onRegister = { _, onLocked -> onLocked(); throw RssLocalNetworkPermissionRequired() }
        val repo = started(url(1))
        runCurrent()
        repo.localNetworkAnswered(false)
        val result = repo.result()
        assertTrue(result.localNetwork.isEmpty())
        assertEquals(LOCAL_NETWORK_PERMISSION_REQUIRED, result.failed.single().reason)
        assertFalse(result.askFirstFetch)
    }

    @Test fun localNetworkGrant_whileBackupBusyOrOffline_leavesFeedsNotAttempted() = runTest {
        onRegister = { _, onLocked -> onLocked(); throw RssLocalNetworkPermissionRequired() }
        val busyRepo = started(url(1))
        runCurrent()
        busy = true
        calls.clear()
        assertEquals(OpmlStartRefusal.BACKUP_RUNNING, busyRepo.localNetworkAnswered(true))
        runCurrent()
        assertTrue(calls.isEmpty())
        assertEquals(listOf(url(1)), busyRepo.result().notAttempted.urls())
        assertTrue(busyRepo.result().localNetwork.isEmpty())
        busy = false
        val offlineRepo = started(url(2))
        runCurrent()
        calls.clear()
        assertNull(offlineRepo.localNetworkAnswered(true, online = false))
        runCurrent()
        assertTrue(calls.isEmpty())
        assertEquals(listOf(url(2)), offlineRepo.result().notAttempted.urls())
    }

    @Test fun open_readsFileNameOffTheCallingThread() = runTest {
        file(url(1))
        val caller = Thread.currentThread()
        var nameThread: Thread? = null
        val storage = object : BackupDestination by destination {
            override fun displayName(target: String): String? {
                nameThread = Thread.currentThread()
                return destination.displayName(target)
            }
        }
        OpmlRepository(backgroundScope, { _, _, _ -> }, { emptySet() }, { emptyList() }, { emptySet() }, storage, { false })
            .open("file")
        assertTrue(nameThread != null && nameThread !== caller)
    }

    @Test fun firstFetch_askedOnceOnlyWhenFetchingOn() = runTest {
        val off = started(url(1), fetching = false)
        runCurrent()
        assertFalse(off.result().askFirstFetch)
        off.close()
        onRegister = { url, onLocked -> onLocked(); if (url == url(3)) throw RssHttpFailure(500) }
        val on = started(url(2), url(3))
        runCurrent()
        assertTrue(on.result().askFirstFetch)
        on.firstFetchAnswered()
        assertFalse(on.result().askFirstFetch)
        onRegister = { _, onLocked -> onLocked() }
        on.retry()
        runCurrent()
        assertEquals(2, on.result().added)
        assertFalse(on.result().askFirstFetch)
    }

    @Test fun close_returnsToIdle() = runTest {
        val repo = started(url(1))
        runCurrent()
        repo.close()
        assertEquals(OpmlState.Idle, repo.state.value)
    }

    private fun feed(n: Int, siteUrl: String? = null) = RssFeedEntity("f$n", url(n), "Feed $n", siteUrl = siteUrl)

    @Test fun save_writesActiveFeedsInOrder() = runTest {
        activeFeeds = listOf(feed(3), feed(1), feed(2))
        destination.contents["out"] = ByteArray(0)
        assertEquals(OpmlSaveResult.Saved("out.json", 3), repository().save("out", includePrivate = true))
        val written = OpmlParser.parse(destination.contents.getValue("out").inputStream())
        assertEquals(listOf(url(3), url(1), url(2)), written.urls())
    }

    @Test fun save_withoutPrivate_leavesOutPrivateFeeds() = runTest {
        privateDomains = setOf("secret.example")
        activeFeeds = listOf(feed(1), RssFeedEntity("p", "https://secret.example/feed", "P"), feed(2, "https://www.secret.example/"))
        destination.contents["out"] = ByteArray(0)
        assertEquals(OpmlSaveResult.Saved("out.json", 1), repository().save("out", includePrivate = false))
        assertEquals(OpmlSaveResult.Saved("out.json", 3), repository().save("out", includePrivate = true))
    }

    @Test fun save_nothingLeft_returnsNothingToSaveAndDeletesEmptyFile() = runTest {
        privateDomains = setOf("example.com")
        activeFeeds = listOf(feed(1))
        destination.contents["out"] = ByteArray(0)
        assertEquals(OpmlSaveResult.NothingToSave, repository().save("out", includePrivate = false))
        assertFalse("out" in destination.contents)
    }

    @Test fun saveFailure_deletesFileItOpened() = runTest {
        activeFeeds = listOf(feed(1))
        destination.contents["out"] = "older".toByteArray()
        destination.onWrite = { throw IOException("Storage app failed") }
        assertEquals(OpmlSaveResult.Failed, repository().save("out", includePrivate = true))
        assertFalse("out" in destination.contents)
    }

    @Test fun openFailure_deletesEmptyFile() = runTest {
        activeFeeds = listOf(feed(1))
        destination.onOpen = { throw FileNotFoundException(it) }
        destination.contents["empty"] = ByteArray(0)
        destination.contents["kept"] = "older".toByteArray()
        val repo = repository()
        assertEquals(OpmlSaveResult.Failed, repo.save("empty", includePrivate = true))
        assertFalse("empty" in destination.contents)
        assertEquals(OpmlSaveResult.Failed, repo.save("kept", includePrivate = true))
        assertTrue("kept" in destination.contents)
    }
}
