package com.joseslavkis.agro.mobile.core.data.updates

import com.joseslavkis.agro.mobile.core.domain.updates.ReleaseFailure
import com.joseslavkis.agro.mobile.core.domain.updates.ReleaseFeed
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateChannel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull

class GitHubReleaseSourceTest {
    private val now = Instant.parse("2026-12-26T12:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val stableUrl = "https://api.github.com/repos/example/agro/releases/latest"
    private val previewUrl = "https://api.github.com/repos/example/agro/releases?per_page=5"
    private val assets = "https://github.com/example/agro/releases/download/v1.1.0/"
    private val metadataUrl = "${assets}update.json"
    private val apkUrl = "${assets}agro-v1.1.0.apk"

    @Test
    fun usesConditionalRequestsAndReusesPayloadsOn304() =
        runBlocking {
            val calls = mutableListOf<Pair<String, String?>>()
            val source =
                source { url, etag ->
                    calls.add(url to etag)
                    if (etag != null) {
                        UpdateResponse(304)
                    } else {
                        when (url) {
                            stableUrl -> response(release(), etag = "\"release\"")
                            metadataUrl -> response(metadata(), etag = "\"metadata\"")
                            else -> error("Unexpected URL: $url")
                        }
                    }
                }

            val first = source.published(UpdateChannel.STABLE)
            assertEquals(
                apkUrl,
                assertIs<ReleaseFeed.Published>(first)
                    .releases
                    .single()
                    .metadata
                    ?.downloadUrl,
            )
            assertEquals(first, source.published(UpdateChannel.STABLE))
            assertEquals(
                listOf(
                    stableUrl to null,
                    metadataUrl to null,
                    stableUrl to "\"release\"",
                    metadataUrl to "\"metadata\"",
                ),
                calls,
            )
        }

    @Test
    fun ignoresUnpublishedOrWrongChannelWithoutFetchingAssets() =
        runBlocking {
            for (release in listOf(release().put("draft", true), release().put("prerelease", true))) {
                val source =
                    source { url, _ ->
                        assertEquals(stableUrl, url)
                        response(release)
                    }
                assertEquals(ReleaseFeed.Published(emptyList()), source.published(UpdateChannel.STABLE))
            }

            val source =
                source { url, _ ->
                    assertEquals(previewUrl, url)
                    response(JSONArray().put(release().put("published_at", JSONObject.NULL)))
                }
            assertEquals(ReleaseFeed.Published(emptyList()), source.published(UpdateChannel.PRERELEASE))
        }

    @Test
    fun doesNotFollowUntrustedAssetUrlsOrMismatchedMetadata() =
        runBlocking {
            val foreign = "https://github.com/different/agro/releases/download/v1.1.0/update.json"
            val wrongAsset =
                source { url, _ ->
                    assertEquals(stableUrl, url)
                    response(release(metadataDownload = foreign))
                }
            val wrongValue =
                source { url, _ ->
                    when (url) {
                        stableUrl -> response(release())
                        metadataUrl -> response(metadata().put("versionCode", "3"))
                        else -> error("Unexpected URL: $url")
                    }
                }
            for (source in listOf(wrongAsset, wrongValue)) {
                val feed = assertIs<ReleaseFeed.Published>(source.published(UpdateChannel.STABLE))
                assertNull(feed.releases.single().metadata)
            }
        }

    @Test
    fun rateLimitsSuppressEvenManualNetworkRequestsUntilRetryTime() =
        runBlocking {
            var calls = 0
            val source =
                source { _, _ ->
                    calls++
                    UpdateResponse(429, retryAt = now.plusSeconds(120))
                }
            val failure = ReleaseFeed.Failed(ReleaseFailure.RATE_LIMITED, now.plusSeconds(120))
            assertEquals(failure, source.published(UpdateChannel.STABLE))
            assertEquals(failure, source.published(UpdateChannel.PRERELEASE))
            assertEquals(1, calls)
        }

    @Test
    fun doesNotFetchTheAssetAfterTheListingConsumesTheLastRequest() =
        runBlocking {
            val retry = now.plusSeconds(120)
            val source =
                source { url, _ ->
                    assertEquals(stableUrl, url)
                    response(release()).copy(retryAt = retry)
                }

            assertEquals(ReleaseFeed.Failed(ReleaseFailure.RATE_LIMITED, retry), source.published(UpdateChannel.STABLE))
        }

    @Test
    fun finalBudgetListingWithoutAssetsReportsReset() =
        runBlocking {
            val retry = now.plusSeconds(120)
            val source =
                source { url, _ ->
                    assertEquals(stableUrl, url)
                    response(release().put("assets", JSONArray())).copy(retryAt = retry)
                }

            assertEquals(
                ReleaseFeed.Failed(ReleaseFailure.RATE_LIMITED, retry),
                source.published(UpdateChannel.STABLE),
            )
        }

    @Test
    fun notFoundWithExhaustedBudgetResetReportsRateLimitAndSuppressesRetryRequests() =
        runBlocking {
            val retry = now.plusSeconds(120)
            var calls = 0
            val source =
                source { url, _ ->
                    calls += 1
                    assertEquals(stableUrl, url)
                    UpdateResponse(404, retryAt = retry)
                }

            val limited = ReleaseFeed.Failed(ReleaseFailure.RATE_LIMITED, retry)
            assertEquals(limited, source.published(UpdateChannel.STABLE))
            assertEquals(limited, source.published(UpdateChannel.STABLE))
            assertEquals(1, calls)
        }

    @Test
    fun reportsConnectivityAndDoesNotSwallowCancellation() =
        runBlocking {
            assertEquals(
                ReleaseFeed.Failed(ReleaseFailure.OFFLINE),
                source { _, _ -> throw UnknownHostException() }.published(UpdateChannel.STABLE),
            )
            assertEquals(
                ReleaseFeed.Failed(ReleaseFailure.TIMEOUT),
                source { _, _ -> throw SocketTimeoutException() }.published(UpdateChannel.STABLE),
            )
            assertFailsWith<CancellationException> {
                source { _, _ -> throw CancellationException("test") }.published(UpdateChannel.STABLE)
            }
            Unit
        }

    @Test
    fun distinguishesNoReleaseFromInvalidResponse() =
        runBlocking {
            assertEquals(
                ReleaseFeed.Published(emptyList()),
                source { _, _ -> UpdateResponse(404) }.published(UpdateChannel.STABLE),
            )
            assertEquals(
                ReleaseFeed.Failed(ReleaseFailure.INVALID_RESPONSE),
                source { _, _ -> UpdateResponse(200, "not json") }.published(UpdateChannel.STABLE),
            )
        }

    private fun source(get: suspend (String, String?) -> UpdateResponse): GitHubReleaseSource =
        GitHubReleaseSource("example/agro", clock) { url, etag, _ -> get(url, etag) }

    private fun release(metadataDownload: String = metadataUrl): JSONObject =
        JSONObject()
            .put("tag_name", "v1.1.0")
            .put("draft", false)
            .put("prerelease", false)
            .put("published_at", now.toString())
            .put(
                "assets",
                JSONArray()
                    .put(asset("update.json", metadataDownload, 400))
                    .put(asset("agro-v1.1.0.apk", apkUrl, 1024)),
            )

    private fun asset(
        name: String,
        url: String,
        size: Int,
    ): JSONObject =
        JSONObject()
            .put("name", name)
            .put("state", "uploaded")
            .put("browser_download_url", url)
            .put("size", size)

    private fun metadata(): JSONObject =
        JSONObject()
            .put("schemaVersion", 1)
            .put("versionName", "1.1.0")
            .put("versionCode", 3)
            .put("applicationId", "com.joseslavkis.agro.mobile")
            .put("minSdk", 34)
            .put("downloadUrl", apkUrl)
            .put("sizeBytes", 1024)
            .put("sha256", "a".repeat(64))
            .put("publishedAt", now.toString())
            .put("releaseNotes", "Mejoras de estabilidad")
            .put("signingCertificateSha256", "b".repeat(64))
            .put("sourceCommit", "c".repeat(40))

    private fun response(
        json: Any,
        etag: String? = null,
    ) = UpdateResponse(200, json.toString(), etag)
}
