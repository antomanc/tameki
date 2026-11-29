package dev.antomanc.tameki.core.model.coroutines

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test

class CombinedStateFlowTest {
    @Test
    fun valueReflectsBothSourcesWithoutCollectors() {
        val a = MutableStateFlow(1)
        val b = MutableStateFlow(10)
        val sum = CombinedStateFlow(a, b) { x, y -> x + y }
        assertThat(sum.value).isEqualTo(11)
        // Nobody is collecting: a cached combine would still say 11.
        b.value = 20
        assertThat(sum.value).isEqualTo(21)
    }

    @Test
    fun collectorsSeeChangesFromEitherSide() = runTest {
        val a = MutableStateFlow(1)
        val b = MutableStateFlow(10)
        val sum = CombinedStateFlow(a, b) { x, y -> x + y }
        val seen = mutableListOf<Int>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { sum.take(3).toList(seen) }
        a.value = 2
        b.value = 20
        job.join()
        assertThat(seen).containsExactly(11, 12, 22).inOrder()
        assertThat(sum.first()).isEqualTo(22)
    }
}
