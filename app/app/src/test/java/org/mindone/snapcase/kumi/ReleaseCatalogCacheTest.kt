// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.kumi

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.mindone.snapcase.transport.CaseKind

class ReleaseCatalogCacheTest {
    private val sampleReleasesJson = """
        [
          {
            "tag_name": "v1.3.2-rc5",
            "name": "v1.3.2-rc5",
            "body": "RC notes",
            "prerelease": true,
            "published_at": "2026-12-06T00:00:00Z",
            "html_url": "https://github.com/example/kumi/releases/tag/v1.3.2-rc5",
            "assets": [
              {
                "name": "kumi-1.3.2-rc5.kumi",
                "browser_download_url": "https://github.com/example/kumi/releases/download/v1.3.2-rc5/kumi-1.3.2-rc5.kumi",
                "size": 123456
              }
            ]
          },
          {
            "tag_name": "v1.3.1",
            "name": "v1.3.1",
            "body": "Stable notes",
            "prerelease": false,
            "published_at": "2026-12-01T00:00:00Z",
            "html_url": "https://github.com/example/kumi/releases/tag/v1.3.1",
            "assets": [
              {
                "name": "kumi-1.3.1.kumi",
                "browser_download_url": "https://github.com/example/kumi/releases/download/v1.3.1/kumi-1.3.1.kumi",
                "size": 123456
              }
            ]
          }
        ]
    """.trimIndent()

