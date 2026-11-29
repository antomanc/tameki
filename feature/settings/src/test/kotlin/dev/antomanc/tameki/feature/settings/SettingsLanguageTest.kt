package dev.antomanc.tameki.feature.settings

import android.app.LocaleManager
import android.content.Context
import android.os.LocaleList
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.ui.theme.TamekiTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w411dp-h891dp-xxhdpi")
class SettingsLanguageTest {
    @get:Rule val compose = createComposeRule()

    @Test fun showsTheActiveLocaleAndAllowsSelectingBothNewLanguages() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val locales = context.getSystemService(LocaleManager::class.java)
        locales.applicationLocales = LocaleList.forLanguageTags("hr")
        compose.setContent {
            TamekiTheme(darkTheme = false, dynamicColor = false, motionEnabled = false) {
                GeneralSection(
                    padding = PaddingValues(),
                    state = sampleSettingsState(),
                    onSetBaseCurrency = {},
                    onSetTheme = {},
                    onSetDynamicColor = {},
                )
            }
        }

        compose.onNodeWithText("Hrvatski").performScrollTo().performClick()
        compose.onNodeWithText("Српски").performClick()
        assertThat(locales.applicationLocales.toLanguageTags()).isEqualTo("sr")

        compose.onNodeWithText("Српски").performScrollTo().performClick()
        compose.onNodeWithText("Hrvatski").performClick()
        assertThat(locales.applicationLocales.toLanguageTags()).isEqualTo("hr")
    }
}
