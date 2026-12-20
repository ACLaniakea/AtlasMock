package dev.aclaniakea.atlasmock.sync

import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

object WebDavClient {
    const val DEFAULT_FILE_NAME = "atlasmock-sync.json"
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    private val EMPTY_BODY = ByteArray(0).toRequestBody(null)

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    /**
     * Validates server URL scheme (HTTPS by default; HTTP permitted strictly for LAN hosts when
     * [allowLanHttp] is true) and builds directory-creation URLs plus target file URL.
     */
    fun validateAndBuildFileUrl(
        serverUrl: String,
        remoteDir: String,
        fileName: String = DEFAULT_FILE_NAME,
        allowLanHttp: Boolean,
    ): Result<Pair<List<HttpUrl>, HttpUrl>> = runCatching {
        val rawBase = serverUrl.trim().trimEnd('/')
        require(rawBase.isNotEmpty()) { "WebDAV server URL is required" }
        val base = rawBase.toHttpUrlOrNull() ?: error("Invalid WebDAV server URL")
        when (base.scheme.lowercase()) {
            "https" -> Unit
            "http" -> {
                if (!allowLanHttp) error("Only HTTPS URLs are allowed unless LAN HTTP is enabled")
                if (!isLanHost(base.host)) error("Plain HTTP is allowed only for local/LAN addresses")
            }
            else -> error("Unsupported URL scheme: ${base.scheme}")
        }

        val dirSegments = remoteDir.split('/')
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != "." && it != ".." }

        val dirUrls = mutableListOf<HttpUrl>()
        var builder = base.newBuilder()
        dirSegments.forEach { segment ->
            builder = builder.addPathSegment(segment)
            dirUrls.add(builder.build().newBuilder().addPathSegment("").build())
        }
        val fileUrl = builder.addPathSegment(fileName).build()
        dirUrls to fileUrl
    }

    fun isLanHost(rawHost: String): Boolean {
        val host = rawHost.trim().trim('[', ']').lowercase()
        if (host.isEmpty()) return false
        if (host == "localhost" || host == "::1") return true
        if (host.endsWith(".local") || host.endsWith(".lan")) return true
        if (':' in host) {
            // IPv6 unique-local (fc00::/7) or link-local (fe80::/10)
            return host.startsWith("fc") || host.startsWith("fd") ||
                host.startsWith("fe8") || host.startsWith("fe9") ||
                host.startsWith("fea") || host.startsWith("feb")
        }
        val parts = host.split('.')
        if (parts.size == 1) return true // Single-label LAN hostname such as "nas"
        if (parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 }) {
            val a = parts[0].toInt()
            val b = parts[1].toInt()
            return a == 10 || a == 127 ||
                (a == 192 && b == 168) ||
                (a == 172 && b in 16..31) ||
                (a == 169 && b == 254)
        }
        return false
    }

    /**
     * Checks connectivity/auth and creates the target directory chain if missing.
     * Returns whether an existing backup file was found on the server.
     */
    fun testConnection(config: WebDavConfig): Result<Boolean> = runCatching {
        val (dirUrls, fileUrl) = validateAndBuildFileUrl(
            config.serverUrl,
            config.remoteDir,
            DEFAULT_FILE_NAME,
            config.allowLanHttp,
        ).getOrThrow()
        val auth = Credentials.basic(config.username.trim(), config.password, Charsets.UTF_8)
        ensureDirectories(dirUrls, auth)

        val request = Request.Builder()
            .url(fileUrl)
            .header("Authorization", auth)
            .header("Depth", "0")
            .method("PROPFIND", EMPTY_BODY)
            .build()
        httpClient.newCall(request).execute().use { response ->
            when (response.code) {
                200, 204, 207 -> true
                404 -> false
                401, 403 -> error("Authentication failed (HTTP ${response.code})")
                405 -> {
                    val headReq = Request.Builder()
                        .url(fileUrl)
                        .header("Authorization", auth)
                        .head()
                        .build()
                    httpClient.newCall(headReq).execute().use { head ->
                        when (head.code) {
                            200 -> true
                            404 -> false
                            401, 403 -> error("Authentication failed (HTTP ${head.code})")
                            else -> error("HTTP ${head.code}")
                        }
                    }
                }
                else -> error("HTTP ${response.code}")
            }
        }
    }

    fun upload(config: WebDavConfig, body: String): Result<Unit> = runCatching {
        val (dirUrls, fileUrl) = validateAndBuildFileUrl(
            config.serverUrl,
            config.remoteDir,
            DEFAULT_FILE_NAME,
            config.allowLanHttp,
        ).getOrThrow()
        val auth = Credentials.basic(config.username.trim(), config.password, Charsets.UTF_8)
        ensureDirectories(dirUrls, auth)

        val request = Request.Builder()
            .url(fileUrl)
            .header("Authorization", auth)
            .put(body.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        httpClient.newCall(request).execute().use { response ->
            when (response.code) {
                200, 201, 204 -> Unit
                401, 403 -> error("Authentication failed (HTTP ${response.code})")
                else -> error("Upload failed (HTTP ${response.code})")
            }
        }
    }

    fun download(config: WebDavConfig): Result<String> = runCatching {
        val (_, fileUrl) = validateAndBuildFileUrl(
            config.serverUrl,
            config.remoteDir,
            DEFAULT_FILE_NAME,
            config.allowLanHttp,
        ).getOrThrow()
        val auth = Credentials.basic(config.username.trim(), config.password, Charsets.UTF_8)

        val request = Request.Builder()
            .url(fileUrl)
            .header("Authorization", auth)
            .get()
            .build()
        httpClient.newCall(request).execute().use { response ->
            when (response.code) {
                200 -> response.body?.string() ?: error("Empty response body")
                404 -> error("No backup file found on WebDAV server")
                401, 403 -> error("Authentication failed (HTTP ${response.code})")
                else -> error("Download failed (HTTP ${response.code})")
            }
        }
    }

    private fun ensureDirectories(dirUrls: List<HttpUrl>, auth: String) {
        dirUrls.forEach { dirUrl ->
            val propRequest = Request.Builder()
                .url(dirUrl)
                .header("Authorization", auth)
                .header("Depth", "0")
                .method("PROPFIND", EMPTY_BODY)
                .build()
            val status = httpClient.newCall(propRequest).execute().use { it.code }
            if (status == 401 || status == 403) error("Authentication failed (HTTP $status)")
            if (status == 200 || status == 207) return@forEach
            if (status == 404 || status == 409) {
                val mkcol = Request.Builder()
                    .url(dirUrl)
                    .header("Authorization", auth)
                    .method("MKCOL", EMPTY_BODY)
                    .build()
                httpClient.newCall(mkcol).execute().use { resp ->
                    when (resp.code) {
                        200, 201, 204, 301, 302, 405 -> Unit
                        401, 403 -> error("Authentication failed (HTTP ${resp.code})")
                        else -> error("Failed to create remote directory (HTTP ${resp.code})")
                    }
                }
            }
        }
    }
}
