package com.nuvio.tv.core.plugin

import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.plugin.cloudstream.ExternalExtensionLoader
import com.nuvio.tv.core.plugin.cloudstream.ExternalExtensionRunner
import com.nuvio.tv.core.plugin.cloudstream.ExternalRepoParser
import com.nuvio.tv.data.local.PluginDataStore
import com.nuvio.tv.domain.model.PluginRepository
import com.nuvio.tv.domain.model.RepositoryType
import com.nuvio.tv.domain.model.ScraperInfo
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** From PluginManagerRefreshTest: only what LeXia has (no profiles, no startup refresh). */
class PluginManagerRefreshTest {
    @Test
    fun `refreshing a disabled JS repository that replaces every scraper keeps new scrapers disabled`() = runBlocking {
        val server = MockWebServer()
        val code = "module.exports = {}"
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "application/json")
                .setBody(
                    """{"name":"JS repo","version":"2","scrapers":[{"id":"added","name":"Added","version":"1","filename":"added.js"}]}""",
                ),
        )
        server.enqueue(MockResponse().setHeader("Content-Length", code.toByteArray().size))
        server.enqueue(MockResponse().setBody(code))
        server.start()

        val repo = PluginRepository(
            id = "repo-js",
            name = "JS repo",
            url = server.url("/manifest.json").toString(),
            scraperCount = 1,
        )
        val dataStore = mockk<PluginDataStore>(relaxed = true)
        every { dataStore.repositories } returns flowOf(listOf(repo))
        every { dataStore.scrapers } returns flowOf(
            listOf(
                scraper("repo-js", idSuffix = "old-one", enabled = false),
                scraper("repo-js", idSuffix = "old-two", enabled = false),
            ),
        )
        val savedSlot = slot<List<ScraperInfo>>()
        coEvery { dataStore.saveScrapers(capture(savedSlot)) } returns Unit

        newManager(dataStore).refreshRepository("repo-js")

        assertEquals(listOf("repo-js:added"), savedSlot.captured.map { it.id })
        assertFalse(savedSlot.captured.single().enabled)
        coVerify(exactly = 1) { dataStore.deleteScraperCode("repo-js:old-one") }
        coVerify(exactly = 1) { dataStore.deleteScraperCode("repo-js:old-two") }
        server.shutdown()
    }

    @Test
    fun `refreshing a disabled JS repository keeps newly added scrapers disabled`() = runBlocking {
        val server = MockWebServer()
        val code = "module.exports = {}"
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "application/json")
                .setBody(
                    """{"name":"Disabled JS repo","version":"2","scrapers":[{"id":"existing","name":"Existing","version":"2","filename":"existing.js"},{"id":"added","name":"Added","version":"1","filename":"added.js"}]}""",
                ),
        )
        repeat(2) {
            server.enqueue(MockResponse().setHeader("Content-Length", code.toByteArray().size))
            server.enqueue(MockResponse().setBody(code))
        }
        server.start()

        val repo = PluginRepository(
            id = "repo-js-off",
            name = "Disabled JS repo",
            url = server.url("/manifest.json").toString(),
            scraperCount = 1,
        )
        val dataStore = mockk<PluginDataStore>(relaxed = true)
        every { dataStore.repositories } returns flowOf(listOf(repo))
        every { dataStore.scrapers } returns flowOf(
            listOf(scraper("repo-js-off", idSuffix = "existing", enabled = false)),
        )
        val savedSlot = slot<List<ScraperInfo>>()
        coEvery { dataStore.saveScrapers(capture(savedSlot)) } returns Unit

        newManager(dataStore).refreshRepository("repo-js-off")

        assertEquals(2, savedSlot.captured.size)
        assertTrue(savedSlot.captured.none { it.enabled })
        server.shutdown()
    }

    @Test
    fun `refreshing a JS repository with only manifest-disabled scrapers still enables newly recovered scrapers`() = runBlocking {
        val server = MockWebServer()
        val code = "module.exports = {}"
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "application/json")
                .setBody(
                    """{"name":"Partial JS repo","version":"2","scrapers":[{"id":"disabled-in-manifest","name":"Manifest Off","version":"1","filename":"off.js","enabled":false},{"id":"recovered","name":"Recovered","version":"1","filename":"recovered.js","enabled":true}]}""",
                ),
        )
        repeat(2) {
            server.enqueue(MockResponse().setHeader("Content-Length", code.toByteArray().size))
            server.enqueue(MockResponse().setBody(code))
        }
        server.start()

        val repo = PluginRepository(
            id = "repo-partial",
            name = "Partial JS repo",
            url = server.url("/manifest.json").toString(),
            scraperCount = 2,
        )
        val dataStore = mockk<PluginDataStore>(relaxed = true)
        every { dataStore.repositories } returns flowOf(listOf(repo))
        every { dataStore.scrapers } returns flowOf(
            listOf(
                scraper(
                    repositoryId = "repo-partial",
                    idSuffix = "disabled-in-manifest",
                    enabled = false,
                    manifestEnabled = false,
                ),
            ),
        )
        val savedSlot = slot<List<ScraperInfo>>()
        coEvery { dataStore.saveScrapers(capture(savedSlot)) } returns Unit

        newManager(dataStore).refreshRepository("repo-partial")

        val byId = savedSlot.captured.associateBy { it.id }
        assertFalse(byId.getValue("repo-partial:disabled-in-manifest").enabled)
        assertTrue(byId.getValue("repo-partial:recovered").enabled)
        server.shutdown()
    }

    private fun newManager(
        dataStore: PluginDataStore,
        externalRepoParser: ExternalRepoParser = mockk(relaxed = true),
        externalExtensionLoader: ExternalExtensionLoader = mockk(relaxed = true),
    ): PluginManager = PluginManager(
        dataStore = dataStore,
        runtime = mockk(relaxed = true),
        pluginSyncService = mockk(relaxed = true),
        authManager = mockk<AuthManager>(relaxed = true),
        externalRepoParser = externalRepoParser,
        externalExtensionLoader = externalExtensionLoader,
        externalExtensionRunner = mockk<ExternalExtensionRunner>(relaxed = true),
    )

    private fun scraper(
        repositoryId: String,
        idSuffix: String = "scraper",
        enabled: Boolean = true,
        manifestEnabled: Boolean = true,
        type: RepositoryType = RepositoryType.NUVIO_JS,
    ): ScraperInfo = ScraperInfo(
        id = "$repositoryId:$idSuffix",
        name = "Scraper",
        description = "",
        version = "1",
        filename = "scraper.js",
        supportedTypes = listOf("movie"),
        enabled = enabled,
        manifestEnabled = manifestEnabled,
        logo = null,
        contentLanguage = emptyList(),
        repositoryId = repositoryId,
        formats = null,
        type = type,
    )
}
