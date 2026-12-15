package com.av123.video

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 备份/迁移规则必须排除全部应用私有数据域，避免观看历史与凭据被云备份或设备迁移带走 */
class BackupRulesConfigTest {

    private val privateDomains = listOf(
        "root",
        "file",
        "database",
        "sharedpref",
        "external",
        "device_root",
        "device_file",
        "device_database",
        "device_sharedpref"
    )

    private fun ruleFile(name: String): String {
        val candidates = listOf(
            File("src/main/res/xml/$name"),
            File("app/src/main/res/xml/$name")
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("备份规则文件不存在: $name")
    }

    @Test
    fun `data extraction rules exclude all private domains for cloud backup and device transfer`() {
        val xml = ruleFile("data_extraction_rules.xml")
        val cloud = xml.substringAfter("<cloud-backup>").substringBefore("</cloud-backup>")
        val transfer = xml.substringAfter("<device-transfer>").substringBefore("</device-transfer>")

        for (domain in privateDomains) {
            assertTrue("cloud-backup 缺少 domain=$domain 排除", cloud.contains("""domain="$domain""""))
            assertTrue("device-transfer 缺少 domain=$domain 排除", transfer.contains("""domain="$domain""""))
        }
    }

    @Test
    fun `legacy full backup rules exclude all private domains and include nothing`() {
        val xml = ruleFile("backup_rules.xml")
        assertFalse("backup_rules 不应再包含任何 include", xml.contains("<include"))

        for (domain in privateDomains) {
            assertTrue("backup_rules 缺少 domain=$domain 排除", xml.contains("""domain="$domain""""))
        }
    }
}
