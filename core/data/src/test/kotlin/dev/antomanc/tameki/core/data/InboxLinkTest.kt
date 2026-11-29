package dev.antomanc.tameki.core.data

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.entity.InboxItem
import dev.antomanc.tameki.core.model.entity.InboxStatus
import dev.antomanc.tameki.core.model.entity.TransactionDraft
import dev.antomanc.tameki.core.model.entity.TransactionSource
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** An inbox item remembers the movement it stands for, until an Undo sends it back to PENDING. */
class InboxLinkTest : DbTestRule() {
    private suspend fun pending(): Long = inbox.upsert(
        InboxItem(
            draft = TransactionDraft(merchant = "Esselunga"),
            origin = TransactionSource.NOTIFICATION,
            rawText = "Pagamento di 12,50 EUR presso Esselunga",
            receivedAt = Instant.parse("2026-11-18T09:00:00Z"),
        ),
    )

    @Test
    fun `a linked item reports its movement`() = runTest {
        val first = pending()
        val second = pending()
        pending()
        inbox.claim(first, InboxStatus.PENDING, InboxStatus.ACCEPTED)
        inbox.link(first, 41)
        inbox.claim(second, InboxStatus.PENDING, InboxStatus.DISMISSED)
        inbox.link(second, 7)

        assertThat(inbox.get(first)?.transactionId).isEqualTo(41)
        assertThat(inbox.linkedTransactionIds()).containsExactly(41L, 7L)
    }

    @Test
    fun `going back to pending unties the item`() = runTest {
        val id = pending()
        inbox.claim(id, InboxStatus.PENDING, InboxStatus.ACCEPTED)
        inbox.link(id, 41)
        inbox.setStatus(id, InboxStatus.PENDING)

        assertThat(inbox.get(id)?.transactionId).isNull()
        assertThat(inbox.linkedTransactionIds()).isEmpty()
    }

    @Test
    fun `leaving pending keeps the link`() = runTest {
        val id = pending()
        inbox.link(id, 41)
        inbox.setStatus(id, InboxStatus.DISMISSED)
        assertThat(inbox.get(id)?.transactionId).isEqualTo(41)
    }
}
