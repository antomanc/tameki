package dev.antomanc.tameki.core.model.coroutines

import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * A [StateFlow] whose value is computed from two others on every read, never cached.
 *
 * `combine(...).stateIn(WhileSubscribed)` keeps the last combined value after its collectors
 * leave, so a screen coming back replays that value first. That is wrong when one side has moved
 * meanwhile, e.g. balances that were re-masked while the screen was away. Here [value] always
 * reflects both sources as they are now, and collecting subscribes to both (so a
 * `WhileSubscribed` source still starts and stops with its collectors).
 */
@OptIn(ExperimentalForInheritanceCoroutinesApi::class)
class CombinedStateFlow<A, B, R>(
    private val first: StateFlow<A>,
    private val second: StateFlow<B>,
    private val transform: (A, B) -> R,
) : StateFlow<R> {
    override val value: R get() = transform(first.value, second.value)

    override val replayCache: List<R> get() = listOf(value)

    override suspend fun collect(collector: FlowCollector<R>): Nothing {
        combine(first, second, transform).distinctUntilChanged().collect(collector)
        awaitCancellation()
    }
}
