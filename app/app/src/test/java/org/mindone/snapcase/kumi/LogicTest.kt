// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.kumi

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mindone.snapcase.transport.CaseKind

class LogicTest {
    @Test
    fun versionsParseFromTagsAndCompare() {
        assertEquals(KumiVersion(0, 2, 10), KumiVersion.parse("v0.2.10"))
        assertEquals(KumiVersion(1, 0, 0), KumiVersion.parse("1.0.0-rc1"))
        assertNull(KumiVersion.parse("latest"))
        assertTrue(KumiVersion(0, 10, 0) > KumiVersion(0, 9, 9))
    }

    @Test
    fun releasesKeepOnlySignedPackageAssetsNewestFirst() {
        val json = """
            [
              {"tag_name":"v0.1.0","name":"First","body":"notes","draft":false,"prerelease":false,"published_at":"2026-11-01T00:00:00Z",
               "assets":[{"name":"kumi-0.1.0.kumi","size":80000,"browser_download_url":"https://github.com/o/kumi/releases/download/v0.1.0/kumi-0.1.0.kumi"},
                         {"name":"kumi-0.1.0.elf","size":80000,"browser_download_url":"https://github.com/x.elf"}]},
              {"tag_name":"v0.3.0","name":"","body":"","draft":true,"prerelease":false,"published_at":"2026-11-03T00:00:00Z",
               "assets":[{"name":"kumi-0.3.0.kumi","size":1,"browser_download_url":"https://github.com/x.kumi"}]},
              {"tag_name":"v0.2.0-beta","name":"Beta","body":"","draft":false,"prerelease":true,"published_at":"2026-11-02T00:00:00Z",
               "assets":[{"name":"kumi-0.2.0.kumi","size":81000,"browser_download_url":"https://github.com/o/kumi/b.kumi"},
                         {"name":"huge.kumi","size":99999999,"browser_download_url":"https://github.com/o/kumi/h.kumi"},
                         {"name":"plain.kumi","size":10,"browser_download_url":"http://example.com/p.kumi"}]}
            ]
        """.trimIndent()
        val stable = ReleaseAsset.parseReleases(json, includePrereleases = false)
        assertEquals(listOf("kumi-0.1.0.kumi"), stable.map { it.asset })
        val all = ReleaseAsset.parseReleases(json, includePrereleases = true)
        assertEquals(listOf("kumi-0.2.0.kumi", "kumi-0.1.0.kumi"), all.map { it.asset })
        assertTrue(all[0].prerelease)
        assertEquals("First", all[1].title)
    }

    @Test
    fun theStockSectionHidesOnceKumiIsInstalledUnlessAsked() {
        assertEquals(HomeKind.STOCK, Routing.home(CaseKind.STOCK, kumiSeen = true))
        assertEquals(HomeKind.KUMI, Routing.home(CaseKind.KUMI, kumiSeen = false))
        assertEquals(HomeKind.KUMI, Routing.home(CaseKind.NONE, kumiSeen = true))
        assertEquals(HomeKind.STOCK, Routing.home(CaseKind.SERVICE, kumiSeen = false))
        assertTrue(Routing.legacyVisible(CaseKind.STOCK, kumiSeen = false, showLegacy = false))
        assertFalse(Routing.legacyVisible(CaseKind.KUMI, kumiSeen = true, showLegacy = false))
        assertTrue(Routing.legacyVisible(CaseKind.KUMI, kumiSeen = true, showLegacy = true))
        assertFalse(Routing.legacyVisible(CaseKind.NONE, kumiSeen = true, showLegacy = false))
        val v = KumiVersion(0, 1, 0)
        assertTrue(Routing.offerInstall(CaseKind.STOCK, v, dismissed = null))
        assertFalse(Routing.offerInstall(CaseKind.STOCK, v, dismissed = "0.1.0"))
        assertTrue(Routing.offerInstall(CaseKind.STOCK, KumiVersion(0, 2, 0), dismissed = "0.1.0"))
        assertFalse(Routing.offerInstall(CaseKind.KUMI, v, dismissed = null))
        assertFalse(Routing.offerInstall(CaseKind.STOCK, null, dismissed = null))
    }