    @Test
    fun autoCheckRespectsTtlAndReusesCacheAcrossPrereleaseToggle() {
        val dir = Files.createTempDirectory("kumi-cache-ttl").toFile()
        try {
            var clock = 1_000_000L
            var calls = 0
            val bridge = CaseBridge(FakePort(CaseKind.NONE))
            val catalog = FirmwareCatalog(bridge, "00".repeat(32), dir, now = { clock }) { _, _ ->
                calls++
                JsonHttpResponse(code = 200, body = sampleReleasesJson, etag = "\"etag-1\"")
            }

            val stable = catalog.releaseFeed("example/kumi", includePrereleases = false, force = false)
            assertEquals(1, calls)
            assertEquals(1, stable.firmware.size)
            assertEquals("v1.3.1", stable.firmware[0].tag)

            clock += 30_000L
            val dev = catalog.releaseFeed("example/kumi", includePrereleases = true, force = false)
            assertEquals(1, calls)
            assertEquals(2, dev.firmware.size)
            assertEquals("v1.3.2-rc5", dev.firmware[0].tag)

            val hydrated = catalog.cachedReleaseFeed("example/kumi", includePrereleases = true)
            assertNotNull(hydrated)
            assertEquals(2, hydrated!!.firmware.size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun manualCheckRespectsCooldownThenSendsIfNoneMatchAndHandles304() {
        val dir = Files.createTempDirectory("kumi-cache-304").toFile()
        try {
            var clock = 2_000_000L
            val seenEtags = mutableListOf<String?>()
            val bridge = CaseBridge(FakePort(CaseKind.NONE))
            val catalog = FirmwareCatalog(bridge, "00".repeat(32), dir, now = { clock }) { _, etag ->
                seenEtags += etag
                if (seenEtags.size == 1) {
                    JsonHttpResponse(code = 200, body = sampleReleasesJson, etag = "\"etag-v1\"")
                } else {
                    JsonHttpResponse(code = 304, etag = "\"etag-v1\"")
                }
            }

            catalog.releaseFeed("example/kumi", includePrereleases = true, force = true)
            assertEquals(listOf<String?>(null), seenEtags)

            clock += 30_000L
            catalog.releaseFeed("example/kumi", includePrereleases = true, force = true)
            assertEquals(1, seenEtags.size)

            clock += 61_000L
            val refreshed = catalog.releaseFeed("example/kumi", includePrereleases = true, force = true)
            assertEquals(listOf(null, "\"etag-v1\""), seenEtags)
            assertEquals(2, refreshed.firmware.size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun rateLimit403PersistsResetWindowAndFallsBackSilentlyOnAutoCheck() {
        val dir = Files.createTempDirectory("kumi-cache-403").toFile()
        try {
            var clock = 10_000_000L
            var calls = 0
            val bridge = CaseBridge(FakePort(CaseKind.NONE))
            val catalog = FirmwareCatalog(bridge, "00".repeat(32), dir, now = { clock }) { _, _ ->
                calls++
                if (calls == 1) {
                    JsonHttpResponse(code = 200, body = sampleReleasesJson, etag = "\"etag-1\"")
                } else {
                    JsonHttpResponse(
                        code = 403,
                        rateLimitRemaining = "0",
                        rateLimitReset = ((clock + 600_000L) / 1000L).toString(),
                    )
                }
            }

            catalog.releaseFeed("example/kumi", includePrereleases = true, force = false)
            assertEquals(1, calls)

            clock += FirmwareCatalog.AUTO_CHECK_TTL_MS + 1000L
            val fallback = catalog.releaseFeed("example/kumi", includePrereleases = true, force = false)
            assertEquals(2, calls)
            assertEquals(2, fallback.firmware.size)

            clock += 5_000L
            val stillBackedOff = catalog.releaseFeed("example/kumi", includePrereleases = false, force = false)
            assertEquals(2, calls)
            assertEquals(1, stillBackedOff.firmware.size)

            try {
                catalog.releaseFeed("example/kumi", includePrereleases = true, force = true)
                fail("expected RateLimitException on manual retry during 403")
            } catch (err: RateLimitException) {
                assertTrue(err.message!!.contains("HTTP 403"))
                assertEquals(3, calls)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun switchingRepositoryAndHitting403DoesNotServePreviousRepoCache() {
        val dir = Files.createTempDirectory("kumi-cache-cross-repo").toFile()
        try {
            var clock = 20_000_000L
            val bridge = CaseBridge(FakePort(CaseKind.NONE))
            val catalog = FirmwareCatalog(bridge, "00".repeat(32), dir, now = { clock }) { url, _ ->
                if (url.path.contains("/repoA/")) {
                    JsonHttpResponse(code = 200, body = sampleReleasesJson, etag = "\"etag-a\"")
                } else {
                    JsonHttpResponse(
                        code = 403,
                        rateLimitRemaining = "0",
                        rateLimitReset = ((clock + 600_000L) / 1000L).toString(),
                    )
                }
            }

            val a = catalog.releaseFeed("owner/repoA", includePrereleases = true, force = false)
            assertEquals(2, a.firmware.size)

            try {
                catalog.releaseFeed("owner/repoB", includePrereleases = true, force = false)
                fail("expected RateLimitException for repoB")
            } catch (_: RateLimitException) {
            }

            assertNull(catalog.cachedReleaseFeed("owner/repoB", includePrereleases = true))
            try {
                catalog.releaseFeed("owner/repoB", includePrereleases = true, force = false)
                fail("expected RateLimitException rather than stale repoA cache")
            } catch (_: RateLimitException) {
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun corruptCacheFileRecoversInsteadOfStickingOn304() {
        val dir = Files.createTempDirectory("kumi-cache-corrupt").toFile()
        try {
            var clock = 30_000_000L
            val seenEtags = mutableListOf<String?>()
            val bridge = CaseBridge(FakePort(CaseKind.NONE))
            val catalog = FirmwareCatalog(bridge, "00".repeat(32), dir, now = { clock }) { _, etag ->
                seenEtags += etag
                if (etag != null) {
                    JsonHttpResponse(code = 304, etag = etag)
                } else {
                    JsonHttpResponse(code = 200, body = sampleReleasesJson, etag = "\"etag-good\"")
                }
            }

            catalog.releaseFeed("example/kumi", includePrereleases = true, force = false)
            File(dir, "releases-cache.json").writeText("{truncated", Charsets.UTF_8)

            clock += 1_000L
            val recovered = catalog.releaseFeed("example/kumi", includePrereleases = true, force = false)
            assertEquals(listOf<String?>(null, null), seenEtags)
            assertEquals(2, recovered.firmware.size)
        } finally {
            dir.deleteRecursively()
        }
    }
}
