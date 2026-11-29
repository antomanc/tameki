package dev.antomanc.tameki

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.antomanc.tameki.core.ui.theme.TamekiTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The caret beside the FAB is how people find scan and paste: it must stay visible in both themes. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class, qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
class AddFabMenuScreenshotTest {
    @get:Rule val compose = createComposeRule()

    @Test fun closedLight() = capture("fab_closed_light", dark = false, expanded = false)

    @Test fun closedDark() = capture("fab_closed_dark", dark = true, expanded = false)

    @Test fun openLight() = capture("fab_open_light", dark = false, expanded = true)

    @Test fun openDark() = capture("fab_open_dark", dark = true, expanded = true)

    private fun capture(name: String, dark: Boolean, expanded: Boolean, fontScale: Float = 1f) {
        compose.setContent {
            TamekiTheme(darkTheme = dark, dynamicColor = false, motionEnabled = false) {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                        Box(Modifier.align(Alignment.BottomEnd).padding(16.dp)) {
                            AddFabMenu(
                                onRecurringTab = false,
                                expanded = expanded,
                                onExpandedChange = {},
                                onAction = {},
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }
}