    @Test
    fun theNewestVerifiedPackageIsOfferedAsAnUpdateOnlyWhenNewer() {
        fun pkg(v: String, source: FirmwareSource, generation: Long = 1) =
            FirmwarePackage(source, "$v.kumi", PackageInfo(KumiVersion.parse(v)!!, generation, v, 1, 1, "00"), File("$v.kumi"))
        val packages = listOf(pkg("0.1.0", FirmwareSource.BUNDLED), pkg("0.2.0", FirmwareSource.RELEASE), pkg("0.2.0", FirmwareSource.BUNDLED))
        assertEquals(FirmwareSource.RELEASE, FirmwareCatalog.newest(packages)?.source)
        assertEquals(KumiVersion(0, 2, 0), FirmwareCatalog.updateFor(KumiVersion(0, 1, 0), packages)?.version)
        assertNull(FirmwareCatalog.updateFor(KumiVersion(0, 2, 0), packages))
        assertEquals(KumiVersion(0, 2, 0), FirmwareCatalog.updateFor(null, packages)?.version)
        val remote = listOf(
            ReleaseAsset("v0.3.0", "0.3.0", "", false, "2026-11-26T00:00:00Z", "kumi-0.3.0.kumi", "https://github.com/o/kumi/0.3.0.kumi", 80_000),
            ReleaseAsset("v0.2.0", "0.2.0", "", false, "2026-11-25T00:00:00Z", "kumi-0.2.0.kumi", "https://github.com/o/kumi/0.2.0.kumi", 80_000),
        )
        assertEquals(KumiVersion(0, 3, 0), FirmwareCatalog.releaseUpdateFor(KumiVersion(0, 2, 0), remote)?.version)
        assertNull(FirmwareCatalog.releaseUpdateFor(KumiVersion(0, 3, 0), remote))
        assertEquals(KumiVersion(0, 3, 0), FirmwareCatalog.latestFirmwareUpdateVersion(KumiVersion(0, 2, 0), packages, remote))
        assertNull(FirmwareCatalog.latestFirmwareUpdateVersion(KumiVersion(0, 3, 0), packages, remote))
    }

    @Test
    fun keyActionsReadNaturally() {
        assertEquals("Ctrl+Shift+C", HidUsages.describe(KeyAction.KeyWithModifiers(0x06, 0x03)))
        assertEquals("Caps Lock", HidUsages.key(0x39))
        assertEquals("Esc", HidUsages.describe(KeyAction.Key(0x29)))
        assertEquals("Play/Pause", HidUsages.describe(KeyAction.Consumer(0xCD)))
        assertEquals("Hold layer 2", HidUsages.describe(KeyAction.LayerHold(1)))
        assertEquals("F12", HidUsages.key(0x45))
    }

    @Test
    fun storedBackupsRoundTrip() {
        val backup = StoredBackup("/data/x.bin", "ab".repeat(32), "Head", 1_700_000_000_000, caseSerial = "CASE-A")
        assertEquals(backup, StoredBackup.parse(backup.serialize()))
        assertNull(StoredBackup.parse("{broken"))
        val other = StoredBackup("/data/y.bin", "cd".repeat(32), "Head", 1_700_000_000_001, caseSerial = "CASE-B")
        val list = listOf(backup, other)
        assertEquals(list, StoredBackup.parseList(StoredBackup.serializeList(list)))
        assertEquals(backup, StoredBackup.selectForCase(list, "CASE-A"))
        assertEquals(other, StoredBackup.selectForCase(list, "CASE-B"))
        assertNull(StoredBackup.selectForCase(list, "CASE-C"))
        assertNull(StoredBackup.selectForCase(list, null))
        assertEquals(backup, StoredBackup.selectForCase(listOf(backup), null))
    }

