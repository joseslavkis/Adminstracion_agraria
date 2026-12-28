package com.joseslavkis.agro.mobile.core.data.updates

import com.joseslavkis.agro.mobile.core.domain.updates.PublishedRelease
import com.joseslavkis.agro.mobile.core.domain.updates.ReleaseFailure
import com.joseslavkis.agro.mobile.core.domain.updates.ReleaseFeed
import com.joseslavkis.agro.mobile.core.domain.updates.ReleaseSource
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateChannel
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateMetadata
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.Clock
import java.time.Instant

class GitHubReleaseSource internal constructor(
    repository: String,
    private val clock: Clock,
    private val http: UpdateHttp,
) : ReleaseSource {
    constructor(repository: String) : this(repository, Clock.systemUTC(), GitHubUpdateHttp())

    init {
        require(REPOSITORY.matches(repository)) { "Expected a GitHub owner/repository" }
    }

    private val api = "https://api.github.com/repos/$repository/releases"
    private val downloads = "https://github.com/$repository/releases/download"
    private val lock = Mutex()
    private val cache = LinkedHashMap<String, UpdateResponse>()
    private var retryAt: Instant? = null

    override suspend fun published(channel: UpdateChannel): ReleaseFeed = lock.withLock { fetch(channel) }

    private suspend fun fetch(channel: UpdateChannel): ReleaseFeed =
        try {
            ReleaseFeed.Published(releases(channel).mapNotNull { it.published(channel) })
        } catch (failure: Unavailable) {
            ReleaseFeed.Failed(failure.reason, retryAt)
        } catch (_: JSONException) {
            ReleaseFeed.Failed(ReleaseFailure.INVALID_RESPONSE)
        } catch (_: InvalidUpdateResponse) {
            ReleaseFeed.Failed(ReleaseFailure.INVALID_RESPONSE)
        } catch (_: SocketTimeoutException) {
            ReleaseFeed.Failed(ReleaseFailure.TIMEOUT)
        } catch (_: UnknownHostException) {
            ReleaseFeed.Failed(ReleaseFailure.OFFLINE)
        } catch (_: ConnectException) {
            ReleaseFeed.Failed(ReleaseFailure.OFFLINE)
        } catch (_: IOException) {
            ReleaseFeed.Failed(ReleaseFailure.UNAVAILABLE)
        }

    private suspend fun releases(channel: UpdateChannel): List<JSONObject> =
        when (channel) {
            UpdateChannel.STABLE -> {
                get("$api/latest", RELEASE_LIMIT)
                    ?.let { listOf(it.objectValue()) }
                    .orEmpty()
            }

            UpdateChannel.PRERELEASE -> {
                get("$api?per_page=$PREVIEW_COUNT", RELEASE_LIMIT)
                    ?.let {
                        val array = it.jsonValue() as? JSONArray ?: throw JSONException("Expected releases")
                        List(minOf(array.length(), PREVIEW_COUNT), array::getJSONObject)
                    }.orEmpty()
            }
        }

    private suspend fun JSONObject.published(channel: UpdateChannel): PublishedRelease? {
        val draft = get("draft") as? Boolean ?: throw JSONException("Expected draft flag")
        val prerelease = get("prerelease") as? Boolean ?: throw JSONException("Expected prerelease flag")
        if (!channel.accepts(draft, prerelease) || opt("published_at") !is String) return null
        val tag = text("tag_name")
        return PublishedRelease(tag, prerelease, metadata(tag, optJSONArray("assets")))
    }

    private suspend fun metadata(
        tag: String,
        assets: JSONArray?,
    ): UpdateMetadata? {
        if (!TAG.matches(tag) || assets == null) return null
        val apk = "agro-$tag.apk"
        val metadataUrl = "$downloads/$tag/update.json"
        val apkUrl = "$downloads/$tag/$apk"
        val declarations = List(assets.length(), assets::getJSONObject)
        val json = declarations.singleOrNull { it.isUploadedAsset("update.json", metadataUrl) }
        val packageAsset = declarations.singleOrNull { it.isUploadedAsset(apk, apkUrl) }
        return if (json != null && packageAsset != null && json.number("size") in 1..METADATA_LIMIT.toLong()) {
            val declared = get(metadataUrl, METADATA_LIMIT)?.decodeMetadata()
            declared?.takeIf { it.downloadUrl == apkUrl && it.sizeBytes == packageAsset.number("size") }
        } else {
            null
        }
    }

    private suspend fun get(
        url: String,
        maxBytes: Int,
    ): String? {
        requireRequestBudget()
        val previous = cache[url]
        val response = http.get(url, previous?.etag, maxBytes)
        if (url.startsWith(api)) retryAt = response.retryAt
        if (retryAt?.isAfter(clock.instant()) == true) rateLimited()
        return when (response.status) {
            HTTP_OK -> {
                cache.remove(url)
                if (response.etag != null) cache[url] = response
                if (cache.size > CACHE_CAPACITY) cache.remove(cache.keys.first())
                response.body
            }

            HTTP_NOT_MODIFIED -> {
                previous?.body ?: throw InvalidUpdateResponse()
            }

            HTTP_NOT_FOUND -> {
                cache.remove(url)
                null
            }

            else -> {
                throw failure(response)
            }
        }
    }

    private fun requireRequestBudget() {
        if (retryAt?.isAfter(clock.instant()) == true) throw Unavailable(ReleaseFailure.RATE_LIMITED)
        retryAt = null
    }

    private fun failure(response: UpdateResponse): Unavailable {
        val exceededBudget = response.status == HTTP_FORBIDDEN && response.retryAt != null
        val limited = response.status == HTTP_RATE_LIMIT || exceededBudget
        return if (limited) {
            val now = clock.instant()
            retryAt = response.retryAt?.takeIf { it.isAfter(now) } ?: now.plusSeconds(DEFAULT_RETRY)
            Unavailable(ReleaseFailure.RATE_LIMITED)
        } else {
            Unavailable(ReleaseFailure.UNAVAILABLE)
        }
    }
}

