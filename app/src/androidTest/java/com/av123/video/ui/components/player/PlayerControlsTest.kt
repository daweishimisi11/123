package com.av123.video.ui.components.player

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.av123.video.data.model.Episode
import com.av123.video.ui.components.InWindowOverlayHost
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlayerControlsTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun settingsSheet_excludesPlaybackSpeedEpisodeAndResizeControls() {
        var bufferToggledTo: Boolean? = null
        composeRule.setContent {
            SettingsSheet(
                uiConfig = PlayerUiConfig(
                    autoPlayNext = true,
                    flipToExitEnabled = false,
                    showBufferHealth = false
                ),
                uiCallbacks = PlayerUiCallbacks(
                    onShowBufferHealthChange = { bufferToggledTo = it }
                ),
                onShowStats = {},
                onDismiss = {}
            )
        }

        composeRule.onNodeWithText("播放设置").assertIsDisplayed()
        composeRule.onNodeWithText("画面比例").assertDoesNotExist()
        composeRule.onNodeWithText("倍速").assertDoesNotExist()
        composeRule.onNodeWithText("1.5x").assertDoesNotExist()
        composeRule.onNodeWithText("选集").assertDoesNotExist()
        composeRule.onNodeWithText("底栏按钮").assertDoesNotExist()
        composeRule.onNodeWithText("倍速选项").assertDoesNotExist()
        composeRule.onNodeWithText("视频缓冲").assertDoesNotExist()
        composeRule.onNodeWithText("左上角缓冲秒数").assertIsDisplayed().performClick()
        assertEquals(true, bufferToggledTo)
    }

    @Test
    fun settingsSheet_retainsCoreItemsAndInvokesCallbacks() {
        var autoPlayNextToggledTo: Boolean? = null
        var flipToExitToggledTo: Boolean? = null
        var progressAvatarToggledTo: Boolean? = null
        var statsClicked = false
        composeRule.setContent {
            SettingsSheet(
                uiConfig = PlayerUiConfig(
                    autoPlayNext = true,
                    flipToExitEnabled = false,
                    showBufferHealth = false,
                    progressBarActressAvatarEnabled = true
                ),
                uiCallbacks = PlayerUiCallbacks(
                    onAutoPlayNextChange = { autoPlayNextToggledTo = it },
                    onFlipToExitChange = { flipToExitToggledTo = it },
                    onProgressBarActressAvatarChange = { progressAvatarToggledTo = it }
                ),
                onShowStats = { statsClicked = true },
                onDismiss = {}
            )
        }

        composeRule.onNodeWithText("片尾自动连播").assertIsDisplayed().performClick()
        assertEquals(false, autoPlayNextToggledTo)
        composeRule.onNodeWithText("翻转退出").assertIsDisplayed().performClick()
        assertEquals(true, flipToExitToggledTo)
        composeRule.onNodeWithText("进度条女优头像").assertIsDisplayed().performClick()
        assertEquals(false, progressAvatarToggledTo)
        composeRule.onNodeWithText("锁定已看缓存").assertDoesNotExist()
        composeRule.onNodeWithText("播放详情").assertIsDisplayed().performClick()
        assertEquals(true, statsClicked)
    }

    @Test
    fun bufferHealthBadge_displaysSecondsWithoutLabelText() {
        composeRule.setContent {
            BufferHealthBadge(bufferSeconds = 12.4f)
        }

        composeRule.onNodeWithText("12.4s").assertIsDisplayed()
        composeRule.onNodeWithText("缓冲").assertDoesNotExist()
    }

    @Test
    fun episodePopupMenu_onlyListsEpisodesAndSelectsTarget() {
        var picked = -1
        composeRule.setContent {
            InWindowOverlayHost {
                EpisodePopupMenu(
                    expanded = true,
                    episodes = listOf(
                        Episode(name = "正片1", url = "https://example.com/1"),
                        Episode(name = "正片2", url = "https://example.com/2")
                    ),
                    selectedEpisodeIndex = 0,
                    onSelectEpisode = { picked = it },
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithText("选集").assertIsDisplayed()
        composeRule.onNodeWithText("正片2").assertIsDisplayed().performClick()
        assertEquals(1, picked)
        composeRule.onNodeWithText("播放设置").assertDoesNotExist()
        composeRule.onNodeWithText("画面比例").assertDoesNotExist()
    }

    @Test
    fun trackPopupMenu_autoDisplaysActiveResolution() {
        composeRule.setContent {
            InWindowOverlayHost {
                TrackPopupMenu(
                    expanded = true,
                    tracks = emptyList(),
                    selected = null,
                    activeHeight = 720,
                    onSelected = {},
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithText("自动 (720p)").assertIsDisplayed()
    }

    @Test
    fun speedPopupMenu_onlyListsSpeedsAndSelectsTarget() {
        var picked = 1f
        composeRule.setContent {
            InWindowOverlayHost {
                SpeedPopupMenu(
                    expanded = true,
                    selected = 1f,
                    onSelected = { picked = it },
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithText("1.5x").assertIsDisplayed().performClick()
        assertEquals(1.5f, picked, 0.001f)
        composeRule.onNodeWithText("播放详情").assertDoesNotExist()
    }

    @Test
    fun speedPopupMenu_respectsCustomSpeedOptions() {
        composeRule.setContent {
            InWindowOverlayHost {
                SpeedPopupMenu(
                    expanded = true,
                    selected = 1f,
                    speedOptions = listOf(1f, 2f),
                    onSelected = {},
                    onDismiss = {}
                )
            }
        }

        composeRule.onAllNodesWithText("1x").assertCountEquals(2)
        composeRule.onAllNodesWithText("1x")[0].assertIsDisplayed()
        composeRule.onAllNodesWithText("1x")[1].assertIsDisplayed()
        composeRule.onNodeWithText("2x").assertIsDisplayed()
        composeRule.onNodeWithText("1.5x").assertDoesNotExist()
    }

    @Test
    fun abRepeatPopupMenu_setsPointsAndClears() {
        var setACount = 0
        var setBCount = 0
        var clearCount = 0
        composeRule.setContent {
            InWindowOverlayHost {
                AbRepeatPopupMenu(
                    expanded = true,
                    abLoopState = AbLoopState(pointAMs = 12_000L, pointBMs = 45_000L),
                    onSetPointA = { setACount++ },
                    onSetPointB = { setBCount++ },
                    onClear = { clearCount++ },
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithText("A-B 重复").assertIsDisplayed()
        composeRule.onNodeWithText("00:12").assertIsDisplayed()
        composeRule.onNodeWithText("00:45").assertIsDisplayed()
        composeRule.onNodeWithText("设 A 点").performClick()
        composeRule.onNodeWithText("设 B 点").performClick()
        composeRule.onNodeWithText("清除重复").performClick()
        assertEquals(1, setACount)
        assertEquals(1, setBCount)
        assertEquals(1, clearCount)
    }

    @Test
    fun playerControls_hidesConfiguredBottomButtons() {
        composeRule.setContent {
            PlayerControls(
                title = "TEST-001",
                isFullscreen = true,
                isPlaying = true,
                isEnded = false,
                progressState = PlaybackProgressState(
                    initialPositionMs = 10_000L,
                    initialDurationMs = 120_000L,
                    initialBufferedPositionMs = 30_000L
                ),
                selectedSpeed = 1f,
                availableTracks = emptyList(),
                selectedTrack = null,
                episodes = listOf(
                    Episode(name = "1", url = "https://example.com/1"),
                    Episode(name = "2", url = "https://example.com/2")
                ),
                selectedEpisodeIndex = 0,
                uiConfig = PlayerUiConfig(
                    autoPlayNext = true,
                    flipToExitEnabled = false,
                    showSpeedButton = false,
                    showEpisodeButton = false,
                    showTrackButton = false
                )
            )
        }

        composeRule.onNodeWithText("A-B").assertIsDisplayed()
        composeRule.onNodeWithText("1x").assertDoesNotExist()
        composeRule.onNodeWithText("选集1").assertDoesNotExist()
    }

    @Test
    fun playerControls_portraitHidesAbShowsResolutionAndPip() {
        var pipClicks = 0
        composeRule.setContent {
            // 与真实播放器一致铺满容器：控制栏贴底渲染，避免 wrap-content 时竖屏底栏被顶到状态栏区域
            PlayerControls(
                title = "TEST-001",
                isFullscreen = false,
                isPlaying = true,
                isEnded = false,
                progressState = PlaybackProgressState(
                    initialPositionMs = 10_000L,
                    initialDurationMs = 120_000L,
                    initialBufferedPositionMs = 30_000L
                ),
                selectedSpeed = 1f,
                availableTracks = emptyList(),
                selectedTrack = null,
                activeTrackHeight = 720,
                episodes = emptyList(),
                selectedEpisodeIndex = 0,
                canEnterPip = true,
                uiConfig = PlayerUiConfig(
                    showSpeedButton = true,
                    showTrackButton = true
                ),
                controlsCallbacks = PlayerControlsCallbacks(
                    onEnterPip = { pipClicks++ }
                ),
                modifier = Modifier.fillMaxSize()
            )
        }

        composeRule.onNodeWithText("A-B").assertDoesNotExist()
        composeRule.onNodeWithText("720p").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("画中画").assertIsDisplayed().performClick()
        assertEquals(1, pipClicks)
    }

    @Test
    fun playerControls_fullscreenShowsPipButtonInTopBar() {
        var pipClicks = 0
        composeRule.setContent {
            PlayerControls(
                title = "TEST-001",
                isFullscreen = true,
                isPlaying = true,
                isEnded = false,
                progressState = PlaybackProgressState(
                    initialPositionMs = 10_000L,
                    initialDurationMs = 120_000L,
                    initialBufferedPositionMs = 30_000L
                ),
                selectedSpeed = 1f,
                availableTracks = emptyList(),
                selectedTrack = null,
                activeTrackHeight = 1080,
                episodes = emptyList(),
                selectedEpisodeIndex = 0,
                canEnterPip = true,
                controlsCallbacks = PlayerControlsCallbacks(
                    onEnterPip = { pipClicks++ }
                )
            )
        }

        composeRule.onNodeWithText("A-B").assertIsDisplayed()
        composeRule.onNodeWithText("1080p").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("画中画").assertIsDisplayed().performClick()
        assertEquals(1, pipClicks)
    }
}