    @Test
    fun appReleasesParseSignedApksAndDetectUpdates() {
        val json = """
            [
              {"tag_name":"v1.2.0","name":"Release 1.2","body":"- Better EQ\n- Faster updates","draft":false,"prerelease":false,"published_at":"2026-11-25T00:00:00Z",
               "assets":[{"name":"snap-case-1.2.0.apk","size":12000000,"browser_download_url":"https://github.com/o/kumi/releases/download/v1.2.0/snap-case-1.2.0.apk"},
                         {"name":"snap-case-1.2.0-unsigned.apk","size":12000000,"browser_download_url":"https://github.com/o/kumi/releases/download/v1.2.0/snap-case-1.2.0-unsigned.apk"}]},
              {"tag_name":"v1.2.0-rc1","name":"RC1","body":"rc","draft":false,"prerelease":true,"published_at":"2026-11-24T00:00:00Z",
               "assets":[{"name":"snap-case-1.2.0-rc1.apk","size":11500000,"browser_download_url":"https://github.com/o/kumi/releases/download/v1.2.0-rc1/snap-case-1.2.0-rc1.apk"}]}
            ]
        """.trimIndent()
        val all = AppReleaseAsset.parseReleases(json, includePrereleases = true)
        assertEquals(listOf("snap-case-1.2.0.apk", "snap-case-1.2.0-rc1.apk"), all.map { it.asset })
        assertEquals("snap-case-1.2.0.apk", FirmwareCatalog.appUpdateFor("1.0.0", all)?.asset)
        assertEquals("snap-case-1.2.0.apk", FirmwareCatalog.appUpdateFor("1.2.0-rc1", all)?.asset)
        assertNull(FirmwareCatalog.appUpdateFor("1.2.0", all))
    }

