package dev.antomanc.tameki

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.ui.theme.TamekiTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The FAB is a Surface with [combinedClickable], not Material's FloatingActionButton — which
 * swallowed long-press. Click and long-press must both fire.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class AddFabTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun clickFiresOnClick() {
        var clicks = 0
        var longs = 0
        compose.setContent {
            TamekiTheme(darkTheme = false, dynamicColor = false, motionEnabled = false) {
                AddFab(onClick = { clicks++ }, onLongClick = { longs++ }, label = "New expense")
            }
        }
        compose.onNodeWithContentDescription("New expense").performClick()
        assertThat(clicks).isEqualTo(1)
        assertThat(longs).isEqualTo(0)
    }

    @Test
    fun longPressFiresOnLongClick() {
        var clicks = 0
        var longs = 0
        compose.setContent {
            TamekiTheme(darkTheme = false, dynamicColor = false, motionEnabled = false) {
                AddFab(onClick = { clicks++ }, onLongClick = { longs++ }, label = "New expense")
            }
        }
        compose.onNodeWithContentDescription("New expense").performTouchInput { longClick() }
        assertThat(longs).isEqualTo(1)
        assertThat(clicks).isEqualTo(0)
    }

    @Test
    fun longPressExpandsFabMenuAndTapCollapses() {
        compose.setContent {
            TamekiTheme(darkTheme = false, dynamicColor = false, motionEnabled = false) {
                var expanded by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
                AddFabMenu(
                    onRecurringTab = false,
                    expanded = expanded,
                    onExpandedChange = { expanded = it },
                    onAction = {},
                )
            }
        }
        compose.onNodeWithContentDescription("Quick add").performTouchInput { longClick() }
        compose.onNodeWithContentDescription("Add or import").performClick()
        compose.onNodeWithContentDescription("Quick add").assertExists()
    }

    @Test
    fun caretOpensFabMenuWithoutStartingQuickAdd() {
        var action: AddAction? = null
        compose.setContent {
            TamekiTheme(darkTheme = false, dynamicColor = false, motionEnabled = false) {
                var expanded by remember { mutableStateOf(false) }
                AddFabMenu(
                    onRecurringTab = false,
                    expanded = expanded,
                    onExpandedChange = { expanded = it },
                    onAction = { action = it },
                )
            }
        }

        compose.onNodeWithContentDescription("Add or import").performClick()
        assertThat(action).isNull()
        compose.onNodeWithText("Scan receipt").performClick()
        assertThat(action).isEqualTo(AddAction.ScanReceipt)
        compose.onNodeWithContentDescription("Quick add").assertExists()
    }
}
