// Copyright (c) Yalochat, Inc. All rights reserved.
package ai.yalo.chat.sdk.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ChatThemeCarouselTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun carouselColorsAreLeftToTheMaterialThemeByDefault() {
        lateinit var theme: ChatTheme
        composeRule.setContent {
            theme = ChatTheme.default()
        }

        assertEquals(Color.Unspecified, theme.carouselCardBackground)
        assertEquals(Color.Unspecified, theme.onCarouselCardBackground)
        assertEquals(Color.Unspecified, theme.carouselCardBorderColor)
    }

    @Test
    fun carouselColorsCanBeOverridden() {
        lateinit var theme: ChatTheme
        composeRule.setContent {
            theme = ChatTheme.default().copy(
                carouselCardBackground = Color.Red,
                onCarouselCardBackground = Color.Blue,
            )
        }

        assertEquals(Color.Red, theme.carouselCardBackground)
        assertEquals(Color.Blue, theme.onCarouselCardBackground)
        assertEquals(Color.Unspecified, theme.carouselCardBorderColor)
    }
}