    @Test
    fun devChannelOrdersAndUpgradesAcrossReleaseCandidatesToStable() {
        assertTrue(ReleaseVersion.parse("1.0.1")!! < ReleaseVersion.parse("1.1.0-rc1")!!)
        assertTrue(ReleaseVersion.parse("1.1.0-rc1")!! < ReleaseVersion.parse("1.1.0-rc2")!!)
        assertTrue(ReleaseVersion.parse("1.1.0-rc2")!! < ReleaseVersion.parse("1.1.0-rc10")!!)
        assertTrue(ReleaseVersion.parse("1.1.0-rc10")!! < ReleaseVersion.parse("1.1.0")!!)

        val json = """
            [
              {"tag_name":"v1.1.0-rc2","name":"Kumi 1.1.0-rc2","body":"rc2","draft":false,"prerelease":true,"published_at":"2026-11-27T02:00:00Z",
               "assets":[{"name":"kumi-1.1.0-rc2.kumi","size":82000,"browser_download_url":"https://github.com/iasnezhkov/kumi/releases/download/v1.1.0-rc2/kumi-1.1.0-rc2.kumi"},
                         {"name":"kumi-app-1.1.0-rc2.apk","size":19000000,"browser_download_url":"https://github.com/iasnezhkov/kumi/releases/download/v1.1.0-rc2/kumi-app-1.1.0-rc2.apk"}]},
              {"tag_name":"v1.1.0-rc1","name":"Kumi 1.1.0-rc1","body":"rc1","draft":false,"prerelease":true,"published_at":"2026-11-27T01:00:00Z",
               "assets":[{"name":"kumi-1.1.0-rc1.kumi","size":81000,"browser_download_url":"https://github.com/iasnezhkov/kumi/releases/download/v1.1.0-rc1/kumi-1.1.0-rc1.kumi"},
                         {"name":"kumi-app-1.1.0-rc1.apk","size":18900000,"browser_download_url":"https://github.com/iasnezhkov/kumi/releases/download/v1.1.0-rc1/kumi-app-1.1.0-rc1.apk"}]},
              {"tag_name":"v1.0.1","name":"Kumi 1.0.1","body":"stable","draft":false,"prerelease":false,"published_at":"2026-11-26T12:00:00Z",
               "assets":[{"name":"kumi-1.0.1.kumi","size":80000,"browser_download_url":"https://github.com/iasnezhkov/kumi/releases/download/v1.0.1/kumi-1.0.1.kumi"},
                         {"name":"kumi-app-1.0.1.apk","size":18000000,"browser_download_url":"https://github.com/iasnezhkov/kumi/releases/download/v1.0.1/kumi-app-1.0.1.apk"}]}
            ]
        """.trimIndent()

        val stableApps = AppReleaseAsset.parseReleases(json, includePrereleases = false)
        assertEquals(listOf("1.0.1"), stableApps.map { it.displayVersion })
        assertNull(FirmwareCatalog.appUpdateFor("1.0.1", stableApps))

        val devApps = AppReleaseAsset.parseReleases(json, includePrereleases = true)
        assertEquals(listOf("1.1.0-rc2", "1.1.0-rc1", "1.0.1"), devApps.map { it.displayVersion })
        assertEquals("1.1.0-rc2", FirmwareCatalog.appUpdateFor("1.0.1", devApps)?.displayVersion)
        assertEquals("1.1.0-rc2", FirmwareCatalog.appUpdateFor("1.1.0-rc1", devApps)?.displayVersion)
        assertNull(FirmwareCatalog.appUpdateFor("1.1.0-rc2", devApps))
        assertNull(FirmwareCatalog.appUpdateFor("1.1.0", devApps))

        val rc1Pkg = FirmwarePackage(FirmwareSource.RELEASE, "kumi-1.1.0-rc1.kumi", PackageInfo(KumiVersion(1, 1, 0), 100100001, "1.1.0-rc1-aaa1111", 1, 1, "01"), File("rc1.kumi"))
        val rc2Pkg = FirmwarePackage(FirmwareSource.RELEASE, "kumi-1.1.0-rc2.kumi", PackageInfo(KumiVersion(1, 1, 0), 100100002, "1.1.0-rc2-bbb2222", 1, 1, "02"), File("rc2.kumi"))
        val finalPkg = FirmwarePackage(FirmwareSource.RELEASE, "kumi-1.1.0.kumi", PackageInfo(KumiVersion(1, 1, 0), 100100099, "1.1.0-ccc3333", 1, 1, "03"), File("final.kumi"))
        assertEquals("1.1.0-rc1", rc1Pkg.displayVersion)
        assertEquals("1.1.0", finalPkg.displayVersion)
        assertTrue(FirmwareCatalog.isPackageNewerThan(rc2Pkg, KumiVersion(1, 1, 0), "1.1.0-rc1-aaa1111"))
        assertTrue(FirmwareCatalog.isPackageNewerThan(rc2Pkg, KumiVersion(1, 1, 0), "slot"))
        assertFalse(FirmwareCatalog.isPackageNewerThan(finalPkg, KumiVersion(1, 1, 0), "slot"))
        assertTrue(FirmwareCatalog.isPackageNewerThan(finalPkg, KumiVersion(1, 1, 0), "1.1.0-rc2-bbb2222"))
        assertFalse(FirmwareCatalog.isPackageNewerThan(rc2Pkg, KumiVersion(1, 1, 0), "1.1.0-ccc3333"))
        assertFalse(FirmwareCatalog.isPackageNewerThan(rc1Pkg, KumiVersion(1, 1, 0), "1.1.0-rc1-aaa1111"))

        val devFw = ReleaseAsset.parseReleases(json, includePrereleases = true)
        assertEquals("1.1.0-rc2", FirmwareCatalog.releaseUpdateFor(KumiVersion(1, 1, 0), devFw, "slot")?.displayVersion)
        assertEquals("1.1.0-rc2", FirmwareCatalog.releaseUpdateFor(KumiVersion(1, 1, 0), devFw, "1.1.0-rc1-aaa1111")?.displayVersion)
        assertNull(FirmwareCatalog.releaseUpdateFor(KumiVersion(1, 1, 0), devFw, "1.1.0-rc2-bbb2222"))
        assertNull(FirmwareCatalog.releaseUpdateFor(KumiVersion(1, 1, 0), devFw, "1.1.0-ccc3333"))
    }

