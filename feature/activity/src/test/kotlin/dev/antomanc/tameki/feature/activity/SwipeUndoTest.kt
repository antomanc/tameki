package dev.antomanc.tameki.feature.activity

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.ui.theme.TamekiTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Swipe to delete, then Undo. Material 3 calls `onDismiss` as soon as a box composes in a
 * dismissed state, and a LazyColumn restores saveable state for the same key: the restored row
 * came back already swiped away and was deleted again on the spot, so Undo looked like it did
 * nothing.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
class SwipeUndoTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `undo brings a swiped row back and it stays`() {
        val original = sampleActivityItems()
        val row = original.filterIsInstance<ActivityListItem.Row>().first { it.title == "Esselunga" }
        val items = mutableStateOf(original)
        val deleted = mutableListOf<Long>()
        compose.setContent {
            TamekiTheme(darkTheme = false, dynamicColor = false, motionEnabled = false) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    ActivityScreen(
                        state = sampleActivityState().copy(inbox = emptyList()),
                        paging = null,
                        staticItems = items.value,
                        onQueryChange = {},
                        onOpenFilters = {},
                        onCloseFilters = {},
                        onApplyFilters = {},
                        onAddMovement = {},
                        onDelete = { id ->
                            deleted += id
                            items.value = items.value.filterNot {
                                it is ActivityListItem.Row && it.transaction.id == id
                            }
                        },
                        onUndo = {},
                        onAcknowledgeNotice = {},
                        onEdit = {},
                        onAcceptInbox = {},
                        onDismissInbox = {},
                    )
                }
            }
        }

        compose.onNodeWithText("Esselunga", useUnmergedTree = true).performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertThat(deleted).containsExactly(row.transaction.id)

        // Undo: the repository puts the same row back under the same id.
        items.value = original
        compose.waitForIdle()

        compose.onNodeWithText("Esselunga", useUnmergedTree = true).assertIsDisplayed()
        assertThat(deleted).containsExactly(row.transaction.id)
    }
}
