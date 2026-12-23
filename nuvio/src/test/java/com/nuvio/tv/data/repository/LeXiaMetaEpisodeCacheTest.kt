package com.nuvio.tv.data.repository

import android.content.Context
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.data.remote.api.AddonApi
import com.nuvio.tv.data.remote.dto.MetaDto
import com.nuvio.tv.data.remote.dto.MetaResponseDto
import com.nuvio.tv.data.remote.dto.VideoDto
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonResource
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.repository.AddonRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response

/**
 * A series meta without episodes must not hide another addon's episodes for hours just because
 * that addon failed for a moment; and when every addon really answered, it stays cached.
 */
class LeXiaMetaEpisodeCacheTest {

    private val contentId = "tt0944947"
    private val withoutEpisodes = MetaDto(id = contentId, type = "series", name = "Localized", poster = "poster")
    private val withEpisodes = MetaDto(
        id = contentId, type = "series", name = "Original",
        videos = listOf(VideoDto(id = "$contentId:1:1", name = "Pilot", season = 1, episode = 1))
    )

    @Test
    fun `a short failure of the episode addon is retried on the next lookup`() = runTest {
        val bCalls = AtomicInteger()
        val api = mockk<AddonApi>()
        coEvery { api.getMeta(any()) } coAnswers {
            onceUnderWay()
            if (firstArg<String>().startsWith("https://a.")) Response.success(MetaResponseDto(meta = withoutEpisodes))
            else if (bCalls.incrementAndGet() == 1) throw IOException("timeout")
            else Response.success(MetaResponseDto(meta = withEpisodes))
        }
        val repository = newRepository(api, addon("a"), addon("b"))

        val first = success(repository.getMetaFromAllAddons("series", contentId).last())
        assertTrue(first.videos.isEmpty())
        // Kept only briefly (5 min), not the 6 h default; within that time no new requests.
        assertTrue(cachedLifetimeMs(repository) in 1..5 * 60_000L)
        repository.getMetaFromAllAddons("series", contentId).last()
        assertEquals(1, bCalls.get())

        expireCache(repository)
        val second = success(repository.getMetaFromAllAddons("series", contentId).last())
        assertEquals("Localized", second.name)
        assertEquals(listOf(1 to 1), second.videos.map { it.season to it.episode })
        assertEquals(2, bCalls.get())
    }

    @Test
    fun `a server error of the episode addon is retried on the next lookup`() = runTest {
        val bCalls = AtomicInteger()
        val api = mockk<AddonApi>()
        coEvery { api.getMeta(any()) } coAnswers {
            onceUnderWay()
            if (firstArg<String>().startsWith("https://a.")) Response.success(MetaResponseDto(meta = withoutEpisodes))
            else if (bCalls.incrementAndGet() == 1) Response.error(503, "".toResponseBody("application/json".toMediaType()))
            else Response.success(MetaResponseDto(meta = withEpisodes))
        }
        val repository = newRepository(api, addon("a"), addon("b"))

        repository.getMetaFromAllAddons("series", contentId).last()
        assertTrue(cachedLifetimeMs(repository) in 1..5 * 60_000L)
        expireCache(repository)
        val second = success(repository.getMetaFromAllAddons("series", contentId).last())
        assertEquals(1, second.videos.size)
        assertEquals(2, bCalls.get())
    }

    @Test
    fun `when every addon answered without episodes the result stays cached`() = runTest {
        val api = mockk<AddonApi>()
        coEvery { api.getMeta(any()) } coAnswers {
            onceUnderWay()
            if (firstArg<String>().startsWith("https://a.")) Response.success(MetaResponseDto(meta = withoutEpisodes))
            else Response.error(404, "".toResponseBody("application/json".toMediaType()))
        }
        val repository = newRepository(api, addon("a"), addon("b"))

        repository.getMetaFromAllAddons("series", contentId).last()
        val second = success(repository.getMetaFromAllAddons("series", contentId).last())
        assertEquals("Localized", second.name)
        // The full lifetime (6 h without Cache-Control) and no new requests: one each.
        assertTrue(cachedLifetimeMs(repository) > 5 * 60 * 60_000L)
        coVerify(exactly = 2) { api.getMeta(any()) }
    }

    @Test
    fun `a series with episodes stays cached`() = runTest {
        val api = mockk<AddonApi>()
        coEvery { api.getMeta(any()) } returns Response.success(MetaResponseDto(meta = withEpisodes))
        val repository = newRepository(api, addon("a"), addon("b"))

        repository.getMetaFromAllAddons("series", contentId).last()
        repository.getMetaFromAllAddons("series", contentId).last()
        coVerify(exactly = 1) { api.getMeta(any()) }
    }

    private var asked: MetaRepositoryImpl? = null

    /**
     * An answer never comes before its request is noted as under way; a fake one can, within
     * microseconds, and the finished request is then noted for good and answers the next lookup too
     * (pr-build, 23 Aralık).
     */
    private suspend fun onceUnderWay() {
        val field = MetaRepositoryImpl::class.java.getDeclaredField("inFlightAddonMeta").apply { isAccessible = true }
        withTimeout(10_000) { while ((field.get(asked) as Map<*, *>).isEmpty()) delay(1) }
    }

    private fun cacheEntry(repository: MetaRepositoryImpl): Any {
        val field = MetaRepositoryImpl::class.java.getDeclaredField("addonMetaCache").apply { isAccessible = true }
        return (field.get(repository) as Map<*, *>).values.single()!!
    }

    private fun expiryField(entry: Any) = entry.javaClass.getDeclaredField("expiresAtMs").apply { isAccessible = true }

    private fun cachedLifetimeMs(repository: MetaRepositoryImpl): Long {
        val entry = cacheEntry(repository)
        return expiryField(entry).getLong(entry) - System.currentTimeMillis()
    }

    /** As if the stored time had passed. */
    private fun expireCache(repository: MetaRepositoryImpl) {
        val entry = cacheEntry(repository)
        expiryField(entry).setLong(entry, System.currentTimeMillis() - 1)
    }

    private fun success(result: NetworkResult<Meta>): Meta = (result as NetworkResult.Success).data

    private fun addon(key: String) = Addon(
        id = "test.addon.$key",
        name = "Test Addon $key",
        version = "1.0.0",
        description = null,
        logo = null,
        baseUrl = "https://$key.addon.example",
        catalogs = emptyList(),
        types = listOf(ContentType.MOVIE, ContentType.SERIES),
        rawTypes = listOf("movie", "series"),
        resources = listOf(AddonResource(name = "meta", types = listOf("movie", "series"), idPrefixes = null)),
        idPrefixes = listOf("tt")
    )

    private fun newRepository(api: AddonApi, vararg addons: Addon): MetaRepositoryImpl {
        val context = mockk<Context>(relaxed = true) {
            every { getString(any()) } returns "Episode"
            every { getString(any(), *anyVararg()) } returns "No supported addon"
        }
        val addonRepository = mockk<AddonRepository>(relaxed = true) {
            every { getInstalledAddons() } returns flowOf(addons.toList())
        }
        return MetaRepositoryImpl(context = context, api = api, addonRepository = addonRepository, serverCatalog = mockk(relaxed = true))
            .also { asked = it }
    }
}