    @Test
    fun combinedReleaseParsesDistinctFirmwareAndAppAssetVersions() {
        assertEquals(KumiVersion(0, 1, 28), KumiVersion.extractFromFilename("kumi-0.1.28.kumi"))
        assertEquals(KumiVersion(0, 2, 1), KumiVersion.extractFromFilename("kumi-app-0.2.1-release.apk"))
        assertNull(KumiVersion.extractFromFilename("kumi-latest.apk"))
        val json = """
            [
              {"tag_name":"v0.1.28","name":"Kumi 0.1.28 + App 0.2.1","body":"Combined release","draft":false,"prerelease":false,"published_at":"2026-11-25T12:00:00Z",
               "assets":[{"name":"kumi-0.1.28.kumi","size":120000,"browser_download_url":"https://github.com/iasnezhkov/kumi/releases/download/v0.1.28/kumi-0.1.28.kumi"},
                         {"name":"kumi-app-0.2.1-release.apk","size":18000000,"browser_download_url":"https://github.com/iasnezhkov/kumi/releases/download/v0.1.28/kumi-app-0.2.1-release.apk"}]}
            ]
        """.trimIndent()
        val fw = ReleaseAsset.parseReleases(json, includePrereleases = false)
        val app = AppReleaseAsset.parseReleases(json, includePrereleases = false)
        assertEquals(listOf(KumiVersion(0, 1, 28)), fw.map { it.version })
        assertEquals(listOf(KumiVersion(0, 2, 1)), app.map { it.version })
        assertEquals("kumi-app-0.2.1-release.apk", FirmwareCatalog.appUpdateFor("0.2.0", app)?.asset)
        assertNull(FirmwareCatalog.appUpdateFor("0.2.1", app))
    }

    @Test
    fun builtInAndCustomEqPresetsAreValidAndRoundTrip() {
        assertEquals(8, KumiEqPresets.STANDARDS.size)
        assertEquals(8, KumiEqPresets.GENRES.size)
        assertEquals(16, KumiEqPresets.ALL.size)
        assertEquals(16, KumiEqPresets.ALL.map { it.id }.toSet().size)
        for (preset in KumiEqPresets.ALL) {
            assertTrue("preset ${preset.id} must be valid", EqProfile(0, preset.bands).valid)
        }
        val saved = listOf(
            CustomEqPreset("My IEM", EqProfile(-450, listOf(ParametricBand(BandKind.LowShelf, 105, 710, 450)))),
            CustomEqPreset("Late Night", EqProfile(-550, KumiEqPresets.ALL.first { it.id == KumiEqPresets.LATE_NIGHT }.bands)),
        )
        val encoded = CustomEqPreset.serializeList(saved)
        assertEquals(saved, CustomEqPreset.parseList(encoded))
    }

    @Test
    fun releaseAssetsParseGithubSha256DigestAndRejectMalformedDigests() {
        val validSha = "a".repeat(64)
        val json = """
            [
              {"tag_name":"v1.3.0","name":"Release 1.3","body":"notes","draft":false,"prerelease":false,"published_at":"2026-11-29T00:00:00Z",
               "assets":[
                 {"name":"kumi-1.3.0.kumi","size":80000,"digest":"sha256:$validSha","browser_download_url":"https://github.com/o/kumi/releases/download/v1.3.0/kumi-1.3.0.kumi"},
                 {"name":"kumi-app-1.3.0.apk","size":12000000,"digest":"sha256:${validSha.uppercase()}","browser_download_url":"https://github.com/o/kumi/releases/download/v1.3.0/kumi-app-1.3.0.apk"}
               ]},
              {"tag_name":"v1.2.9","name":"BadDigest","body":"","draft":false,"prerelease":false,"published_at":"2026-11-28T00:00:00Z",
               "assets":[
                 {"name":"kumi-app-1.2.9.apk","size":12000000,"digest":"md5:deadbeef","browser_download_url":"https://github.com/o/kumi/releases/download/v1.2.9/kumi-app-1.2.9.apk"}
               ]}
            ]
        """.trimIndent()
        val fw = ReleaseAsset.parseReleases(json, includePrereleases = false)
        assertEquals(validSha, fw.single().sha256)
        val apps = AppReleaseAsset.parseReleases(json, includePrereleases = false)
        assertEquals(validSha, apps[0].sha256)
        assertNull(apps[1].sha256)
    }

