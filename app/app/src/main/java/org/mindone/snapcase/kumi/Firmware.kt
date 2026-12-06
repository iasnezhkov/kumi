// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.kumi

import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject

enum class FirmwareSource { BUNDLED, RELEASE, DEMO }

data class ReleaseVersion(val core: KumiVersion, val prerelease: String? = null) : Comparable<ReleaseVersion> {
    val isPrerelease: Boolean get() = !prerelease.isNullOrBlank()

    override fun toString(): String = if (isPrerelease) "$core-$prerelease" else core.toString()

    override fun compareTo(other: ReleaseVersion): Int {
        val coreCmp = core.compareTo(other.core)
        if (coreCmp != 0) return coreCmp
        val a = prerelease?.takeIf { it.isNotBlank() }
        val b = other.prerelease?.takeIf { it.isNotBlank() }
        if (a == null && b == null) return 0
        if (a == null) return 1
        if (b == null) return -1
        val ta = tokenize(a)
        val tb = tokenize(b)
        val n = minOf(ta.size, tb.size)
        for (i in 0 until n) {
            val sa = ta[i]
            val sb = tb[i]
            val ia = sa.toIntOrNull()
            val ib = sb.toIntOrNull()
            val cmp = when {
                ia != null && ib != null -> ia.compareTo(ib)
                ia != null -> -1
                ib != null -> 1
                else -> sa.lowercase().compareTo(sb.lowercase())
            }
            if (cmp != 0) return cmp
        }
        return ta.size.compareTo(tb.size)
    }

    companion object {
        private val FULL = Regex("""^v?(\d{1,3})\.(\d{1,3})\.(\d{1,3})(?:-([0-9A-Za-z._-]+))?(?:\+.*)?$""")
        private val SHA_TAIL = Regex("""-[0-9a-fA-F]{7,40}$""")
        private val PRE_FROM_NAME = Regex("""-(\d{1,3}\.\d{1,3}\.\d{1,3})-((?:rc|alpha|beta|dev|pre)[0-9A-Za-z._-]*)""", RegexOption.IGNORE_CASE)
        private val TOKEN = Regex("""[0-9]+|[A-Za-z]+""")

        private fun tokenize(label: String): List<String> = TOKEN.findAll(label).map { it.value }.toList()

        fun parse(text: String): ReleaseVersion? {
            val match = FULL.matchEntire(text.trim()) ?: return null
            val core = KumiVersion(match.groupValues[1].toInt(), match.groupValues[2].toInt(), match.groupValues[3].toInt())
            val pre = match.groupValues[4].takeIf { it.isNotBlank() && !it.equals("release", ignoreCase = true) }
            return ReleaseVersion(core, pre)
        }

        fun fromBuild(version: KumiVersion, build: String?, filename: String? = null): ReleaseVersion {
            val cleanBuild = build?.trim()?.replace(SHA_TAIL, "")
            val parsedBuild = cleanBuild?.let { parse(it) }
            if (parsedBuild != null && parsedBuild.core == version) return parsedBuild
            val fromName = filename?.substringBeforeLast('.')?.let { base ->
                PRE_FROM_NAME.find(base)?.let { m ->
                    val parsedCore = KumiVersion.parse(m.groupValues[1])
                    if (parsedCore == version) ReleaseVersion(version, m.groupValues[2]) else null
                }
            }
            return fromName ?: ReleaseVersion(version, null)
        }

        fun fromRelease(core: KumiVersion?, tag: String, asset: String, prerelease: Boolean): ReleaseVersion? {
            val v = core ?: return null
            if (!prerelease) return ReleaseVersion(v, null)
            val fromTag = tag.trim().removePrefix("app-").substringAfter('-', "").takeIf { it.isNotBlank() && tag.contains('-') }
            val fromAsset = asset.substringBeforeLast('.').let { base ->
                PRE_FROM_NAME.find(base)?.groupValues?.getOrNull(2)
            }
            return ReleaseVersion(v, fromTag ?: fromAsset ?: "pre")
        }
    }
}

data class FirmwarePackage(
    val source: FirmwareSource,
    val name: String,
    val info: PackageInfo,
    val file: File,
    val notes: String? = null,
) {
    val version: KumiVersion get() = info.version
    val releaseVersion: ReleaseVersion get() = ReleaseVersion.fromBuild(info.version, info.build, name)
    val displayVersion: String get() = releaseVersion.toString()
    fun bytes(): ByteArray = file.readBytes()
}

