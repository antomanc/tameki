package dev.antomanc.tameki.feature.activity

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.refund.RefundProblem
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.AccountType
import dev.antomanc.tameki.core.model.entity.Category
import dev.antomanc.tameki.core.model.entity.CategoryKind
import dev.antomanc.tameki.core.model.entity.InboxItem
import dev.antomanc.tameki.core.model.entity.InboxStatus
import dev.antomanc.tameki.core.model.entity.Split
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.entity.TransactionSource
import dev.antomanc.tameki.core.model.entity.TransactionDraft
import dev.antomanc.tameki.scan.api.ReceiptEngine
import dev.antomanc.tameki.scan.api.ReceiptReadResult
import dev.antomanc.tameki.scan.api.ReceiptReader
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import dev.antomanc.tameki.core.model.repository.TransactionFilter
import kotlinx.coroutines.flow.first
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QuickAddViewModelTest {
    @get:Rule val mainDispatcher = MainDispatcherRule()

    private val eur = CurrencyCode("EUR")
    private val today = LocalDate.of(2026, 11, 18)
    private val clock = Clock.fixed(today.atStartOfDay(ZoneOffset.UTC).toInstant(), ZoneOffset.UTC)

    private fun viewModel(
        accounts: List<Account> = listOf(
            Account(1, "Cash", eur, AccountType.CASH),
            Account(2, "Card", eur, AccountType.CARD),
        ),
        categories: List<Category> = listOf(
            Category(1, "Groceries", CategoryKind.EXPENSE, "groceries", 0),
        ),
        merchantMemory: Map<String, Long> = emptyMap(),
        transactions: FakeTransactionRepository = FakeTransactionRepository(),
        receiptReader: ReceiptReader = FakeReceiptReader,
        inbox: FakeInboxRepository = FakeInboxRepository(),
    ): QuickAddViewModel {
        val app = ApplicationProvider.getApplicationContext<Application>()
        return QuickAddViewModel(
            transactions = transactions,
            accounts = FakeAccountRepository(accounts),
            categories = FakeCategoryRepository(categories, merchantMemory),
            receipts = FakeReceiptRepository(),
            inbox = inbox,
            settings = FakeSettingsRepository(eur),
            receiptReader = receiptReader,
            clock = clock,
            appContext = app,
            // The test main dispatcher drives "IO" too, so advanceUntilIdle finishes receipt copies.
            io = kotlinx.coroutines.Dispatchers.Main,
        )
    }

    @Test
    fun editsActualChargeWithoutRelabellingTheOriginal() = runTest {
        val usd = CurrencyCode("USD")
        val transaction = storedTransaction().copy(amount = Money(1000, usd), chargedAmount = Money(930, eur))
        val repository = FakeTransactionRepository(mutableMapOf(transaction.id to transaction))
        val vm = viewModel(transactions = repository)
        vm.openEdit(transaction.id)
        advanceUntilIdle()
        assertThat(vm.uiState.value.chargedAmount).isEqualTo(Money(930, eur))
        vm.setChargedText("0")
        assertThat(vm.uiState.value.canSave).isFalse()
        vm.setChargedText("9,35")
        vm.save()
        advanceUntilIdle()
        assertThat(repository.get(transaction.id)?.amount).isEqualTo(Money(1000, usd))
        assertThat(repository.get(transaction.id)?.chargedAmount).isEqualTo(Money(935, eur))
        vm.openEdit(transaction.id)
        advanceUntilIdle()
        vm.setChargedText("")
        vm.save()
        advanceUntilIdle()
        assertThat(repository.get(transaction.id)?.chargedAmount).isNull()
    }

    private val usd = CurrencyCode("USD")
    private val gbp = CurrencyCode("GBP")
    private val wallet = Account(3, "Wallet", gbp, AccountType.CARD)

    private fun chargedPurchase() = storedTransaction().copy(amount = Money(1000, usd), chargedAmount = Money(930, eur))

    @Test
    fun aMalformedChargeIsRefusedAndNeverReadAsAnotherAmount() = runTest {
        val transaction = chargedPurchase()
        val repository = FakeTransactionRepository(mutableMapOf(transaction.id to transaction))
        val vm = viewModel(transactions = repository)
        vm.openEdit(transaction.id)
        advanceUntilIdle()
        // "9-30" used to lose its dash and save €930.
        for (text in listOf("9-30", "9x30", "9 30", "12 euros", "9,30,")) {
            vm.setChargedText(text)
            assertThat(vm.uiState.value.invalidCharge).isTrue()
            assertThat(vm.uiState.value.chargedAmount).isNull()
            assertThat(vm.uiState.value.canSave).isFalse()
        }
        vm.setChargedText("9,30")
        assertThat(vm.uiState.value.invalidCharge).isFalse()
        assertThat(vm.uiState.value.chargedAmount).isEqualTo(Money(930, eur))
        assertThat(vm.uiState.value.canSave).isTrue()
    }

    @Test
    fun switchingAccountsAndBackKeepsTheRecordedCharge() = runTest {
        val transaction = chargedPurchase()
        val repository = FakeTransactionRepository(mutableMapOf(transaction.id to transaction))
        val vm = viewModel(
            accounts = listOf(Account(1, "Cash", eur, AccountType.CASH), Account(2, "Card", eur, AccountType.CARD), wallet),
            transactions = repository,
        )
        advanceUntilIdle()
        vm.openEdit(transaction.id)
        advanceUntilIdle()

        // A look at the pound account: the euro charge is neither shown nor read as pounds.
        vm.setAccount(3)
        assertThat(vm.uiState.value.chargeCurrency).isEqualTo(gbp)
        assertThat(vm.uiState.value.shownChargedText).isEmpty()
        assertThat(vm.uiState.value.chargedAmount).isNull()

        // Back on the original account (or another one in euro), it is still there.
        vm.setAccount(1)
        assertThat(vm.uiState.value.chargedAmount).isEqualTo(Money(930, eur))
        vm.save()
        advanceUntilIdle()
        assertThat(repository.get(transaction.id)?.chargedAmount).isEqualTo(Money(930, eur))
        assertThat(repository.get(transaction.id)?.amount).isEqualTo(Money(1000, usd))
    }

    @Test
    fun theKeptChargeAppliesOnlyToTheFinalSelection() = runTest {
        val transaction = chargedPurchase()
        val repository = FakeTransactionRepository(mutableMapOf(transaction.id to transaction))
        val vm = viewModel(
            accounts = listOf(Account(1, "Cash", eur, AccountType.CASH), wallet),
            transactions = repository,
        )
        advanceUntilIdle()
        vm.openEdit(transaction.id)
        advanceUntilIdle()
        vm.setAccount(3)
        vm.save()
        advanceUntilIdle()
        // Saved on the pound account: no euro charge on a pound account.
        assertThat(repository.get(transaction.id)?.accountId).isEqualTo(3L)
        assertThat(repository.get(transaction.id)?.chargedAmount).isNull()
    }

    @Test
    fun aCreditFromTheStatementFindsTheForeignPurchaseAndSavesItsOwnPair() = runTest {
        val bookshop = Transaction(
            id = 60,
            kind = TransactionKind.EXPENSE,
            amount = Money(1000, usd),
            chargedAmount = Money(930, eur),
            accountId = 2,
            merchant = "Bookshop",
            occurredAt = today.minusDays(1).atTime(12, 0),
        )
        val transactions = FakeTransactionRepository(mutableMapOf(60L to bookshop, 4L to typedByHand))
        val vm = viewModel(transactions = transactions)
        advanceUntilIdle()
        vm.openNew()
        advanceUntilIdle()
        vm.selectKind(dev.antomanc.tameki.core.ui.components.TransactionKind.INCOME)
        vm.setAccount(2)
        // The statement shows €9,10 credited.
        vm.digit('9'); vm.decimal(); vm.digit('1'); vm.digit('0')
        vm.openRefundPicker()
        advanceUntilIdle()
        val candidates = vm.uiState.value.refundCandidates.orEmpty()
        assertThat(candidates.map { it.id }).containsExactly(60L, 4L)
        assertThat(candidates.first { it.id == 60L }.charged).isEqualTo(Money(930, eur))
        assertThat(candidates.first { it.id == 60L }.refundable).isEqualTo(Money(1000, usd))

        vm.selectRefundTarget(60)
        advanceUntilIdle()
        // The refund becomes the purchase's own pair: $9,78 original (a prefill) and the €9,10 credit.
        assertThat(vm.uiState.value.money()).isEqualTo(Money(978, usd))
        assertThat(vm.uiState.value.chargedAmount).isEqualTo(Money(910, eur))
        assertThat(vm.uiState.value.refundProblem).isNull()
        assertThat(vm.uiState.value.canSave).isTrue()

        // The limit stays the purchase's $10, whatever was credited.
        vm.clearAmount()
        vm.digit('1'); vm.digit('0'); vm.decimal(); vm.digit('0'); vm.digit('1')
        assertThat(vm.uiState.value.refundProblem).isEqualTo(RefundProblem.ExceedsExpense(Money(1000, usd)))
        assertThat(vm.uiState.value.canSave).isFalse()
        vm.clearAmount()
        vm.digit('9'); vm.decimal(); vm.digit('7'); vm.digit('0')
        vm.save()
        advanceUntilIdle()
        val refund = transactions.get(61)
        assertThat(refund?.kind).isEqualTo(TransactionKind.INCOME)
        assertThat(refund?.refundOf).isEqualTo(60L)
        assertThat(refund?.amount).isEqualTo(Money(970, usd))
        assertThat(refund?.chargedAmount).isEqualTo(Money(910, eur))
    }

    private fun storedTransaction(id: Long = 7L) = Transaction(
        id = id,
        kind = TransactionKind.EXPENSE,
        amount = Money(1_000, eur),
        accountId = 1,
        occurredAt = today.atTime(9, 0),
    )

    private fun writeTempJpeg(): String {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val file = java.io.File(app.cacheDir, "test_scan_${System.nanoTime()}.jpg")
        file.writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()))
        return file.absolutePath
    }

    private val capture = InboxItem(
        id = 9,
        draft = TransactionDraft(
            amount = Money(1_250, eur),
            merchant = "ESSELUNGA SPA",
            accountHint = "Card",
            occurredAt = today.atTime(0, 0),
        ),
        origin = TransactionSource.NOTIFICATION,
        rawText = "Pagamento di 12,50 EUR presso ESSELUNGA SPA",
        receivedAt = Instant.parse("2026-11-18T00:00:00Z"),
    )

    /** Typed by hand last night on the same card: the capture repeats it. */
    private val typedByHand = Transaction(
        id = 4,
        kind = TransactionKind.EXPENSE,
        amount = Money(1_250, eur),
        accountId = 2,
        merchant = "Esselunga",
        occurredAt = today.minusDays(1).atTime(19, 30),
    )

    private val coat = Transaction(
        id = 41,
        kind = TransactionKind.EXPENSE,
        amount = Money(8_000, eur),
        accountId = 1,
        merchant = "Zalando",
        occurredAt = today.minusDays(20).atTime(12, 0),
    )

    @Test
    fun anIncomeLinkedFromThePickerSavesAsARefundOfThatExpense() = runTest {
        val transactions = FakeTransactionRepository(mutableMapOf(41L to coat, 4L to typedByHand))
        val vm = viewModel(transactions = transactions)
        advanceUntilIdle()
        vm.openNew()
        advanceUntilIdle()
        vm.selectKind(dev.antomanc.tameki.core.ui.components.TransactionKind.INCOME)
        vm.openRefundPicker()
        advanceUntilIdle()
        assertThat(vm.uiState.value.refundCandidates?.map { it.id }).containsExactly(4L, 41L).inOrder()

        vm.selectRefundTarget(41)
        advanceUntilIdle()
        // An empty amount takes what is left to refund, an empty merchant the expense's.
        assertThat(vm.uiState.value.money()).isEqualTo(Money(8_000, eur))
        assertThat(vm.uiState.value.merchant).isEqualTo("Zalando")
        assertThat(vm.uiState.value.refundCandidates).isNull()

        vm.save()
        advanceUntilIdle()
        val refund = transactions.get(42)
        assertThat(refund?.kind).isEqualTo(TransactionKind.INCOME)
        assertThat(refund?.refundOf).isEqualTo(41L)
    }

    @Test
    fun aRefundPastWhatIsLeftIsNamedAndNotSaved() = runTest {
        val earlier = Transaction(
            id = 50,
            kind = TransactionKind.INCOME,
            amount = Money(5_000, eur),
            accountId = 1,
            occurredAt = today.minusDays(5).atTime(9, 0),
            refundOf = 41,
        )
        val transactions = FakeTransactionRepository(mutableMapOf(41L to coat, 50L to earlier))
        val vm = viewModel(transactions = transactions)
        advanceUntilIdle()
        vm.openNew()
        advanceUntilIdle()
        vm.selectKind(dev.antomanc.tameki.core.ui.components.TransactionKind.INCOME)
        "40".forEach(vm::digit)
        vm.selectRefundTarget(41)
        advanceUntilIdle()

        assertThat(vm.uiState.value.refundProblem).isEqualTo(RefundProblem.ExceedsExpense(Money(3_000, eur)))
        assertThat(vm.uiState.value.canSave).isFalse()

        vm.clearAmount()
        "30".forEach(vm::digit)
        assertThat(vm.uiState.value.refundProblem).isNull()
        assertThat(vm.uiState.value.canSave).isTrue()
    }

    @Test
    fun editingARefundedExpenseShowsItsNetCostAndKeepsItAboveItsRefunds() = runTest {
        val refund = Transaction(
            id = 50,
            kind = TransactionKind.INCOME,
            amount = Money(3_000, eur),
            accountId = 1,
            occurredAt = today.minusDays(5).atTime(9, 0),
            refundOf = 41,
        )
        val vm = viewModel(transactions = FakeTransactionRepository(mutableMapOf(41L to coat, 50L to refund)))
        advanceUntilIdle()
        vm.openEdit(41)
        advanceUntilIdle()

        val net = checkNotNull(vm.uiState.value.netCost)
        assertThat(net.refunded).isEqualTo(Money(3_000, eur))
        assertThat(net.net).isEqualTo(Money(5_000, eur))

        vm.clearAmount()
        "20".forEach(vm::digit)
        assertThat(vm.uiState.value.refundProblem).isEqualTo(RefundProblem.BelowRefunds(Money(3_000, eur)))
        assertThat(vm.uiState.value.canSave).isFalse()

        vm.selectKind(dev.antomanc.tameki.core.ui.components.TransactionKind.INCOME)
        assertThat(vm.uiState.value.refundProblem).isEqualTo(RefundProblem.HasRefunds(Money(3_000, eur)))
    }

    @Test
    fun editingARefundKeepsItsLinkAndSwitchingKindDropsIt() = runTest {
        val refund = Transaction(
            id = 50,
            kind = TransactionKind.INCOME,
            amount = Money(3_000, eur),
            accountId = 1,
            occurredAt = today.minusDays(5).atTime(9, 0),
            refundOf = 41,
        )
        val transactions = FakeTransactionRepository(mutableMapOf(41L to coat, 50L to refund))
        val vm = viewModel(transactions = transactions)
        advanceUntilIdle()
        vm.openEdit(50)
        advanceUntilIdle()
        assertThat(vm.uiState.value.refundTarget?.expense?.id).isEqualTo(41L)
        // Its own 30 does not count against itself: the whole 80 is still open to it.
        assertThat(vm.uiState.value.refundProblem).isNull()

        vm.save()
        advanceUntilIdle()
        assertThat(transactions.get(50)?.refundOf).isEqualTo(41L)

        vm.openEdit(50)
        advanceUntilIdle()
        vm.selectKind(dev.antomanc.tameki.core.ui.components.TransactionKind.EXPENSE)
        vm.save()
        advanceUntilIdle()
        assertThat(transactions.get(50)?.refundOf).isNull()
    }

    @Test
    fun aRefundWhoseExpenseWasDeletedKeepsItsLinkThroughANoteEdit() = runTest {
        val refund = Transaction(
            id = 50,
            kind = TransactionKind.INCOME,
            amount = Money(3_000, eur),
            accountId = 1,
            occurredAt = today.minusDays(5).atTime(9, 0),
            refundOf = 41,
        )
        val transactions = FakeTransactionRepository(mutableMapOf(50L to refund))
        val vm = viewModel(transactions = transactions)
        advanceUntilIdle()
        vm.openEdit(50)
        advanceUntilIdle()
        assertThat(vm.uiState.value.refundTarget).isNull()
        assertThat(vm.uiState.value.danglingRefundOf).isEqualTo(41L)
        assertThat(vm.uiState.value.canSave).isTrue()

        vm.setNote("Reso")
        vm.save()
        advanceUntilIdle()
        assertThat(transactions.get(50)?.refundOf).isEqualTo(41L)

        // Only an explicit «Not a refund» drops it.
        vm.openEdit(50)
        advanceUntilIdle()
        vm.clearRefundTarget()
        vm.save()
        advanceUntilIdle()
        assertThat(transactions.get(50)?.refundOf).isNull()
    }

    @Test
    fun saveRechecksTheLinksStoredSinceTheSheetOpened() = runTest {
        val transactions = FakeTransactionRepository(mutableMapOf(41L to coat))
        val vm = viewModel(transactions = transactions)
        advanceUntilIdle()
        vm.openNew()
        advanceUntilIdle()
        vm.selectKind(dev.antomanc.tameki.core.ui.components.TransactionKind.INCOME)
        "50".forEach(vm::digit)
        vm.selectRefundTarget(41)
        advanceUntilIdle()
        assertThat(vm.uiState.value.canSave).isTrue()

        // Meanwhile another refund of €60 is linked to the same coat.
        transactions.upsert(
            Transaction(
                id = 60,
                kind = TransactionKind.INCOME,
                amount = Money(6_000, eur),
                accountId = 1,
                occurredAt = today.minusDays(2).atTime(9, 0),
                refundOf = 41,
            ),
        )
        vm.save()
        advanceUntilIdle()

        assertThat(transactions.observe(TransactionFilter()).first().map { it.id }).containsExactly(41L, 60L)
        assertThat(vm.uiState.value.phase).isEqualTo(SheetPhase.Editing)
        assertThat(vm.uiState.value.refundProblem).isEqualTo(RefundProblem.ExceedsExpense(Money(2_000, eur)))
    }

    @Test
    fun aRefundedExpenseCannotMoveAfterItsFirstRefund() = runTest {
        val refund = Transaction(
            id = 50,
            kind = TransactionKind.INCOME,
            amount = Money(3_000, eur),
            accountId = 1,
            occurredAt = today.minusDays(5).atTime(9, 0),
            refundOf = 41,
        )
        val vm = viewModel(transactions = FakeTransactionRepository(mutableMapOf(41L to coat, 50L to refund)))
        advanceUntilIdle()
        vm.openEdit(41)
        advanceUntilIdle()

        vm.setDate(today.minusDays(4))
        assertThat(vm.uiState.value.refundProblem).isEqualTo(RefundProblem.AfterRefunds(today.minusDays(5)))
        assertThat(vm.uiState.value.canSave).isFalse()
        vm.setDate(today.minusDays(5))
        assertThat(vm.uiState.value.refundProblem).isNull()
    }

    @Test
    fun reviewedCaptureThatRepeatsARecordedMovementAsksFirst() = runTest {
        val transactions = FakeTransactionRepository(mutableMapOf(4L to typedByHand))
        val inbox = FakeInboxRepository(listOf(capture))
        val vm = viewModel(transactions = transactions, inbox = inbox)
        advanceUntilIdle()
        vm.openFromDraft(capture.draft, capture.id)
        advanceUntilIdle()

        vm.save()
        advanceUntilIdle()

        val prompt = checkNotNull(vm.uiState.value.duplicate)
        assertThat(prompt.matchId).isEqualTo(4L)
        assertThat(prompt.captured.title).isEqualTo("ESSELUNGA SPA")
        assertThat(prompt.recorded.title).isEqualTo("Esselunga")
        assertThat(vm.uiState.value.visible).isTrue()
        assertThat(transactions.contains(5L)).isFalse()

        vm.alreadyRecorded()
        advanceUntilIdle()

        assertThat(vm.uiState.value.visible).isFalse()
        assertThat(vm.uiState.value.duplicate).isNull()
        assertThat(inbox.get(9)?.status).isEqualTo(InboxStatus.DISMISSED)
        assertThat(inbox.get(9)?.transactionId).isEqualTo(4L)
        assertThat(transactions.contains(5L)).isFalse()
    }

    @Test
    fun recordAnywayBooksTheReviewedCaptureAndTiesItToIt() = runTest {
        val transactions = FakeTransactionRepository(mutableMapOf(4L to typedByHand))
        val inbox = FakeInboxRepository(listOf(capture))
        val vm = viewModel(transactions = transactions, inbox = inbox)
        advanceUntilIdle()
        vm.openFromDraft(capture.draft, capture.id)
        advanceUntilIdle()
        vm.save()
        advanceUntilIdle()

        vm.recordAnyway()
        advanceUntilIdle()

        assertThat(vm.uiState.value.visible).isFalse()
        assertThat(transactions.get(5L)?.amount).isEqualTo(Money(1_250, eur))
        assertThat(inbox.get(9)?.status).isEqualTo(InboxStatus.ACCEPTED)
        assertThat(inbox.get(9)?.transactionId).isEqualTo(5L)
    }

    @Test
    fun closingTheQuestionKeepsTheSheetAndBooksNothing() = runTest {
        val transactions = FakeTransactionRepository(mutableMapOf(4L to typedByHand))
        val vm = viewModel(transactions = transactions, inbox = FakeInboxRepository(listOf(capture)))
        advanceUntilIdle()
        vm.openFromDraft(capture.draft, capture.id)
        advanceUntilIdle()
        vm.save()
        advanceUntilIdle()

        vm.closeDuplicate()

        assertThat(vm.uiState.value.duplicate).isNull()
        assertThat(vm.uiState.value.canSave).isTrue()
        assertThat(transactions.contains(5L)).isFalse()
    }

    @Test
    fun aReviewedCaptureWithAnotherAmountSavesWithoutAsking() = runTest {
        val transactions = FakeTransactionRepository(mutableMapOf(4L to typedByHand.copy(amount = Money(1_290, eur))))
        val inbox = FakeInboxRepository(listOf(capture))
        val vm = viewModel(transactions = transactions, inbox = inbox)
        advanceUntilIdle()
        vm.openFromDraft(capture.draft, capture.id)
        advanceUntilIdle()
        vm.save()
        advanceUntilIdle()

        assertThat(vm.uiState.value.duplicate).isNull()
        assertThat(transactions.contains(5L)).isTrue()
        assertThat(inbox.get(9)?.status).isEqualTo(InboxStatus.ACCEPTED)
    }

    @Test
    fun openFromDraft_matchingAccountHint_selectsThatAccount() = runTest {
        val vm = viewModel()
        advanceUntilIdle()
        vm.openFromDraft(
            TransactionDraft(
                amount = Money(1_250, eur),
                accountHint = "card",
            ),
        )
        advanceUntilIdle()
        val state = vm.uiState.value
        assertThat(state.accountId).isEqualTo(2L)
        assertThat(state.canSave).isTrue()
    }

    @Test
    fun openFromDraft_noHint_selectsFirstAccount() = runTest {
        val vm = viewModel()
        advanceUntilIdle()
        vm.openFromDraft(TransactionDraft(amount = Money(500, eur)))
        advanceUntilIdle()
        val state = vm.uiState.value
        assertThat(state.accountId).isEqualTo(1L)
        assertThat(state.canSave).isTrue()
    }

    @Test
    fun openFromDraft_completeDraft_canSave() = runTest {
        val vm = viewModel()
        advanceUntilIdle()
        vm.openFromDraft(
            TransactionDraft(
                amount = Money(2_000, eur),
                merchant = "Esselunga",
                accountHint = "CASH",
            ),
        )
        advanceUntilIdle()
        vm.uiState.test {
            val state = awaitItem()
            assertThat(state.visible).isTrue()
            assertThat(state.accountId).isEqualTo(1L)
            assertThat(state.canSave).isTrue()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun applyCapturedReceipt_prefillsDraftAndEnablesSave() = runTest {
        val reader = object : ReceiptReader {
            override suspend fun read(imagePath: String) = ReceiptReadResult(
                draft = TransactionDraft(
                    amount = Money(1_250, eur),
                    merchant = "Bar Centrale",
                ),
                rawText = "Bar",
                engine = ReceiptEngine.GEMINI_NANO,
            )
        }
        val vm = viewModel(receiptReader = reader)
        advanceUntilIdle()
        vm.applyCapturedReceipt(writeTempJpeg(), fillEmptyOnly = false)
        advanceUntilIdle()
        val state = vm.uiState.value
        assertThat(state.visible).isTrue()
        assertThat(state.readingReceipt).isFalse()
        assertThat(state.money().minor).isEqualTo(1_250L)
        assertThat(state.merchant).isEqualTo("Bar Centrale")
        assertThat(state.receiptPath).isNotNull()
        assertThat(state.receiptId).isEqualTo(1L)
        assertThat(state.receiptEngineLabel).isEqualTo("Gemini Nano")
        assertThat(state.canSave).isTrue()
    }

    @Test
    fun applyCapturedReceipt_fillEmptyOnly_doesNotOverwriteAmount() = runTest {
        val reader = object : ReceiptReader {
            override suspend fun read(imagePath: String) = ReceiptReadResult(
                draft = TransactionDraft(
                    amount = Money(9_999, eur),
                    merchant = "FromScan",
                ),
                rawText = "x",
                engine = ReceiptEngine.ML_KIT_OCR,
            )
        }
        val vm = viewModel(receiptReader = reader)
        advanceUntilIdle()
        vm.openNew()
        advanceUntilIdle()
        vm.digit('5')
        vm.digit('0')
        advanceUntilIdle()
        vm.applyCapturedReceipt(writeTempJpeg(), fillEmptyOnly = true)
        advanceUntilIdle()
        val state = vm.uiState.value
        // Numpad "50" without decimal → €50.00 (5000 minor).
        assertThat(state.money().minor).isEqualTo(5_000L)
        assertThat(state.merchant).isEqualTo("FromScan")
        assertThat(state.receiptPath).isNotNull()
    }

    @Test
    fun applyCapturedReceipt_readFailure_attachesPhotoAndHints() = runTest {
        val reader = object : ReceiptReader {
            override suspend fun read(imagePath: String): ReceiptReadResult {
                error("unavailable")
            }
        }
        val vm = viewModel(receiptReader = reader)
        advanceUntilIdle()
        vm.applyCapturedReceipt(writeTempJpeg(), fillEmptyOnly = false)
        advanceUntilIdle()
        val state = vm.uiState.value
        assertThat(state.visible).isTrue()
        assertThat(state.receiptPath).isNotNull()
        assertThat(state.money().minor).isEqualTo(0L)
        assertThat(state.notice).isInstanceOf(QuickAddNotice.ReceiptFailed::class.java)
        assertThat(state.canSave).isFalse()
    }

    @Test
    fun openNewWithoutMerchantLeavesCategoryUnselected() = runTest {
        val vm = viewModel()
        advanceUntilIdle()
        vm.openNew()
        advanceUntilIdle()
        // Ranking is only a layout order: a cold start must not guess a category.
        assertThat(vm.uiState.value.categories).isNotEmpty()
        assertThat(vm.uiState.value.selectedCategoryId).isNull()
    }

    @Test
    fun openFromDraftWithMerchantMemorySelectsTheRememberedCategory() = runTest {
        val vm = viewModel(
            categories = listOf(
                Category(1, "Groceries", CategoryKind.EXPENSE, "groceries", 0),
                Category(2, "Coffee", CategoryKind.EXPENSE, "coffee", 0),
            ),
            merchantMemory = mapOf("Bar Centrale" to 2L),
        )
        advanceUntilIdle()
        vm.openFromDraft(TransactionDraft(amount = Money(150, eur), merchant = "Bar Centrale"))
        advanceUntilIdle()
        assertThat(vm.uiState.value.selectedCategoryId).isEqualTo(2L)
    }

    @Test
    fun savePreservesEditProvenance() = runTest {
        val original = storedTransaction().copy(
            categoryId = 1L,
            occurredAt = today.atTime(9, 15),
            source = TransactionSource.NOTIFICATION,
            tags = setOf("work", "reimbursable"),
            recurringId = 42L,
        )
        val stored = mutableMapOf(7L to original)
        val vm = viewModel(transactions = FakeTransactionRepository(stored))
        advanceUntilIdle()
        vm.openEdit(7)
        advanceUntilIdle()
        vm.digit('9')
        vm.save()
        advanceUntilIdle()

        val saved = stored.getValue(7L)
        assertThat(saved.amount.minor).isNotEqualTo(original.amount.minor)
        // The edit must not invent a new time of day, provenance or tags.
        assertThat(saved.occurredAt).isEqualTo(original.occurredAt)
        assertThat(saved.source).isEqualTo(TransactionSource.NOTIFICATION)
        assertThat(saved.tags).containsExactly("work", "reimbursable")
        assertThat(saved.recurringId).isEqualTo(42L)
        assertThat(saved.categoryId).isEqualTo(1L)
    }

    @Test
    fun saveMovedToAnotherDayDropsTheRecurringLink() = runTest {
        val original = storedTransaction().copy(
            occurredAt = today.atTime(9, 15),
            recurringId = 42L,
        )
        val stored = mutableMapOf(7L to original)
        val vm = viewModel(transactions = FakeTransactionRepository(stored))
        advanceUntilIdle()
        vm.openEdit(7)
        advanceUntilIdle()
        vm.setDate(today.minusDays(1))
        vm.save()
        advanceUntilIdle()

        val saved = stored.getValue(7L)
        // A recurring occurrence is anchored to its day; moving the day detaches the row instead
        // of colliding with the unique (recurringId, occurredAt) occurrence.
        assertThat(saved.occurredAt).isEqualTo(today.minusDays(1).atTime(9, 15))
        assertThat(saved.recurringId).isNull()
    }

    @Test
    fun saveChangedAmountRescalesTheSplitInsteadOfDroppingIt() = runTest {
        val original = storedTransaction().copy(
            splits = listOf(
                Split(categoryId = 1L, amount = Money(600, eur)),
                Split(categoryId = 2L, amount = Money(400, eur)),
            ),
        )
        val stored = mutableMapOf(7L to original)
        val vm = viewModel(transactions = FakeTransactionRepository(stored))
        advanceUntilIdle()
        vm.openEdit(7)
        advanceUntilIdle()
        assertThat(vm.uiState.value.splitCount).isEqualTo(2)
        vm.digit('5')
        vm.save()
        advanceUntilIdle()

        val saved = stored.getValue(7L)
        assertThat(saved.amount.minor).isEqualTo(10_500L)
        // A split is a breakdown of the amount: it still sums to the new total, and the user is
        // told it was rescaled instead of finding the breakdown silently gone.
        assertThat(saved.splits.sumOf { it.amount.minor }).isEqualTo(10_500L)
        assertThat(saved.splits.map { it.categoryId }).containsExactly(1L, 2L).inOrder()
        assertThat(saved.splits.map { it.amount.minor }).containsExactly(6_300L, 4_200L).inOrder()
        assertThat((vm.uiState.value.notice as QuickAddNotice.Saved).variant).isEqualTo(SavedVariant.SplitsScaled)
    }

    @Test
    fun changingKindDropsAnIncompatibleSplitAndSaysSo() = runTest {
        val splits = listOf(
            Split(categoryId = 1L, amount = Money(600, eur)),
            Split(categoryId = 2L, amount = Money(400, eur)),
        )
        val stored = mutableMapOf(7L to storedTransaction().copy(splits = splits))
        val vm = viewModel(transactions = FakeTransactionRepository(stored))
        advanceUntilIdle()
        vm.openEdit(7)
        advanceUntilIdle()
        vm.selectKind(dev.antomanc.tameki.core.ui.components.TransactionKind.INCOME)
        vm.save()
        advanceUntilIdle()

        assertThat(stored.getValue(7L).kind).isEqualTo(TransactionKind.INCOME)
        assertThat(stored.getValue(7L).splits).isEmpty()
        assertThat((vm.uiState.value.notice as QuickAddNotice.Saved).variant).isEqualTo(SavedVariant.SplitsDropped)
    }

    @Test
    fun saveUnchangedAmountKeepsItsSplit() = runTest {
        val splits = listOf(
            Split(categoryId = 1L, amount = Money(600, eur)),
            Split(categoryId = 2L, amount = Money(400, eur)),
        )
        val stored = mutableMapOf(7L to storedTransaction().copy(splits = splits))
        val vm = viewModel(transactions = FakeTransactionRepository(stored))
        advanceUntilIdle()
        vm.openEdit(7)
        advanceUntilIdle()
        vm.save()
        advanceUntilIdle()

        assertThat(stored.getValue(7L).splits).isEqualTo(splits)
    }

    @Test
    fun saveChangedCategoryKeepsItsSplitAndMovesOnlyTheParent() = runTest {
        val splits = listOf(
            Split(categoryId = 1L, amount = Money(600, eur)),
            Split(categoryId = 2L, amount = Money(400, eur)),
        )
        val stored = mutableMapOf(7L to storedTransaction().copy(categoryId = 1L, splits = splits))
        val vm = viewModel(
            categories = listOf(
                Category(1, "Groceries", CategoryKind.EXPENSE, "groceries", 0),
                Category(2, "Restaurant", CategoryKind.EXPENSE, "restaurant", 1),
            ),
            transactions = FakeTransactionRepository(stored),
        )
        advanceUntilIdle()
        vm.openEdit(7)
        advanceUntilIdle()
        vm.selectCategory(2)
        vm.save()
        advanceUntilIdle()

        val saved = stored.getValue(7L)
        assertThat(saved.categoryId).isEqualTo(2L)
        // The breakdown is still the user's attribution; changing the headline category does not
        // erase money from the categories every insight reads.
        assertThat(saved.splits).isEqualTo(splits)
    }

    @Test
    fun pickingAnotherCategoryDropsTheSuggestionMarker() = runTest {
        val vm = viewModel(
            categories = listOf(
                Category(1, "Groceries", CategoryKind.EXPENSE, "groceries", 0),
                Category(2, "Restaurant", CategoryKind.EXPENSE, "restaurant", 1),
            ),
            merchantMemory = mapOf("Esselunga" to 1L),
        )
        advanceUntilIdle()
        vm.openFromDraft(
            TransactionDraft(
                kind = TransactionKind.EXPENSE,
                amount = Money(1_000, eur),
                merchant = "Esselunga",
            ),
        )
        advanceUntilIdle()
        assertThat(vm.uiState.value.suggestedCategoryId).isEqualTo(1L)
        assertThat(vm.uiState.value.selectedCategoryId).isEqualTo(1L)

        vm.selectCategory(2)

        // The marker labelled a recommendation the user just declined: keeping it would leave two
        // chips claiming attention at once, one of them for a choice nobody made.
        assertThat(vm.uiState.value.selectedCategoryId).isEqualTo(2L)
        assertThat(vm.uiState.value.suggestedCategoryId).isNull()
    }

    @Test
    fun undoAfterEditRestoresTheOriginalRow() = runTest {
        val original = storedTransaction().copy(
            categoryId = 1L,
            occurredAt = today.atTime(9, 15),
            tags = setOf("work", "reimbursable"),
            note = "before",
        )
        val stored = mutableMapOf(7L to original)
        val transactions = FakeTransactionRepository(stored)
        val vm = viewModel(transactions = transactions)
        advanceUntilIdle()
        vm.openEdit(7)
        advanceUntilIdle()
        vm.digit('5')
        vm.save()
        advanceUntilIdle()
        val notice = vm.uiState.value.notice as QuickAddNotice.Saved
        assertThat(notice.variant).isEqualTo(SavedVariant.Plain)
        assertThat(stored.getValue(7L).amount.minor).isEqualTo(10_500L)

        // An edit undo restores the snapshot rather than deleting the row.
        vm.undo(notice.token)
        advanceUntilIdle()

        assertThat(transactions.contains(7)).isTrue()
        assertThat(stored.getValue(7L)).isEqualTo(original)
    }

    @Test
    fun undoAfterCreateDeletesTheNewRow() = runTest {
        val stored = mutableMapOf<Long, Transaction>()
        val transactions = FakeTransactionRepository(stored)
        val vm = viewModel(transactions = transactions)
        advanceUntilIdle()
        vm.openNew()
        advanceUntilIdle()
        vm.digit('5')
        vm.digit('0')
        vm.save()
        advanceUntilIdle()
        val notice = vm.uiState.value.notice as QuickAddNotice.Saved
        assertThat(stored).hasSize(1)

        vm.undo(notice.token)
        advanceUntilIdle()

        assertThat(stored).isEmpty()
    }

    @Test
    fun deleteCurrentDropsThePendingEditUndoOfAnEarlierSave() = runTest {
        val stored = mutableMapOf(
            7L to storedTransaction(7),
            8L to storedTransaction(8),
        )
        val transactions = FakeTransactionRepository(stored)
        val vm = viewModel(transactions = transactions)
        advanceUntilIdle()
        vm.openEdit(7)
        advanceUntilIdle()
        vm.digit('5')
        vm.save()
        advanceUntilIdle()
        val saved = vm.uiState.value.notice as QuickAddNotice.Saved

        // "Saved · Undo" is still up when the user opens another row and deletes it.
        vm.openEdit(8)
        advanceUntilIdle()
        vm.deleteCurrent()
        advanceUntilIdle()
        assertThat(vm.uiState.value.notice).isInstanceOf(QuickAddNotice.Deleted::class.java)

        // The earlier edit's Undo went with it: its token no longer reverts the saved change,
        // and the deleted row stays deleted.
        vm.undo(saved.token)
        advanceUntilIdle()
        assertThat(stored.getValue(7L).amount.minor).isEqualTo(10_500L)
        assertThat(transactions.contains(8)).isFalse()
    }

    @Test
    fun deleteCurrent_removesTheEditedTransactionAndDismisses() = runTest {
        val stored = mutableMapOf(7L to storedTransaction())
        val transactions = FakeTransactionRepository(stored)
        val vm = viewModel(transactions = transactions)
        advanceUntilIdle()
        vm.openEdit(7)
        advanceUntilIdle()
        vm.deleteCurrent()
        advanceUntilIdle()
        val state = vm.uiState.value
        assertThat(state.visible).isFalse()
        assertThat(state.editingId).isNull()
        assertThat(state.notice).isInstanceOf(QuickAddNotice.Deleted::class.java)
        assertThat(transactions.contains(7)).isFalse()
    }

    @Test
    fun undoDelete_restoresTheTransaction() = runTest {
        val stored = mutableMapOf(7L to storedTransaction())
        val transactions = FakeTransactionRepository(stored)
        val vm = viewModel(transactions = transactions)
        advanceUntilIdle()
        vm.openEdit(7)
        advanceUntilIdle()
        vm.deleteCurrent()
        advanceUntilIdle()
        vm.undo(checkNotNull(vm.uiState.value.notice).token)
        advanceUntilIdle()
        assertThat(transactions.contains(7)).isTrue()
    }

    @Test
    fun acknowledgeDeleteZeroesTheEventSoItCannotReplayAndDropsUndo() = runTest {
        val stored = mutableMapOf(7L to storedTransaction())
        val transactions = FakeTransactionRepository(stored)
        val vm = viewModel(transactions = transactions)
        advanceUntilIdle()
        vm.openEdit(7)
        advanceUntilIdle()
        vm.deleteCurrent()
        advanceUntilIdle()
        val token = checkNotNull(vm.uiState.value.notice).token

        // The screen showed the snackbar and the user let it go: no replay on tab return or
        // rotation, and no stale snapshot behind a later Undo.
        vm.acknowledgeNotice(token)
        assertThat(vm.uiState.value.notice).isNull()
        vm.undo(token)
        advanceUntilIdle()
        assertThat(transactions.contains(7)).isFalse()
    }

    @Test
    fun staleAcknowledgeDoesNotConsumeANewerDelete() = runTest {
        val stored = mutableMapOf(7L to storedTransaction())
        val transactions = FakeTransactionRepository(stored)
        val vm = viewModel(transactions = transactions)
        advanceUntilIdle()
        vm.openEdit(7)
        advanceUntilIdle()
        vm.deleteCurrent()
        advanceUntilIdle()

        val token = checkNotNull(vm.uiState.value.notice).token
        vm.acknowledgeNotice(token - 1)
        assertThat(vm.uiState.value.notice?.token).isEqualTo(token)

        vm.undo(token)
        advanceUntilIdle()
        assertThat(transactions.contains(7)).isTrue()
    }

    @Test
    fun clearReceipt_removesAttachment() = runTest {
        val reader = object : ReceiptReader {
            override suspend fun read(imagePath: String) = ReceiptReadResult(
                draft = TransactionDraft(amount = Money(100, eur)),
                rawText = null,
                engine = ReceiptEngine.HEURISTIC,
            )
        }
        val vm = viewModel(receiptReader = reader)
        advanceUntilIdle()
        vm.applyCapturedReceipt(writeTempJpeg(), fillEmptyOnly = false)
        advanceUntilIdle()
        vm.clearReceipt()
        val state = vm.uiState.value
        assertThat(state.receiptPath).isNull()
        assertThat(state.receiptId).isNull()
        assertThat(state.receiptEngineLabel).isNull()
    }

    @Test
    fun aDoubleTapOnSaveBooksOnce() = runTest {
        val stored = mutableMapOf<Long, Transaction>()
        val vm = viewModel(transactions = FakeTransactionRepository(stored))
        advanceUntilIdle()
        vm.openNew()
        advanceUntilIdle()
        vm.digit('9')
        vm.save()
        vm.save()
        advanceUntilIdle()
        assertThat(stored).hasSize(1)
    }

    @Test
    fun aDatabaseWriteWhileEditingKeepsTheFormsCurrency() = runTest {
        val usd = dev.antomanc.tameki.core.model.CurrencyCode("USD")
        val stored = mutableMapOf(7L to storedTransaction().copy(amount = Money(1_200, usd)))
        val transactions = FakeTransactionRepository(stored)
        val vm = viewModel(transactions = transactions)
        advanceUntilIdle()
        vm.openEdit(7)
        advanceUntilIdle()
        // Any write re-emits the catalog; the edited amount must stay in dollars.
        transactions.upsert(storedTransaction(8))
        advanceUntilIdle()
        assertThat(vm.uiState.value.currency).isEqualTo(usd)
    }

    private val usdAccounts = listOf(
        Account(1, "Cash", eur, AccountType.CASH),
        Account(2, "Card", eur, AccountType.CARD),
        Account(3, "Dollars", CurrencyCode("USD"), AccountType.BANK),
    )

    private fun storedTransfer(toAccountId: Long?) = storedTransaction().copy(
        kind = TransactionKind.TRANSFER,
        toAccountId = toAccountId,
    )

    @Test
    fun newTransferBetweenTwoAccountsSavesBothSides() = runTest {
        val stored = mutableMapOf<Long, Transaction>()
        val vm = viewModel(transactions = FakeTransactionRepository(stored))
        advanceUntilIdle()
        vm.openNew()
        advanceUntilIdle()
        vm.selectKind(dev.antomanc.tameki.core.ui.components.TransactionKind.TRANSFER)
        vm.digit('5')
        assertThat(vm.uiState.value.canSave).isFalse()
        // A transfer the user is still building is unfinished, not wrong: nothing is flagged yet.
        assertThat(vm.uiState.value.visibleTransferProblem).isNull()
        vm.setToAccount(2)
        assertThat(vm.uiState.value.canSave).isTrue()
        vm.save()
        advanceUntilIdle()
        val saved = stored.values.single()
        assertThat(saved.kind).isEqualTo(TransactionKind.TRANSFER)
        assertThat(saved.accountId).isEqualTo(1L)
        assertThat(saved.toAccountId).isEqualTo(2L)
        assertThat(saved.categoryId).isNull()
    }

    @Test
    fun transferToAnAccountInAnotherCurrencyCannotBeSaved() = runTest {
        val stored = mutableMapOf<Long, Transaction>()
        val vm = viewModel(accounts = usdAccounts, transactions = FakeTransactionRepository(stored))
        advanceUntilIdle()
        vm.openNew()
        advanceUntilIdle()
        vm.selectKind(dev.antomanc.tameki.core.ui.components.TransactionKind.TRANSFER)
        vm.digit('5')
        vm.setToAccount(3)
        val state = vm.uiState.value
        assertThat(state.canSave).isFalse()
        assertThat(state.visibleTransferProblem).isEqualTo(
            dev.antomanc.tameki.core.model.entity.TransferProblem.AccountCurrenciesDiffer(eur, CurrencyCode("USD")),
        )
        vm.save()
        advanceUntilIdle()
        assertThat(stored).isEmpty()
    }

    @Test
    fun transferFromAndToTheSameAccountIsFlaggedAndNotSaved() = runTest {
        val vm = viewModel()
        advanceUntilIdle()
        vm.openNew()
        advanceUntilIdle()
        vm.selectKind(dev.antomanc.tameki.core.ui.components.TransactionKind.TRANSFER)
        vm.digit('5')
        vm.setToAccount(2)
        vm.setAccount(2)
        assertThat(vm.uiState.value.visibleTransferProblem)
            .isEqualTo(dev.antomanc.tameki.core.model.entity.TransferProblem.SameAccount)
        assertThat(vm.uiState.value.canSave).isFalse()
    }

    @Test
    fun editingAOneSidedTransferNamesTheMissingDestinationAndFixesWithOne() = runTest {
        val stored = mutableMapOf(7L to storedTransfer(toAccountId = null))
        val vm = viewModel(transactions = FakeTransactionRepository(stored))
        advanceUntilIdle()
        vm.openEdit(7)
        advanceUntilIdle()
        assertThat(vm.uiState.value.visibleTransferProblem)
            .isEqualTo(dev.antomanc.tameki.core.model.entity.TransferProblem.NoDestination)
        assertThat(vm.uiState.value.canSave).isFalse()
        vm.setToAccount(2)
        vm.save()
        advanceUntilIdle()
        assertThat(stored.getValue(7L).toAccountId).isEqualTo(2L)
        assertThat(stored.getValue(7L).kind).isEqualTo(TransactionKind.TRANSFER)
    }

    @Test
    fun aBrokenTransferCanBeFixedByTurningItIntoAnExpense() = runTest {
        val stored = mutableMapOf(7L to storedTransfer(toAccountId = 1L))
        val vm = viewModel(transactions = FakeTransactionRepository(stored))
        advanceUntilIdle()
        vm.openEdit(7)
        advanceUntilIdle()
        assertThat(vm.uiState.value.canSave).isFalse()
        vm.selectKind(dev.antomanc.tameki.core.ui.components.TransactionKind.EXPENSE)
        assertThat(vm.uiState.value.canSave).isTrue()
        vm.save()
        advanceUntilIdle()
        val saved = stored.getValue(7L)
        assertThat(saved.kind).isEqualTo(TransactionKind.EXPENSE)
        assertThat(saved.toAccountId).isNull()
    }

    @Test
    fun aDraftTransferResolvesItsDestinationByName() = runTest {
        val vm = viewModel()
        advanceUntilIdle()
        vm.openFromDraft(
            TransactionDraft(
                kind = TransactionKind.TRANSFER,
                amount = Money(5_000, eur),
                accountHint = "cash",
                toAccountHint = "CARD",
            ),
        )
        advanceUntilIdle()
        assertThat(vm.uiState.value.toAccountId).isEqualTo(2L)
        assertThat(vm.uiState.value.canSave).isTrue()
    }

    @Test
    fun aDraftTransferWithAnUnknownDestinationSaysSo() = runTest {
        val vm = viewModel()
        advanceUntilIdle()
        vm.openFromDraft(
            TransactionDraft(kind = TransactionKind.TRANSFER, amount = Money(5_000, eur), toAccountHint = "Ghost"),
        )
        advanceUntilIdle()
        assertThat(vm.uiState.value.toAccountId).isNull()
        assertThat(vm.uiState.value.visibleTransferProblem)
            .isEqualTo(dev.antomanc.tameki.core.model.entity.TransferProblem.NoDestination)
    }

    @Test
    fun aForeignAmountOnATransferIsFlaggedUntilClearedThenFollowsTheAccount() = runTest {
        val usd = CurrencyCode("USD")
        val vm = viewModel()
        advanceUntilIdle()
        vm.openFromDraft(
            TransactionDraft(kind = TransactionKind.TRANSFER, amount = Money(1_000, usd), toAccountHint = "Card"),
        )
        advanceUntilIdle()
        assertThat(vm.uiState.value.visibleTransferProblem).isEqualTo(
            dev.antomanc.tameki.core.model.entity.TransferProblem.AmountCurrencyDiffers(usd, eur),
        )
        vm.clearAmount()
        assertThat(vm.uiState.value.currency).isEqualTo(eur)
        vm.digit('7')
        assertThat(vm.uiState.value.canSave).isTrue()
    }

    @Test
    fun changingTheSourceOfATypedTransferNeverRelabelsTheAmount() = runTest {
        val usd = CurrencyCode("USD")
        val vm = viewModel(
            accounts = listOf(
                Account(1, "Cash", eur, AccountType.CASH),
                Account(3, "Dollars", usd, AccountType.BANK),
                Account(4, "Wallet", usd, AccountType.CARD),
            ),
        )
        advanceUntilIdle()
        vm.openNew()
        advanceUntilIdle()
        vm.selectKind(dev.antomanc.tameki.core.ui.components.TransactionKind.TRANSFER)
        vm.digit('5')
        vm.setToAccount(4)
        vm.setAccount(3)
        // €5 stays €5: moving it to a dollar account would invent a conversion.
        assertThat(vm.uiState.value.currency).isEqualTo(eur)
        assertThat(vm.uiState.value.visibleTransferProblem).isEqualTo(
            dev.antomanc.tameki.core.model.entity.TransferProblem.AmountCurrencyDiffers(eur, usd),
        )
        assertThat(vm.uiState.value.canSave).isFalse()
        vm.clearAmount()
        assertThat(vm.uiState.value.currency).isEqualTo(usd)
        vm.digit('5')
        assertThat(vm.uiState.value.canSave).isTrue()
    }

    @Test
    fun editingATransferIntoAnArchivedAccountNamesIt() = runTest {
        val stored = mutableMapOf(7L to storedTransfer(toAccountId = 4L))
        val vm = viewModel(
            accounts = listOf(
                Account(1, "Cash", eur, AccountType.CASH),
                Account(2, "Card", eur, AccountType.CARD),
                Account(4, "Old savings", eur, AccountType.SAVINGS, archived = true),
            ),
            transactions = FakeTransactionRepository(stored),
        )
        advanceUntilIdle()
        vm.openEdit(7)
        advanceUntilIdle()
        assertThat(vm.uiState.value.visibleTransferProblem)
            .isEqualTo(dev.antomanc.tameki.core.model.entity.TransferProblem.ArchivedDestination)
        assertThat(vm.uiState.value.canSave).isFalse()
        vm.setToAccount(2)
        assertThat(vm.uiState.value.canSave).isTrue()
    }

    @Test
    fun aDraftTransferNeverMatchesAnArchivedDestination() = runTest {
        val vm = viewModel(
            accounts = listOf(
                Account(1, "Cash", eur, AccountType.CASH),
                Account(4, "Savings", eur, AccountType.SAVINGS, archived = true),
                Account(5, "Savings", eur, AccountType.SAVINGS, sortOrder = 2),
            ),
        )
        advanceUntilIdle()
        vm.openFromDraft(
            TransactionDraft(kind = TransactionKind.TRANSFER, amount = Money(5_000, eur), accountHint = "Cash", toAccountHint = "savings"),
        )
        advanceUntilIdle()
        assertThat(vm.uiState.value.toAccountId).isEqualTo(5L)
        assertThat(vm.uiState.value.canSave).isTrue()
    }
}
