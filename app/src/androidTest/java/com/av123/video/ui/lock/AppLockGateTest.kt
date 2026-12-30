package com.av123.video.ui.lock

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.av123.video.R
import com.av123.video.ui.components.AppAlertDialog
import com.av123.video.ui.components.AppDropdownMenu
import com.av123.video.ui.components.AppModalBottomSheet
import com.av123.video.ui.components.AppPopup
import com.av123.video.ui.components.InWindowOverlayHost
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppLockGateTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun coldLaunchEnabled_showsLockOverlayAndHidesContent() {
        composeRule.setContent {
            AppLockGate(enabled = true, relockAfterMs = 0L) {
                Text("主界面内容")
            }
        }
        composeRule.onNodeWithText("主界面内容").assertDoesNotExist()
        composeRule.onNodeWithText(lockTitle()).assertIsDisplayed()
        composeRule.onNodeWithText(lockSubtitle()).assertIsDisplayed()
    }

    private fun targetContext() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun credentialAvailable(): Boolean = canAuthenticateAppLock(targetContext())

    private fun lockTitle(): String = targetContext().getString(
        if (credentialAvailable()) R.string.app_lock_title
        else R.string.app_lock_credential_unavailable_title
    )

    private fun lockSubtitle(): String = targetContext().getString(
        if (credentialAvailable()) R.string.app_lock_unlock
        else R.string.app_lock_credential_unavailable_msg
    )

    @Test
    fun runtimeEnable_keepsContentVisibleWithoutImmediateRelockPrompt() {
        var enabled by mutableStateOf(false)
        composeRule.setContent {
            AppLockGate(enabled = enabled, relockAfterMs = 30_000L) {
                Text("主界面内容")
            }
        }
        composeRule.onNodeWithText("主界面内容").assertIsDisplayed()

        enabled = true
        composeRule.waitForIdle()
        composeRule.onNodeWithText("主界面内容").assertIsDisplayed()
    }

    @Test
    fun timeoutRelock_preservesInnerStateAndRestoresAfterUnlock() {
        val lockState = AppLockState(initialUnlocked = true, relockAfterMs = 30_000L)
        composeRule.setContent {
            AppLockGate(enabled = true, relockAfterMs = 30_000L, lockState = lockState) {
                var visits by remember { mutableIntStateOf(0) }
                Button(onClick = { visits++ }) {
                    Text("详情页计数:$visits")
                }
            }
        }

        composeRule.onNodeWithText("详情页计数:0").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("详情页计数:1").assertIsDisplayed()

        // 模拟退到后台超过超时阈值后回前台触发重锁
        composeRule.runOnUiThread {
            lockState.markBackgrounded(nowMs = 1_000L)
            lockState.evaluateOnResume(nowMs = 40_000L)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(lockTitle()).assertIsDisplayed()

        // 指纹解锁后恢复显示锁定前的内部状态（计数仍为 1，未被重建归零）
        composeRule.runOnUiThread {
            lockState.unlock()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("详情页计数:1").assertIsDisplayed()
    }

    @Test
    fun screenLockImmediateRelock_locksEvenWithLongTimeoutAndRestoresAfterUnlock() {
        val lockState = AppLockState(initialUnlocked = true, relockAfterMs = 300_000L)
        composeRule.setContent {
            AppLockGate(enabled = true, relockAfterMs = 300_000L, lockState = lockState) {
                var visits by remember { mutableIntStateOf(0) }
                Button(onClick = { visits++ }) {
                    Text("观看计数:$visits")
                }
            }
        }

        composeRule.onNodeWithText("观看计数:0").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("观看计数:1").assertIsDisplayed()

        // 模拟前台锁屏立即上锁（无视 5 分钟超时），切回解锁后恢复原状态
        composeRule.runOnUiThread {
            lockState.lockImmediately()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(lockTitle()).assertIsDisplayed()

        composeRule.runOnUiThread {
            lockState.unlock()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("观看计数:1").assertIsDisplayed()
    }

    @Test
    fun fullscreenContentState_preservedAcrossLockAndUnlock() {
        val lockState = AppLockState(initialUnlocked = true, relockAfterMs = 30_000L)
        composeRule.setContent {
            AppLockGate(enabled = true, relockAfterMs = 30_000L, lockState = lockState) {
                val localState = LocalAppLockState.current
                androidx.compose.runtime.SideEffect {
                    localState?.isFullscreenContentActive = true
                }
                Text("全屏播放中")
            }
        }
        composeRule.onNodeWithText("全屏播放中").assertIsDisplayed()

        composeRule.runOnUiThread {
            lockState.lockImmediately()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(lockTitle()).assertIsDisplayed()
        org.junit.Assert.assertTrue(lockState.isFullscreenContentActive)

        composeRule.runOnUiThread {
            lockState.unlock()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("全屏播放中").assertIsDisplayed()
        org.junit.Assert.assertTrue(lockState.isFullscreenContentActive)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun modalBottomSheetAndDialogOpenBeforeLock_hiddenWhileLockedAndRestoredWithStateAfterUnlock() {
        val lockState = AppLockState(initialUnlocked = true, relockAfterMs = 30_000L)
        composeRule.setContent {
            AppLockGate(enabled = true, relockAfterMs = 30_000L, lockState = lockState) {
                InWindowOverlayHost {
                    var sheetOpen by remember { mutableStateOf(true) }
                    var dialogOpen by remember { mutableStateOf(false) }
                    if (sheetOpen) {
                        AppModalBottomSheet(onDismissRequest = { sheetOpen = false }) {
                            var sheetCount by remember { mutableIntStateOf(0) }
                            Button(onClick = { sheetCount++ }) {
                                Text("选择封面:$sheetCount")
                            }
                            Button(onClick = { dialogOpen = true }) {
                                Text("打开裁剪框")
                            }
                        }
                    }
                    if (dialogOpen) {
                        AppAlertDialog(
                            onDismissRequest = { dialogOpen = false },
                            title = { Text("裁剪头像") },
                            confirmButton = {
                                TextButton(onClick = { dialogOpen = false }) {
                                    Text("保存裁剪")
                                }
                            }
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithText("选择封面:0").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("选择封面:1").assertIsDisplayed()
        composeRule.onNodeWithText("打开裁剪框").performClick()
        composeRule.onNodeWithText("裁剪头像").assertIsDisplayed()

        // 模拟锁屏立即上锁：底层 BottomSheet 与 AlertDialog 均被应用锁隐藏且不丢失内部状态
        composeRule.runOnUiThread {
            lockState.lockImmediately()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(lockTitle()).assertIsDisplayed()
        composeRule.onNodeWithText("选择封面:1").assertIsNotDisplayed()
        composeRule.onNodeWithText("裁剪头像").assertIsNotDisplayed()

        // 解锁后恢复展示原抽屉与弹窗，计数状态完整保留
        composeRule.runOnUiThread {
            lockState.unlock()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(lockTitle()).assertDoesNotExist()
        composeRule.onNodeWithText("选择封面:1").assertIsDisplayed()
        composeRule.onNodeWithText("裁剪头像").assertIsDisplayed()
    }

    @Test
    fun modalOpenedWhileLocked_remainsHiddenUntilUnlock() {
        val lockState = AppLockState(initialUnlocked = true, relockAfterMs = 30_000L)
        var showAsyncDialog by mutableStateOf(false)
        composeRule.setContent {
            AppLockGate(enabled = true, relockAfterMs = 30_000L, lockState = lockState) {
                InWindowOverlayHost {
                    Text("首页内容")
                    if (showAsyncDialog) {
                        AppAlertDialog(
                            onDismissRequest = { showAsyncDialog = false },
                            title = { Text("异步提示弹窗") },
                            confirmButton = {
                                TextButton(onClick = { showAsyncDialog = false }) {
                                    Text("知道了")
                                }
                            }
                        )
                    }
                }
            }
        }

        composeRule.runOnUiThread {
            lockState.lockImmediately()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(lockTitle()).assertIsDisplayed()

        // 锁定期间异步触发的新弹窗也不能浮在应用锁上方
        showAsyncDialog = true
        composeRule.waitForIdle()
        composeRule.onNodeWithText(lockTitle()).assertIsDisplayed()
        composeRule.onNodeWithText("异步提示弹窗").assertIsNotDisplayed()

        composeRule.runOnUiThread {
            lockState.unlock()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("异步提示弹窗").assertIsDisplayed()
    }

    @Test
    fun dropdownMenuAndPopupOpenBeforeLock_hiddenWhileLockedAndRestoredAfterUnlock() {
        val lockState = AppLockState(initialUnlocked = true, relockAfterMs = 30_000L)
        val positionProvider = object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize
            ): IntOffset = IntOffset.Zero
        }
        composeRule.setContent {
            AppLockGate(enabled = true, relockAfterMs = 30_000L, lockState = lockState) {
                InWindowOverlayHost {
                    Box(contentAlignment = Alignment.Center) {
                        var menuExpanded by remember { mutableStateOf(true) }
                        AppDropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("从封面截取头像") },
                                onClick = { menuExpanded = false }
                            )
                        }
                        AppPopup(
                            popupPositionProvider = positionProvider,
                            properties = PopupProperties(focusable = true)
                        ) {
                            Text("倍速浮层")
                        }
                    }
                }
            }
        }

        composeRule.onNodeWithText("从封面截取头像").assertIsDisplayed()
        composeRule.onNodeWithText("倍速浮层").assertIsDisplayed()

        composeRule.runOnUiThread {
            lockState.lockImmediately()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(lockTitle()).assertIsDisplayed()
        composeRule.onNodeWithText("从封面截取头像").assertIsNotDisplayed()
        composeRule.onNodeWithText("倍速浮层").assertIsNotDisplayed()

        composeRule.runOnUiThread {
            lockState.unlock()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("从封面截取头像").assertIsDisplayed()
        composeRule.onNodeWithText("倍速浮层").assertIsDisplayed()
    }
}
