package dev.antomanc.tameki.feature.subscriptions

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import dev.antomanc.tameki.core.model.entity.Cycle
import dev.antomanc.tameki.core.model.entity.CycleUnit
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class CycleLabelTest {
    @get:Rule val compose = createComposeRule()

    @Config(qualifiers = "sr-rRS")
    @Test fun serbianDistinguishesOneFromTwentyOne() {
        renderCycles()

        compose.onNodeWithText("сваког месеца").assertExists()
        compose.onNodeWithText("на свака 2 месеца").assertExists()
        compose.onNodeWithText("на сваких 5 месеци").assertExists()
        compose.onNodeWithText("на сваки 21 месец").assertExists()
        compose.onNodeWithText("на сваку 21 годину").assertExists()
        compose.onNodeWithText("на сваку 21 недељу").assertExists()
        compose.onNodeWithText("на сваки 21 дан").assertExists()
    }

    @Config(qualifiers = "hr-rHR")
    @Test fun croatianDistinguishesOneFromTwentyOne() {
        renderCycles()

        compose.onNodeWithText("svaki mjesec").assertExists()
        compose.onNodeWithText("svaka 2 mjeseca").assertExists()
        compose.onNodeWithText("svakih 5 mjeseci").assertExists()
        compose.onNodeWithText("svaki 21 mjesec").assertExists()
        compose.onNodeWithText("svaku 21 godinu").assertExists()
        compose.onNodeWithText("svaki 21 tjedan").assertExists()
        compose.onNodeWithText("svaki 21 dan").assertExists()
    }

    private fun renderCycles() {
        compose.setContent {
            Column {
                listOf(1, 2, 5).forEach { Text(cycleLabel(Cycle(it, CycleUnit.MONTH))) }
                CycleUnit.entries.forEach { Text(cycleLabel(Cycle(21, it))) }
            }
        }
    }
}