data class ReleaseAsset(
    val tag: String,
    val title: String,
    val notes: String,
    val prerelease: Boolean,
    val published: String,
    val asset: String,
    val url: String,
    val size: Long,
    val htmlUrl: String = "",
    val sha256: String? = null,
) {
    val version: KumiVersion? get() = KumiVersion.extractFromFilename(asset) ?: KumiVersion.parse(tag)
    val releaseVersion: ReleaseVersion? get() = ReleaseVersion.fromRelease(version, tag, asset, prerelease)
    val displayVersion: String get() = releaseVersion?.toString() ?: tag.removePrefix("v")

    companion object {
        const val EXTENSION = "kumi"
        const val MAX_SIZE = 2L * 1024 * 1024

        fun parseReleases(json: String, includePrereleases: Boolean): List<ReleaseAsset> {
            val releases = JSONArray(json)
            val out = mutableListOf<ReleaseAsset>()
            for (release in releases.objects()) {
                if (release.optBoolean("draft")) continue
                val prerelease = release.optBoolean("prerelease")
                if (prerelease && !includePrereleases) continue
                val assets = release.optJSONArray("assets") ?: continue
                for (asset in assets.objects()) {
                    val name = asset.optString("name")
                    val size = asset.optLong("size")
                    if (!name.endsWith(".$EXTENSION") || size <= 0 || size > MAX_SIZE) continue
                    out += ReleaseAsset(
                        tag = release.optString("tag_name"),
                        title = release.optString("name").ifBlank { release.optString("tag_name") },
                        notes = release.optString("body"),
                        prerelease = prerelease,
                        published = release.optString("published_at"),
                        asset = name,
                        url = asset.optString("browser_download_url"),
                        size = size,
                        htmlUrl = release.optString("html_url").takeIf { ReleaseHosts.webUrl(it) }.orEmpty(),
                        sha256 = asset.optString("digest").removePrefix("sha256:").takeIf { Regex("^[0-9a-fA-F]{64}$").matches(it) }?.lowercase(),
                    )
                }
            }
            return out.filter { ReleaseHosts.download(it.url) }
                .sortedWith(compareByDescending<ReleaseAsset> { it.releaseVersion }.thenByDescending { it.published })
        }
    }
}

data class AppReleaseAsset(
    val tag: String,
    val title: String,
    val notes: String,
    val prerelease: Boolean,
    val published: String,
    val asset: String,
    val url: String,
    val size: Long,
    val htmlUrl: String = "",
    val sha256: String? = null,
) {
    val version: KumiVersion?
        get() = KumiVersion.extractFromFilename(asset)
            ?: KumiVersion.parse(tag)
            ?: KumiVersion.parse(tag.removePrefix("app-"))
    val releaseVersion: ReleaseVersion? get() = ReleaseVersion.fromRelease(version, tag, asset, prerelease)
    val displayVersion: String get() = releaseVersion?.toString() ?: tag.removePrefix("v")

    companion object {
        const val EXTENSION = "apk"
        const val MAX_SIZE = 128L * 1024 * 1024

        fun parseReleases(json: String, includePrereleases: Boolean): List<AppReleaseAsset> {
            val releases = JSONArray(json)
            val out = mutableListOf<AppReleaseAsset>()
            for (release in releases.objects()) {
                if (release.optBoolean("draft")) continue
                val prerelease = release.optBoolean("prerelease")
                if (prerelease && !includePrereleases) continue
                val assets = release.optJSONArray("assets") ?: continue
                for (asset in assets.objects()) {
                    val name = asset.optString("name")
                    val size = asset.optLong("size")
                    if (!name.endsWith(".$EXTENSION") || name.contains("unsigned", ignoreCase = true) || size <= 0 || size > MAX_SIZE) continue
                    out += AppReleaseAsset(
                        tag = release.optString("tag_name"),
                        title = release.optString("name").ifBlank { release.optString("tag_name") },
                        notes = release.optString("body"),
                        prerelease = prerelease,
                        published = release.optString("published_at"),
                        asset = name,
                        url = asset.optString("browser_download_url"),
                        size = size,
                        htmlUrl = release.optString("html_url").takeIf { ReleaseHosts.webUrl(it) }.orEmpty(),
                        sha256 = asset.optString("digest").removePrefix("sha256:").takeIf { Regex("^[0-9a-fA-F]{64}$").matches(it) }?.lowercase(),
                    )
                }
            }
            return out.filter { ReleaseHosts.download(it.url) }
                .sortedWith(compareByDescending<AppReleaseAsset> { it.releaseVersion }.thenByDescending { it.published })
        }
    }
}

