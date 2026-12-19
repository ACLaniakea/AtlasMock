package dev.aclaniakea.atlasmock.util

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class ReleaseInfo(
    val tagName: String,
    val versionName: String,
    val title: String,
    val notes: String,
    val htmlUrl: String,
    val downloadUrl: String?,
    val publishedAt: String,
)

sealed interface UpdateCheckState {
    data object Idle : UpdateCheckState
    data object Checking : UpdateCheckState
    data class UpToDate(val currentVersion: String, val latestTag: String?) : UpdateCheckState
    data class UpdateAvailable(val currentVersion: String, val release: ReleaseInfo) : UpdateCheckState
    data class Error(val message: String) : UpdateCheckState
}

object UpdateChecker {
    const val REPO_URL = "https://github.com/ACLaniakea/AtlasMock"
    const val RELEASES_URL = "$REPO_URL/releases"
    const val ISSUES_URL = "$REPO_URL/issues"

    private const val LATEST_RELEASE_API = "https://api.github.com/repos/ACLaniakea/AtlasMock/releases/latest"
    private const val LATEST_TAG_API = "https://api.github.com/repos/ACLaniakea/AtlasMock/tags?per_page=1"
    private const val TIMEOUT_MS = 8_000

    fun normalizeVersion(raw: String): String =
        raw.trim().removePrefix("v").removePrefix("V")

    fun compareVersions(a: String, b: String): Int {
        val left = normalizeVersion(a)
        val right = normalizeVersion(b)
        val (leftCore, leftPre) = splitPreRelease(left)
        val (rightCore, rightPre) = splitPreRelease(right)
        val leftParts = leftCore.split('.').map { it.toIntOrNull() ?: 0 }
        val rightParts = rightCore.split('.').map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(leftParts.size, rightParts.size)
        for (i in 0 until maxLen) {
            val l = leftParts.getOrElse(i) { 0 }
            val r = rightParts.getOrElse(i) { 0 }
            if (l != r) return l.compareTo(r)
        }
        return when {
            leftPre == null && rightPre == null -> 0
            leftPre == null -> 1
            rightPre == null -> -1
            else -> leftPre.compareTo(rightPre)
        }
    }

    fun parseReleaseJson(raw: String): ReleaseInfo? = runCatching {
        val json = JSONObject(raw)
        val tag = json.optString("tag_name").trim()
        if (tag.isEmpty()) return null
        val assets = json.optJSONArray("assets")
        var apkUrl: String? = null
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name").lowercase()
                if (name.endsWith(".apk")) {
                    apkUrl = asset.optString("browser_download_url").takeIf { it.isNotBlank() }
                    break
                }
            }
        }
        ReleaseInfo(
            tagName = tag,
            versionName = normalizeVersion(tag),
            title = json.optString("name").ifBlank { tag },
            notes = json.optString("body").trim(),
            htmlUrl = json.optString("html_url").ifBlank { RELEASES_URL },
            downloadUrl = apkUrl,
            publishedAt = json.optString("published_at").take(10),
        )
    }.getOrNull()

    fun parseLatestTagJson(raw: String): ReleaseInfo? = runCatching {
        val array = JSONArray(raw)
        if (array.length() == 0) return null
        val tag = array.getJSONObject(0).optString("name").trim()
        if (tag.isEmpty()) return null
        ReleaseInfo(
            tagName = tag,
            versionName = normalizeVersion(tag),
            title = tag,
            notes = "",
            htmlUrl = "$REPO_URL/releases/tag/$tag",
            downloadUrl = null,
            publishedAt = "",
        )
    }.getOrNull()

    /** Returns Pair(hasUpdate, releaseInfo). */
    fun checkLatest(currentVersion: String): Result<Pair<Boolean, ReleaseInfo?>> = runCatching {
        val releaseResponse = requestGet(LATEST_RELEASE_API, currentVersion)
        val release = when (releaseResponse.first) {
            HttpURLConnection.HTTP_OK -> parseReleaseJson(releaseResponse.second)
            HttpURLConnection.HTTP_NOT_FOUND -> {
                val tagResponse = requestGet(LATEST_TAG_API, currentVersion)
                if (tagResponse.first != HttpURLConnection.HTTP_OK) {
                    error("GitHub API HTTP ${tagResponse.first}")
                }
                parseLatestTagJson(tagResponse.second)
            }
            else -> error("GitHub API HTTP ${releaseResponse.first}")
        }
        if (release == null) return@runCatching false to null
        (compareVersions(release.versionName, currentVersion) > 0) to release
    }

    private fun requestGet(url: String, currentVersion: String): Pair<Int, String> {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "AtlasMock/$currentVersion")
        }
        return try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            code to body
        } finally {
            connection.disconnect()
        }
    }

    private fun splitPreRelease(version: String): Pair<String, String?> {
        val dash = version.indexOf('-')
        return if (dash >= 0) {
            version.substring(0, dash) to version.substring(dash + 1)
        } else {
            version to null
        }
    }
}
