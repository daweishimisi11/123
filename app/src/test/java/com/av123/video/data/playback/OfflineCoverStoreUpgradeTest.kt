package com.av123.video.data.playback

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class OfflineCoverStoreUpgradeTest {

    @Test
    fun `card resolution upgrades in place to s800 and never downgrades`() {
        val dir = Files.createTempDirectory("offline-cover-upgrade").toFile()
        try {
            val cardUrl = "https://icdn.123av.me/img2/s477/16/ipzz-497/cover.jpg"
            val highResUrl = "https://icdn.123av.me/img2/s800/16/ipzz-497/cover.jpg"
            val cardBytes = "card-477-bytes".toByteArray()
            val highResBytes = "highres-800-bytes".toByteArray()

            val fetchCounts = mutableMapOf<String, Int>()
            val fetcher: (String) -> ByteArray? = { url ->
                fetchCounts[url] = (fetchCounts[url] ?: 0) + 1
                when (url) {
                    cardUrl -> cardBytes
                    highResUrl -> highResBytes
                    else -> null
                }
            }

            // 未持久化前调用 upgradeIfAlreadyCached 不应主动新增文件
            assertFalse(
                OfflineCoverStore.upgradeIfAlreadyCachedInDir(
                    dir = dir,
                    coverUrl = highResUrl,
                    codeOrId = "IPZZ-497",
                    isStandard123Cover = true,
                    byteFetcher = fetcher
                )
            )
            assertNull(OfflineCoverStore.resolveExistingCoverFile(dir, highResUrl, "IPZZ-497"))

            // 离线保存先写入卡片分辨率
            assertTrue(
                OfflineCoverStore.ensureCachedInDir(
                    dir = dir,
                    coverUrl = cardUrl,
                    codeOrId = "IPZZ-497",
                    isStandard123Cover = true,
                    byteFetcher = fetcher
                )
            )
            val savedCard = OfflineCoverStore.resolveExistingCoverFile(dir, cardUrl, "IPZZ-497")
            assertNotNull(savedCard)
            assertArrayEquals(cardBytes, savedCard!!.readBytes())
            assertNull(OfflineCoverStore.existingHighRes123CoverFileInDir(dir, highResUrl, "IPZZ-497"))

            // 详情页加载 s800 后原地升级，且按 s800/s477 均可解析到同一份文件
            assertTrue(
                OfflineCoverStore.upgradeIfAlreadyCachedInDir(
                    dir = dir,
                    coverUrl = highResUrl,
                    codeOrId = "IPZZ-497",
                    isStandard123Cover = true,
                    byteFetcher = fetcher
                )
            )
            val highResFile = OfflineCoverStore.existingHighRes123CoverFileInDir(dir, cardUrl)
            assertNotNull(highResFile)
            assertArrayEquals(highResBytes, highResFile!!.readBytes())

            // 再次传入卡片分辨率与 LTX 封面均不得降级覆盖 s800
            assertTrue(
                OfflineCoverStore.ensureCachedInDir(
                    dir = dir,
                    coverUrl = cardUrl,
                    codeOrId = "IPZZ-497",
                    isStandard123Cover = true,
                    byteFetcher = fetcher
                )
            )
            assertTrue(
                OfflineCoverStore.ensureCachedInDir(
                    dir = dir,
                    coverUrl = "https://ltx.example/ipzz-497.jpg",
                    codeOrId = "IPZZ-497",
                    isStandard123Cover = false,
                    byteFetcher = fetcher
                )
            )
            assertArrayEquals(highResBytes, highResFile.readBytes())
            assertEquals(1, fetchCounts[cardUrl])
            assertEquals(1, fetchCounts[highResUrl])
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `existingSatisfyingCoverFileInDir respects resolution and prefers 123av over ltx`() {
        val dir = Files.createTempDirectory("offline-cover-satisfy").toFile()
        try {
            val ltxUrl = "https://ltx.example/thumbnail/abp-123/cover.webp"
            val card123Url = "https://icdn.123av.me/img2/s477/16/abp-123/cover.jpg"
            val high123Url = "https://icdn.123av.me/img2/s800/16/abp-123/cover.jpg"

            // 1. 仅缓存 LTX 封面时：允许非 123av 请求复用，拒绝 123av 请求复用
            assertTrue(
                OfflineCoverStore.ensureCachedInDir(
                    dir = dir,
                    coverUrl = ltxUrl,
                    codeOrId = "ABP-123-L",
                    isStandard123Cover = false,
                    byteFetcher = { "ltx".toByteArray() }
                )
            )
            assertNotNull(
                OfflineCoverStore.existingSatisfyingCoverFileInDir(
                    dir = dir,
                    coverUrl = ltxUrl,
                    codeOrId = "ABP-123",
                    requireStandard123 = false
                )
            )
            assertNull(
                OfflineCoverStore.existingSatisfyingCoverFileInDir(
                    dir = dir,
                    coverUrl = card123Url,
                    codeOrId = "ABP-123",
                    minWidthPx = 477,
                    requireStandard123 = true
                )
            )

            // 2. 升级为 s477 123av 后：满足 s477 与 LTX 请求，但不满足 s800 请求
            assertTrue(
                OfflineCoverStore.ensureCachedInDir(
                    dir = dir,
                    coverUrl = card123Url,
                    codeOrId = "ABP-123",
                    isStandard123Cover = true,
                    fallbackCoverUrl = ltxUrl,
                    byteFetcher = { "card".toByteArray() }
                )
            )
            assertNotNull(
                OfflineCoverStore.existingSatisfyingCoverFileInDir(
                    dir = dir,
                    coverUrl = card123Url,
                    codeOrId = "ABP-123",
                    minWidthPx = 477,
                    requireStandard123 = true
                )
            )
            assertNull(
                OfflineCoverStore.existingSatisfyingCoverFileInDir(
                    dir = dir,
                    coverUrl = high123Url,
                    codeOrId = "ABP-123",
                    minWidthPx = 800,
                    requireStandard123 = true
                )
            )
            assertEquals(card123Url, OfflineCoverStore.existingStandard123CoverUrlInDir(dir, "ABP-123"))

            // 3. 升级为 s800 后同时满足 s800 与 s477 与 LTX
            assertTrue(
                OfflineCoverStore.ensureCachedInDir(
                    dir = dir,
                    coverUrl = high123Url,
                    codeOrId = "ABP-123",
                    isStandard123Cover = true,
                    byteFetcher = { "high".toByteArray() }
                )
            )
            assertNotNull(
                OfflineCoverStore.existingSatisfyingCoverFileInDir(
                    dir = dir,
                    coverUrl = high123Url,
                    codeOrId = "ABP-123",
                    minWidthPx = 800,
                    requireStandard123 = true
                )
            )
            assertEquals(high123Url, OfflineCoverStore.existingStandard123CoverUrlInDir(dir, "ABP-123"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `upgrade reports replaced ltx and smaller urls for Coil eviction`() {
        val dir = Files.createTempDirectory("offline-cover-evict").toFile()
        try {
            val ltxUrl = "https://ltx.example/thumbnail/ssni-100/cover.webp"
            val card123Url = "https://icdn.123av.me/img2/s480/16/ssni-100/cover.jpg"
            val high123Url = "https://icdn.123av.me/img2/s800/16/ssni-100/cover.jpg"
            val evicted = mutableListOf<String>()

            assertTrue(
                OfflineCoverStore.ensureCachedInDir(
                    dir = dir,
                    coverUrl = ltxUrl,
                    codeOrId = "SSNI-100-L",
                    isStandard123Cover = false,
                    byteFetcher = { "ltx".toByteArray() },
                    onEvictReplacedUrl = { evicted += it }
                )
            )
            assertTrue(evicted.isEmpty())

            assertTrue(
                OfflineCoverStore.ensureCachedInDir(
                    dir = dir,
                    coverUrl = card123Url,
                    codeOrId = "SSNI-100",
                    isStandard123Cover = true,
                    byteFetcher = { "card".toByteArray() },
                    onEvictReplacedUrl = { evicted += it }
                )
            )
            assertEquals(listOf(ltxUrl), evicted)

            assertTrue(
                OfflineCoverStore.upgradeIfAlreadyCachedInDir(
                    dir = dir,
                    coverUrl = high123Url,
                    codeOrId = "SSNI-100",
                    isStandard123Cover = true,
                    byteFetcher = { "high".toByteArray() },
                    onEvictReplacedUrl = { evicted += it }
                )
            )
            assertEquals(listOf(ltxUrl, card123Url), evicted)
        } finally {
            dir.deleteRecursively()
        }
    }
}
