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
}
