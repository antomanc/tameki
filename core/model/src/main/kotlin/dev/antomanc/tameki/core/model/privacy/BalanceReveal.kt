package dev.antomanc.tameki.core.model.privacy

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Whether the user revealed masked balances during the current foreground session. One instance
 * lives for the whole process, so switching tabs keeps the choice; the app calls [hide] when the
 * process goes to the background, so balances are masked again on the next open.
 */
class BalanceReveal {
    private val revealedState = MutableStateFlow(false)

    val revealed: StateFlow<Boolean> = revealedState.asStateFlow()

    fun reveal() {
        revealedState.value = true
    }

    fun hide() {
        revealedState.value = false
    }

    fun toggle() {
        revealedState.value = !revealedState.value
    }

    companion object {
        /** Balances are masked only while the option is on and the user has not revealed them. */
        fun hidden(hideOnOpen: Boolean, revealed: Boolean): Boolean = hideOnOpen && !revealed
    }
}