private class Unavailable(
    val reason: ReleaseFailure,
) : IOException()

private fun rateLimited(): Nothing = throw Unavailable(ReleaseFailure.RATE_LIMITED)

private fun JSONObject.isUploadedAsset(
    name: String,
    url: String,
): Boolean = opt("name") == name && opt("state") == "uploaded" && opt("browser_download_url") == url

private fun String.decodeMetadata(): UpdateMetadata? =
    try {
        objectValue().toMetadata()
    } catch (_: JSONException) {
        null
    }

internal fun JSONObject.toMetadata(): UpdateMetadata =
    UpdateMetadata(
        schemaVersion = integer("schemaVersion"),
        versionName = text("versionName"),
        versionCode = number("versionCode"),
        applicationId = text("applicationId"),
        minSdk = integer("minSdk"),
        downloadUrl = text("downloadUrl"),
        sizeBytes = number("sizeBytes"),
        sha256 = text("sha256"),
        publishedAt = text("publishedAt"),
        releaseNotes = text("releaseNotes"),
        signingCertificateSha256 = text("signingCertificateSha256"),
        sourceCommit = text("sourceCommit"),
    )

private fun String.objectValue(): JSONObject {
    val value = jsonValue()
    return value as? JSONObject ?: throw JSONException("Expected a JSON object")
}

private fun String.jsonValue(): Any =
    with(JSONTokener(this)) {
        val value = nextValue()
        if (nextClean() != '\u0000') throw JSONException("Trailing JSON data")
        value
    }

private fun JSONObject.text(key: String): String = get(key) as? String ?: throw JSONException("Expected text for $key")

private fun JSONObject.number(key: String): Long =
    when (val value = get(key)) {
        is Int -> value.toLong()
        is Long -> value
        else -> throw JSONException("Expected an integer for $key")
    }

private fun JSONObject.integer(key: String): Int =
    number(key)
        .takeIf { it in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong() }
        ?.toInt() ?: throw JSONException("Integer out of range for $key")

private val REPOSITORY = Regex("[A-Za-z0-9][A-Za-z0-9-]*/[A-Za-z0-9_][A-Za-z0-9_.-]*")
private val TAG = Regex("v[0-9]{1,10}\\.[0-9]{1,10}\\.[0-9]{1,10}")
private const val CACHE_CAPACITY = 12
private const val PREVIEW_COUNT = 5
private const val RELEASE_LIMIT = 512 * 1024
private const val METADATA_LIMIT = 64 * 1024
private const val DEFAULT_RETRY = 60L
private const val HTTP_OK = 200
private const val HTTP_NOT_MODIFIED = 304
private const val HTTP_FORBIDDEN = 403
private const val HTTP_NOT_FOUND = 404
private const val HTTP_RATE_LIMIT = 429