data class ReleaseFeed(
    val firmware: List<ReleaseAsset>,
    val app: List<AppReleaseAsset>,
)

class RateLimitException(val retryAfterEpochMs: Long, message: String) : IllegalStateException(message)

internal data class JsonHttpResponse(
    val code: Int,
    val body: String? = null,
    val etag: String? = null,
    val retryAfterHeader: String? = null,
    val rateLimitRemaining: String? = null,
    val rateLimitReset: String? = null,
)

class FirmwareCatalog internal constructor(
    private val bridge: KumiBridge,
    private val publicKey: String,
    private val cacheDir: File,
    private val now: () -> Long,
    private val jsonFetcher: ((URL, String?) -> JsonHttpResponse)?,
) {
    constructor(bridge: KumiBridge, publicKey: String, cacheDir: File) : this(
        bridge = bridge,
        publicKey = publicKey,
        cacheDir = cacheDir,
        now = System::currentTimeMillis,
        jsonFetcher = null,
    )
    fun verify(source: FirmwareSource, name: String, file: File, notes: String? = null): FirmwarePackage {
        val info = PackageInfo.from(Replies.parse(bridge.openPackage(file.readBytes(), publicKey)).value as org.json.JSONObject)
        return FirmwarePackage(source, name, info, file, notes)
    }

    fun bundled(names: List<String>, open: (String) -> java.io.InputStream): List<FirmwarePackage> {
        val dir = File(cacheDir, "bundled").apply { mkdirs() }
        return names.filter { it.endsWith(".${ReleaseAsset.EXTENSION}") }.mapNotNull { name ->
            runCatching {
                val target = File(dir, name)
                open("$ASSET_DIR/$name").use { input -> target.outputStream().use { input.copyTo(it) } }
                verify(FirmwareSource.BUNDLED, name, target)
            }.getOrNull()
        }
    }

    private data class FeedCacheMeta(
        val repo: String,
        val etag: String?,
        val fetchedAtMs: Long,
        val rateLimitUntilMs: Long,
    )

    private fun readMeta(metaFile: File): FeedCacheMeta? {
        if (!metaFile.isFile) return null
        return runCatching {
            val obj = JSONObject(metaFile.readText(Charsets.UTF_8))
            val repo = obj.optString("repo").takeIf { it.isNotBlank() } ?: return null
            FeedCacheMeta(
                repo = repo,
                etag = obj.optString("etag").takeIf { it.isNotBlank() },
                fetchedAtMs = obj.optLong("fetchedAtMs", 0L),
                rateLimitUntilMs = obj.optLong("rateLimitUntilMs", 0L),
            )
        }.getOrNull()
    }

    private fun writeAtomically(file: File, text: String) {
        cacheDir.mkdirs()
        val tmp = File(cacheDir, "${file.name}.tmp")
        tmp.writeText(text, Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.writeText(text, Charsets.UTF_8)
            tmp.delete()
        }
    }

    private fun writeMeta(metaFile: File, meta: FeedCacheMeta) {
        runCatching {
            val obj = JSONObject()
                .put("repo", meta.repo)
                .put("etag", meta.etag ?: JSONObject.NULL)
                .put("fetchedAtMs", meta.fetchedAtMs)
                .put("rateLimitUntilMs", meta.rateLimitUntilMs)
            writeAtomically(metaFile, obj.toString())
        }
    }

    private fun parseFeed(text: String, includePrereleases: Boolean): ReleaseFeed = ReleaseFeed(
        firmware = ReleaseAsset.parseReleases(text, includePrereleases),
        app = AppReleaseAsset.parseReleases(text, includePrereleases),
    )

    fun cachedReleaseFeed(repository: String, includePrereleases: Boolean): ReleaseFeed? {
        if (!isValidRepository(repository)) return null
        val repoKey = repository.lowercase()
        val cacheFile = File(cacheDir, CACHE_FILE)
        val meta = readMeta(File(cacheDir, META_FILE)) ?: return null
        if (!meta.repo.equals(repoKey, ignoreCase = true) || !cacheFile.isFile) return null
        return runCatching { parseFeed(cacheFile.readText(Charsets.UTF_8), includePrereleases) }.getOrNull()
    }

    fun releases(repository: String, includePrereleases: Boolean): List<ReleaseAsset> =
        releaseFeed(repository, includePrereleases).firmware

    fun releaseFeed(repository: String, includePrereleases: Boolean, force: Boolean = false): ReleaseFeed {
        require(isValidRepository(repository)) { "Repository must look like owner/name" }
        val repoKey = repository.lowercase()
        val metaFile = File(cacheDir, META_FILE)
        val cacheFile = File(cacheDir, CACHE_FILE)
        val meta = readMeta(metaFile)
        val sameRepo = meta != null && meta.repo.equals(repoKey, ignoreCase = true)
        val cachedFeed = if (sameRepo && cacheFile.isFile) {
            runCatching { parseFeed(cacheFile.readText(Charsets.UTF_8), includePrereleases) }.getOrNull().also { parsed ->
                if (parsed == null) runCatching { cacheFile.delete() }
            }
        } else {
            null
        }
        val hasCache = cachedFeed != null
        val nowMs = now()
        val ttlMs = if (force) MANUAL_COOLDOWN_MS else AUTO_CHECK_TTL_MS
        if (hasCache && meta!!.fetchedAtMs > 0L && nowMs - meta.fetchedAtMs in 0L until ttlMs) {
            return cachedFeed!!
        }
        if (!force && sameRepo && nowMs < meta!!.rateLimitUntilMs) {
            if (hasCache) return cachedFeed!!
            throw RateLimitException(meta.rateLimitUntilMs, "HTTP 403 from ${ReleaseHosts.API}")
        }
        val url = URL("https://${ReleaseHosts.API}/repos/$repository/releases?per_page=20")
        val cachedEtag = if (hasCache) meta?.etag else null
        var response = fetchJsonResponse(url, cachedEtag)
        if (response.code == 304 && !hasCache) {
            response = fetchJsonResponse(url, null)
        }
        return when (response.code) {
            304 -> {
                val updated = FeedCacheMeta(
                    repo = repoKey,
                    etag = response.etag?.takeIf { it.isNotBlank() } ?: cachedEtag,
                    fetchedAtMs = nowMs,
                    rateLimitUntilMs = 0L,
                )
                writeMeta(metaFile, updated)
                cachedFeed ?: throw IllegalStateException("Unexpected HTTP 304 without cached feed")
            }
            200 -> {
                val text = response.body ?: ""
                val parsed = parseFeed(text, includePrereleases)
                runCatching { writeAtomically(cacheFile, text) }
                writeMeta(
                    metaFile,
                    FeedCacheMeta(
                        repo = repoKey,
                        etag = response.etag?.takeIf { it.isNotBlank() },
                        fetchedAtMs = nowMs,
                        rateLimitUntilMs = 0L,
                    ),
                )
                parsed
            }
            404 -> throw NoReleasesException()
            403, 429 -> {
                val retryUntil = parseRateLimitUntil(nowMs, response)
                if (!sameRepo) {
                    runCatching { cacheFile.delete() }
                }
                writeMeta(
                    metaFile,
                    FeedCacheMeta(
                        repo = repoKey,
                        etag = if (sameRepo && hasCache) meta?.etag else null,
                        fetchedAtMs = if (sameRepo && hasCache) meta?.fetchedAtMs ?: 0L else 0L,
                        rateLimitUntilMs = retryUntil,
                    ),
                )
                if (!force && hasCache) {
                    return cachedFeed!!
                }
                throw RateLimitException(retryUntil, "HTTP ${response.code} from ${url.host}")
            }
            else -> throw IllegalStateException("HTTP ${response.code} from ${url.host}")
        }
    }

    private fun parseRateLimitUntil(nowMs: Long, response: JsonHttpResponse): Long {
        val retryAfterSec = response.retryAfterHeader?.trim()?.toLongOrNull()
        val resetEpochSec = if (response.code == 429 || response.rateLimitRemaining?.trim() == "0") {
            response.rateLimitReset?.trim()?.toLongOrNull()
        } else {
            null
        }
        val targetMs = when {
            retryAfterSec != null && retryAfterSec > 0L -> nowMs + retryAfterSec * 1000L
            resetEpochSec != null && resetEpochSec > 0L -> resetEpochSec * 1000L
            else -> nowMs + RATE_LIMIT_FALLBACK_MS
        }
        return targetMs.coerceIn(nowMs + RATE_LIMIT_MIN_MS, nowMs + RATE_LIMIT_MAX_MS)
    }

    private fun fetchJsonResponse(url: URL, etag: String?): JsonHttpResponse {
        jsonFetcher?.let { return it(url, etag) }
        var current = url
        repeat(MAX_REDIRECTS) {
            if (!ReleaseHosts.allowed(current, json = true)) {
                throw IllegalStateException("Refusing to contact ${current.protocol}://${current.host}")
            }
            val connection = current.openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.setRequestProperty("User-Agent", "kumi-app")
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            if (!etag.isNullOrBlank()) connection.setRequestProperty("If-None-Match", etag)
            try {
                return when (val code = connection.responseCode) {
                    304 -> JsonHttpResponse(code = 304, etag = connection.getHeaderField("ETag"))
                    in 300..399 -> {
                        current = URL(current, connection.getHeaderField("Location") ?: throw IllegalStateException("Redirect without location"))
                        null
                    }
                    200 -> {
                        val out = java.io.ByteArrayOutputStream()
                        connection.inputStream.use { input ->
                            val buffer = ByteArray(16 * 1024)
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                out.write(buffer, 0, n)
                                if (out.size() > JSON_LIMIT) throw IllegalStateException("Response larger than $JSON_LIMIT bytes")
                            }
                        }
                        JsonHttpResponse(
                            code = 200,
                            body = out.toString(Charsets.UTF_8),
                            etag = connection.getHeaderField("ETag"),
                        )
                    }
                    else -> JsonHttpResponse(
                        code = code,
                        retryAfterHeader = connection.getHeaderField("Retry-After"),
                        rateLimitRemaining = connection.getHeaderField("X-RateLimit-Remaining"),
                        rateLimitReset = connection.getHeaderField("X-RateLimit-Reset"),
                    )
                } ?: return@repeat
            } finally {
                connection.disconnect()
            }
        }
        throw IllegalStateException("Too many redirects")
    }

    fun download(asset: ReleaseAsset): FirmwarePackage {
        val dir = File(cacheDir, "releases").apply { mkdirs() }
        val safe = asset.asset.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val target = File(dir, safe)
        val partial = File(dir, "$safe.part")
        partial.writeBytes(fetch(URL(asset.url), ReleaseAsset.MAX_SIZE.toInt(), json = false))
        try {
            verify(FirmwareSource.RELEASE, asset.asset, partial, asset.notes)
        } catch (error: Exception) {
            partial.delete()
            throw error
        }
        if (target.exists()) target.delete()
        if (!partial.renameTo(target)) throw IllegalStateException("Cannot store ${asset.asset}")
        runCatching {
            val notesFile = notesSidecar(target)
            if (asset.notes.isNotBlank()) notesFile.writeText(asset.notes) else notesFile.delete()
        }
        return verify(FirmwareSource.RELEASE, asset.asset, target, asset.notes)
    }

    fun readNotes(file: File): String? =
        notesSidecar(file).takeIf { it.isFile }?.runCatching { readText() }?.getOrNull()?.takeIf { it.isNotBlank() }

    private fun notesSidecar(file: File): File = File(file.parentFile, "${file.name}.notes.txt")

    fun downloadApp(asset: AppReleaseAsset, onProgress: (Float) -> Unit): File {
        val dir = File(cacheDir, APP_UPDATES_DIR).apply { mkdirs() }
        val safe = asset.asset.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val partial = File(dir, "$safe.${System.nanoTime()}.part")
        try {
            fetchToFile(URL(asset.url), AppReleaseAsset.MAX_SIZE, asset.size, partial, onProgress)
            val header = ByteArray(4)
            partial.inputStream().use { if (it.read(header) != 4) throw IllegalStateException("Downloaded APK is truncated") }
            if (header[0] != 0x50.toByte() || header[1] != 0x4B.toByte() || header[2] != 0x03.toByte() || header[3] != 0x04.toByte()) {
                throw IllegalStateException("Downloaded file is not a valid APK")
            }
            val actualSha = AppUpdateInstaller.sha256Hex(partial)
            if (!asset.sha256.isNullOrBlank() && !actualSha.equals(asset.sha256, ignoreCase = true)) {
                throw IllegalStateException("Downloaded APK SHA-256 mismatch")
            }
            val stem = safe.removeSuffix(".${AppReleaseAsset.EXTENSION}")
            val target = File(dir, "$stem-${actualSha.take(12)}.${AppReleaseAsset.EXTENSION}")
            if (target.exists()) {
                target.setWritable(true)
                target.delete()
            }
            if (!partial.renameTo(target)) throw IllegalStateException("Cannot store ${asset.asset}")
            target.setReadOnly()
            dir.listFiles()?.forEach { stale ->
                if (stale.canonicalFile != target.canonicalFile && (stale.name.endsWith(".apk") || stale.name.endsWith(".part"))) {
                    stale.setWritable(true)
                    stale.delete()
                }
            }
            return target
        } catch (error: Exception) {
            partial.delete()
            throw error
        }
    }

    private fun fetch(url: URL, limit: Int, json: Boolean): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        openStream(url, json) { input, _ ->
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                if (out.size() > limit) throw IllegalStateException("Response larger than $limit bytes")
            }
        }
        return out.toByteArray()
    }

    private fun fetchToFile(url: URL, limit: Long, expectedSize: Long, target: File, onProgress: (Float) -> Unit) {
        openStream(url, json = false) { input, contentLength ->
            val total = if (contentLength > 0L) contentLength else expectedSize
            var written = 0L
            FileOutputStream(target).use { out ->
                val buffer = ByteArray(32 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    written += n
                    if (written > limit) throw IllegalStateException("Response larger than $limit bytes")
                    out.write(buffer, 0, n)
                    if (total > 0L) onProgress((written.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                }
            }
        }
    }

    private fun openStream(
        url: URL,
        json: Boolean,
        ifNoneMatch: String? = null,
        onEtag: (String?) -> Unit = {},
        onNotModified: () -> Unit = {},
        consume: (java.io.InputStream, Long) -> Unit,
    ) {
        var current = url
        repeat(MAX_REDIRECTS) {
            if (!ReleaseHosts.allowed(current, json)) throw IllegalStateException("Refusing to contact ${current.protocol}://${current.host}")
            val connection = current.openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.setRequestProperty("User-Agent", "kumi-app")
            if (json) {
                connection.setRequestProperty("Accept", "application/vnd.github+json")
                if (!ifNoneMatch.isNullOrBlank()) connection.setRequestProperty("If-None-Match", ifNoneMatch)
            }
            try {
                when (val code = connection.responseCode) {
                    304 -> {
                        onNotModified()
                        return
                    }
                    in 300..399 -> {
                        current = URL(current, connection.getHeaderField("Location") ?: throw IllegalStateException("Redirect without location"))
                    }
                    200 -> {
                        onEtag(connection.getHeaderField("ETag"))
                        connection.inputStream.use { input -> consume(input, connection.contentLengthLong) }
                        return
                    }
                    404 -> throw NoReleasesException()
                    else -> throw IllegalStateException("HTTP $code from ${current.host}")
                }
            } finally {
                connection.disconnect()
            }
        }
        throw IllegalStateException("Too many redirects")
    }

    companion object {
        const val ASSET_DIR = "kumi"
        const val APP_UPDATES_DIR = "app-updates"
        internal const val CACHE_FILE = "releases-cache.json"
        internal const val META_FILE = "releases-meta.json"
        internal const val AUTO_CHECK_TTL_MS = 15L * 60_000L
        internal const val MANUAL_COOLDOWN_MS = 60_000L
        private const val RATE_LIMIT_MIN_MS = 30_000L
        private const val RATE_LIMIT_FALLBACK_MS = 5L * 60_000L
        private const val RATE_LIMIT_MAX_MS = 65L * 60_000L
        private const val TIMEOUT_MS = 15_000
        private const val JSON_LIMIT = 1024 * 1024
        private const val MAX_REDIRECTS = 5
        private val REPOSITORY = Regex("""^[A-Za-z0-9-]{1,39}/[A-Za-z0-9._-]{1,100}$""")

        fun isValidRepository(repository: String): Boolean =
            REPOSITORY.matches(repository) && !repository.endsWith("/.") && !repository.endsWith("/..")

        fun newest(packages: List<FirmwarePackage>): FirmwarePackage? =
            packages.maxWithOrNull(
                compareBy<FirmwarePackage> { it.releaseVersion }
                    .thenBy { it.info.generation }
                    .thenBy { it.source != FirmwareSource.BUNDLED },
            )

        private fun isLegacySlotBuild(build: String?): Boolean {
            val trimmed = build?.trim() ?: return false
            return trimmed == "slot" || trimmed == "slot-lab"
        }

        fun isPackageNewerThan(pkg: FirmwarePackage, installed: KumiVersion?, installedBuild: String? = null): Boolean {
            if (installed == null) return true
            if (pkg.version != installed) return pkg.version > installed
            if (installedBuild.isNullOrBlank()) return false
            if (isLegacySlotBuild(installedBuild)) return pkg.releaseVersion.isPrerelease
            return pkg.releaseVersion > ReleaseVersion.fromBuild(installed, installedBuild)
        }

        fun isReleaseNewerThan(asset: ReleaseAsset, installed: KumiVersion?, installedBuild: String? = null): Boolean {
            val candidate = asset.releaseVersion ?: return false
            if (installed == null) return true
            if (candidate.core == installed && isLegacySlotBuild(installedBuild) && candidate.isPrerelease) return true
            return candidate > ReleaseVersion.fromBuild(installed, installedBuild)
        }

        fun updateFor(installed: KumiVersion?, packages: List<FirmwarePackage>, installedBuild: String? = null): FirmwarePackage? =
            newest(packages)?.takeIf { isPackageNewerThan(it, installed, installedBuild) }

        fun releaseUpdateFor(installed: KumiVersion?, releases: List<ReleaseAsset>, installedBuild: String? = null): ReleaseAsset? =
            releases.firstOrNull { asset -> isReleaseNewerThan(asset, installed, installedBuild) }

        fun latestFirmwareUpdate(
            installed: KumiVersion?,
            packages: List<FirmwarePackage>,
            releases: List<ReleaseAsset>,
            installedBuild: String? = null,
        ): ReleaseVersion? = listOfNotNull(
            updateFor(installed, packages, installedBuild)?.releaseVersion,
            releaseUpdateFor(installed, releases, installedBuild)?.releaseVersion,
        ).maxOrNull()

        fun latestFirmwareUpdateVersion(
            installed: KumiVersion?,
            packages: List<FirmwarePackage>,
            releases: List<ReleaseAsset>,
            installedBuild: String? = null,
        ): KumiVersion? = latestFirmwareUpdate(installed, packages, releases, installedBuild)?.core

        fun appUpdateFor(currentVersion: String, releases: List<AppReleaseAsset>): AppReleaseAsset? {
            val installed = ReleaseVersion.parse(currentVersion) ?: return null
            return releases.firstOrNull { asset ->
                val v = asset.releaseVersion ?: return@firstOrNull false
                v > installed
            }
        }
    }
}

class NoReleasesException : Exception("No releases published yet")

object ReleaseHosts {
    const val API = "api.github.com"
    private val DOWNLOADS = setOf("github.com", "objects.githubusercontent.com", "release-assets.githubusercontent.com")

    fun allowed(url: URL, json: Boolean): Boolean =
        url.protocol == "https" && (url.port == -1 || url.port == 443) && url.userInfo == null &&
            url.host.lowercase() in (if (json) setOf(API) else DOWNLOADS)

    fun download(url: String): Boolean = runCatching { allowed(URL(url), json = false) }.getOrDefault(false)

    fun webUrl(url: String): Boolean = runCatching {
        val parsed = URL(url)
        parsed.protocol == "https" && (parsed.port == -1 || parsed.port == 443) &&
            parsed.userInfo == null && parsed.host.equals("github.com", ignoreCase = true)
    }.getOrDefault(false)
}