    @Test
    fun pairingOfferShowsOnlyForConnectedUnpairedNormalCaseAndRespectsDismissal() {
        val caps = Capabilities(
            audioOut = true,
            audioIn = false,
            dsd = true,
            parametricEq = true,
            keymap = true,
            layers = true,
            battery = false,
            persistentSettings = true,
            firmwareUpdate = true,
            developer = false,
            lab = false,
        )
        val dev = DeviceInfo(1, KumiVersion(1, 2, 0), "1.2.0", 1L, listOf(1, 2, 3), "CASE-1".map { it.code }, false, caps)
        val unpaired = AuthStatus(sessionPaired = false, pairedSlot = null, hosts = emptyList())
        val paired = AuthStatus(sessionPaired = true, pairedSlot = 0, hosts = emptyList())
        val base = KumiState(connected = true, device = dev, authStatus = unpaired)

        assertTrue(Routing.canOfferPairing(base))
        assertTrue(Routing.offerPairing(base, dismissedKey = null))
        assertFalse(Routing.offerPairing(base, dismissedKey = "CASE-1"))
        assertTrue(Routing.offerPairing(base, dismissedKey = "CASE-2"))

        assertFalse(Routing.canOfferPairing(base.copy(connected = false)))
        assertFalse(Routing.canOfferPairing(base.copy(authStatus = null)))
        assertFalse(Routing.canOfferPairing(base.copy(authStatus = paired)))
        assertFalse(
            Routing.canOfferPairing(
                base.copy(
                    diagnostics = Diagnostics(
                        bootCount = 1L,
                        safeMode = true,
                        stage = 0,
                        uptimeMs = 1_000L,
                        droppedEvents = 0L,
                        watchdogArmed = true,
                        lastCrash = null,
                    ),
                ),
            ),
        )
        val ramCaps = caps.copy(firmwareUpdate = false, persistentSettings = false)
        assertFalse(Routing.canOfferPairing(base.copy(device = dev.copy(capabilities = ramCaps), slots = null)))
    }

    @Test
    fun pairingSlotsFullAndOfferGateRespectMaxPairedHosts() {
        val caps = Capabilities(
            audioOut = true,
            audioIn = false,
            dsd = true,
            parametricEq = true,
            keymap = true,
            layers = true,
            battery = false,
            persistentSettings = true,
            firmwareUpdate = true,
            developer = false,
            lab = false,
        )
        val dev = DeviceInfo(1, KumiVersion(1, 2, 0), "1.2.0", 1L, listOf(1, 2, 3), "CASE-1".map { it.code }, false, caps)
        val threeHosts = (0 until KumiLimits.MAX_PAIRED_HOSTS - 1).map {
            PairedHostInfo(slot = it, fingerprint = listOf(it), label = "Phone $it")
        }
        val fourHosts = (0 until KumiLimits.MAX_PAIRED_HOSTS).map {
            PairedHostInfo(slot = it, fingerprint = listOf(it), label = "Phone $it")
        }

        val emptyUnpaired = AuthStatus(sessionPaired = false, pairedSlot = null, hosts = emptyList())
        val threeUnpaired = AuthStatus(sessionPaired = false, pairedSlot = null, hosts = threeHosts)
        val fullUnpaired = AuthStatus(sessionPaired = false, pairedSlot = null, hosts = fourHosts)
        val fullPaired = AuthStatus(sessionPaired = true, pairedSlot = 0, hosts = fourHosts)

        assertFalse(Routing.pairingSlotsFull(emptyUnpaired))
        assertFalse(Routing.pairingSlotsFull(threeUnpaired))
        assertTrue(Routing.pairingSlotsFull(fullUnpaired))
        assertFalse(Routing.pairingSlotsFull(fullPaired))

        val base = KumiState(connected = true, device = dev, authStatus = threeUnpaired)
        assertTrue(Routing.canOfferPairing(base))
        assertFalse(Routing.canOfferPairing(base.copy(authStatus = fullUnpaired)))
        assertFalse(Routing.offerPairing(base.copy(authStatus = fullUnpaired), dismissedKey = null))
    }
}
