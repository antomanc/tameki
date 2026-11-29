package dev.antomanc.tameki.core.model.privacy

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class BalanceRevealTest {
    @Test
    fun `option off never hides`() {
        assertThat(BalanceReveal.hidden(hideOnOpen = false, revealed = false)).isFalse()
        assertThat(BalanceReveal.hidden(hideOnOpen = false, revealed = true)).isFalse()
    }

    @Test
    fun `option on hides until revealed`() {
        assertThat(BalanceReveal.hidden(hideOnOpen = true, revealed = false)).isTrue()
        assertThat(BalanceReveal.hidden(hideOnOpen = true, revealed = true)).isFalse()
    }

    @Test
    fun `starts hidden, toggles, and hide masks again`() {
        val reveal = BalanceReveal()
        assertThat(reveal.revealed.value).isFalse()

        reveal.toggle()
        assertThat(reveal.revealed.value).isTrue()

        reveal.toggle()
        assertThat(reveal.revealed.value).isFalse()

        reveal.reveal()
        reveal.hide()
        assertThat(reveal.revealed.value).isFalse()
    }
}
