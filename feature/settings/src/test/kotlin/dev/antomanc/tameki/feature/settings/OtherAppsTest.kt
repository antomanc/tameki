package dev.antomanc.tameki.feature.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.ui.theme.TamekiTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w411dp-h891dp-xxhdpi")
class OtherAppsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun listsTheOtherTwoAppsOnGitHub() {
        assertThat(otherApps.map { it.name to it.url }).containsExactly(
            "Ameki" to "https://github.com/antomanc/ameki",
            "Kateki" to "https://github.com/antomanc/kateki",
        ).inOrder()
    }

    @Test fun tappingAnAppOpensItsPage() {
        val opened = mutableListOf<String>()
        about(dark = false, fontScale = 1f, onOpenLink = { opened += it })

        compose.onNodeWithText("Weather widgets for your home screen").performScrollTo().assertExists()
        compose.onNodeWithText("Kateki").performScrollTo().performClick()

        assertThat(opened).containsExactly("https://github.com/antomanc/kateki")
    }

    @Test fun aboutLight() = capture("settings_about_light", dark = false, fontScale = 1f)

    @Test fun aboutDark() = capture("settings_about_dark", dark = true, fontScale = 1f)

    @Test fun aboutFont200() = capture("settings_about_font200", dark = false, fontScale = 2f)

    private fun capture(name: String, dark: Boolean, fontScale: Float) {
        about(dark, fontScale)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    private fun about(dark: Boolean, fontScale: Float, onOpenLink: (String) -> Unit = {}) {
        compose.setContent {
            TamekiTheme(darkTheme = dark, dynamicColor = false, motionEnabled = false) {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        AboutSection(
                            padding = PaddingValues(),
                            state = sampleSettingsState(),
                            onOpenDebugGallery = {},
                            onOpenLink = onOpenLink,
                        )
                    }
                }
            }
        }
    }
}
