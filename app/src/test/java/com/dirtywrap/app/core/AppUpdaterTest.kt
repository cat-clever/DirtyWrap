package com.dirtywrap.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {

    private val sampleApkUrl =
        "https://github.com/cat-clever/DirtyWrap/releases/download/v1.0.4/DirtyWrap-release.apk"

    @Test
    fun buildAcceleratedUrl_directByDefault() {
        assertEquals(sampleApkUrl, AppUpdater.buildAcceleratedUrl(sampleApkUrl, ""))
        assertEquals(sampleApkUrl, AppUpdater.buildAcceleratedUrl(sampleApkUrl, "   "))
    }

    @Test
    fun buildAcceleratedUrl_presetsAndCustomPrefix() {
        assertEquals(
            "https://gh-proxy.com/$sampleApkUrl",
            AppUpdater.buildAcceleratedUrl(sampleApkUrl, "https://gh-proxy.com"),
        )
        assertEquals(
            "https://gh-proxy.com/$sampleApkUrl",
            AppUpdater.buildAcceleratedUrl(sampleApkUrl, "https://gh-proxy.com/"),
        )
        assertEquals(
            "https://gh.dpik.top/$sampleApkUrl",
            AppUpdater.buildAcceleratedUrl(sampleApkUrl, "https://gh.dpik.top"),
        )
        assertEquals(
            "https://gh.dpik.top/$sampleApkUrl",
            AppUpdater.buildAcceleratedUrl(sampleApkUrl, "gh.dpik.top"),
        )
    }

    @Test
    fun buildAcceleratedUrl_handlesFullExampleUrlAndTemplate() {
        val pastedFullExample = "https://gh.dpik.top/$sampleApkUrl"
        assertEquals("https://gh.dpik.top/", AppUpdater.normalizeProxyPrefix(pastedFullExample))
        assertEquals(pastedFullExample, AppUpdater.buildAcceleratedUrl(sampleApkUrl, pastedFullExample))

        assertEquals(
            "https://mirror.example.com/dl?u=$sampleApkUrl",
            AppUpdater.buildAcceleratedUrl(sampleApkUrl, "https://mirror.example.com/dl?u={url}"),
        )
    }

    @Test
    fun compareVersions_semanticOrdering() {
        assertTrue(AppUpdater.compareVersions("v1.0.5", "1.0.4") > 0)
        assertTrue(AppUpdater.compareVersions("1.0.10", "1.0.4") > 0)
        assertTrue(AppUpdater.compareVersions("2.0", "1.9.9") > 0)
        assertEquals(0, AppUpdater.compareVersions("v1.0.4", "1.0.4"))
        assertEquals(0, AppUpdater.compareVersions("1.1.0", "1.1"))
        assertTrue(AppUpdater.compareVersions("1.0.3", "1.0.4") < 0)
        assertTrue(AppUpdater.compareVersions("1.0.5", "1.0.5-beta.1") > 0)
        assertTrue(AppUpdater.compareVersions("1.0.5-beta.2", "1.0.5-beta.1") > 0)
    }

    @Test
    fun parseReleaseJson_extractsPreferredApkAsset() {
        val json = """
            {
              "tag_name": "v1.0.5",
              "name": "DirtyWrap v1.0.5",
              "body": "Add KSU module manager and updater",
              "html_url": "https://github.com/cat-clever/DirtyWrap/releases/tag/v1.0.5",
              "published_at": "2026-12-28T00:00:00Z",
              "assets": [
                {
                  "name": "other.apk",
                  "browser_download_url": "https://github.com/cat-clever/DirtyWrap/releases/download/v1.0.5/other.apk",
                  "size": 100
                },
                {
                  "name": "DirtyWrap-release.apk",
                  "browser_download_url": "https://github.com/cat-clever/DirtyWrap/releases/download/v1.0.5/DirtyWrap-release.apk",
                  "size": 12345678
                }
              ]
            }
        """.trimIndent()
        val info = AppUpdater.parseReleaseJson(json)
        assertNotNull(info)
        info!!
        assertEquals("v1.0.5", info.tagName)
        assertEquals("1.0.5", info.versionName)
        assertEquals("DirtyWrap-release.apk", info.assetName)
        assertEquals(12345678L, info.assetSize)
        assertEquals(
            "https://github.com/cat-clever/DirtyWrap/releases/download/v1.0.5/DirtyWrap-release.apk",
            info.downloadUrl,
        )
    }

    @Test
    fun parseReleaseJson_invalidReturnsNull() {
        assertNull(AppUpdater.parseReleaseJson("<html>404</html>"))
        assertNull(AppUpdater.parseReleaseJson("{}"))
    }
}
