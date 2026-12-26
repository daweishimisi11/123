package com.av123.video.ui.screens.channels

import org.junit.Assert.assertEquals
import org.junit.Test

class ActressHeaderTitleTest {

    @Test
    fun resolveActressHeaderTitle_prefersProfileJapaneseName() {
        assertEquals(
            "白石ユリ",
            resolveActressHeaderTitle(
                routeTitle = "Yuri Shiraishi",
                profileJapaneseName = "白石ユリ",
                profileName = "Yuri Shiraishi"
            )
        )
    }

    @Test
    fun resolveActressHeaderTitle_extractsJapaneseFromBilingualRouteTitle() {
        assertEquals(
            "白石ユリ",
            resolveActressHeaderTitle(
                routeTitle = "Yuri Shiraishi (白石ユリ)",
                profileJapaneseName = "",
                profileName = ""
            )
        )
    }

    @Test
    fun resolveActressHeaderTitle_fallsBackToRouteTitleWhenNoJapaneseAvailable() {
        assertEquals(
            "Yuri Shiraishi",
            resolveActressHeaderTitle(
                routeTitle = "Yuri Shiraishi",
                profileJapaneseName = "",
                profileName = ""
            )
        )
    }

    @Test
    fun resolveActressHeaderTitle_usesJapaneseProfileNameWhenRouteIsEnglish() {
        assertEquals(
            "三上悠亜",
            resolveActressHeaderTitle(
                routeTitle = "Yua Mikami",
                profileJapaneseName = "",
                profileName = "三上悠亜"
            )
        )
    }
}
