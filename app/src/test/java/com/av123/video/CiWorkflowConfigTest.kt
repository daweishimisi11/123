package com.av123.video

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** CI 门禁必须同时编译 androidTest 与 release 代码，避免测试代码或 release 专用代码破坏在合并前漏检 */
class CiWorkflowConfigTest {

    private fun ciWorkflow(): String {
        val candidates = listOf(
            File(".github/workflows/ci.yml"),
            File("../.github/workflows/ci.yml")
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("CI 工作流文件不存在: .github/workflows/ci.yml")
    }

    @Test
    fun `ci workflow compiles androidTest and release in addition to existing checks`() {
        val yml = ciWorkflow()

        for (task in listOf(
            "lintDebug",
            "testDebugUnitTest",
            "assembleDebug",
            "compileDebugAndroidTestKotlin",
            "compileReleaseKotlin"
        )) {
            assertTrue("CI 工作流缺少 Gradle 任务: $task", yml.contains(task))
        }
    }
}
