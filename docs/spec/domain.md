# Domain contracts (core:model)

Package `dev.antomanc.tameki.core.model`. Pure Kotlin, `java.time`, `@Serializable` where it crosses a boundary. Names below are the contract; internals are free. Every function marked (pure) gets JVM unit tests.

## Money
```kotlin
@JvmInline value class CurrencyCode(val value: String)          // ISO 4217, upper case
data class Money(val minor: Long, val currency: CurrencyCode)  // minor units per currency fraction digits (EUR 2, JPY 0)
object Currencies { fun fractionDigits(c: CurrencyCode): Int }  // from java.util.Currency, default 2
object MoneyParser { fun parse(text: String, currency: CurrencyCode): Money? } // (pure) "12,50" "12.50" "1.234,56" "1,234.56" "€ 12" "-3"
operator fun Money.plus/minus, times(Int), Money.negate(), isZero, Money.zero(currency)
interface ExchangeRates { suspend fun convert(m: Money, to: CurrencyCode, on: LocalDate): Money? }
```
Arithmetic across different currencies throws `IllegalArgumentException`. Aggregations convert to the base currency first via `ExchangeRates` (implementation: manual rates + optional ECB rates from frankfurter.dev, cached).

## Entities (ids are `Long`, 0 = not yet stored)
```kotlin
enum class AccountType { CASH, BANK, CARD, SAVINGS, OTHER }
data class Account(id, name, currency: CurrencyCode, type, archived: Boolean, sortOrder: Int)

enum class CategoryKind { EXPENSE, INCOME }
data class Category(id, name, kind, icon: String /* key into core:ui icon set */, color: Long /* ARGB */, parentId: Long?, archived)

enum class TransactionKind { EXPENSE, INCOME, TRANSFER }
enum class TransactionSource { MANUAL, RECEIPT, NOTIFICATION, AI_IMPORT, AUTOMATION, RECURRING, CSV_IMPORT, OPENING_BALANCE }
data class Split(categoryId: Long, amount: Money, note: String?)
data class Transaction(
  id, kind, amount: Money /* always positive */, accountId: Long, toAccountId: Long? /* TRANSFER only */,
  categoryId: Long?, splits: List<Split> /* empty or sums to amount */, merchant: String?, note: String?,
  tags: Set<String>, occurredAt: LocalDateTime, receiptId: Long?, recurringId: Long?, source: TransactionSource,
  refundOf: Long? /* INCOME only: the expense this refund gives back */,
  chargedAmount: Money? /* actual account posting for a foreign original */,
)
data class ReceiptItem(name: String, amount: Money, quantity: Double?)
data class Receipt(id, imagePath: String, rawText: String?, items: List<ReceiptItem>, createdAt: Instant)

data class Cycle(val every: Int, val unit: CycleUnit)    // every 1 MONTH, every 3 MONTH, every 1 YEAR, every 2 WEEK
enum class CycleUnit { DAY, WEEK, MONTH, YEAR }
enum class RecurringType { SUBSCRIPTION, BILL, INCOME }
enum class RecurringStatus { ACTIVE, TRIAL, PAUSED, CANCELLED }
enum class Worth { LOVE, OK, RARELY, UNUSED }            // user's "is it worth it?" rating, nullable = not rated
data class PricePoint(val amount: Money, val since: LocalDate)
data class Recurring(
  id, type, name, amount: Money, cycle: Cycle, startDate: LocalDate, nextDate: LocalDate,
  trialEndsOn: LocalDate?, status, accountId: Long?, categoryId: Long?, cancelUrl: String?, note: String?,
  worth: Worth?, remindDaysBefore: Int /* default 2, -1 = off */, autoLog: Boolean,
  priceHistory: List<PricePoint>, annualAlternative: Money? /* price of the yearly plan, if known */,
  brandKey: String? /* key into bundled brand catalog for logo/colour/cancel link */, sharedWith: Int /* people splitting, 1 = alone */,
  anchorDay: Int? /* day of month the schedule is anchored on (1..31); null until first saved, then derived from the dates */,
  endsOn: LocalDate? /* final charge of a plan cancelled with one charge left; null otherwise */,
  finalAmount: Money? /* that final charge's amount when it differs from the price; null otherwise. `amount` and `priceHistory` stay the plan's */,
)

enum class BudgetPeriod { WEEK, MONTH }
data class Budget(id, name, categoryIds: Set<Long> /* empty = all expenses */, limit: Money, period, rollover: Boolean)
data class Goal(id, name, target: Money, saved: Money, deadline: LocalDate?, icon: String, archived)

enum class InboxStatus { PENDING, ACCEPTED, DISMISSED }
data class InboxItem(id, draft: TransactionDraft, origin: TransactionSource, rawText: String, receivedAt: Instant, status)
data class TransactionDraft(kind, amount: Money?, merchant: String?, categoryHint: String?, occurredAt: LocalDateTime?, note: String?, items: List<ReceiptItem>, accountHint: String?, toAccountHint: String? /* TRANSFER only */)
```
A transfer stores one amount, so it is valid only between two distinct accounts that share the amount's currency. `TransferRules.check(from, to, amountCurrency, accounts): TransferProblem?` (pure) is the one rule every writer applies (Quick add, edit, CSV, AI, automation, capture); none may save a transfer it rejects. The destination must be an active account (balances only count active ones), and the source must exist. Account hints (CSV, AI, automation, capture) resolve against active accounts only (`TransferRules.accountByHint`), and a transfer whose source is not named is never booked from a default account. Stored transfers that break the rule are counted and listed by the database (`TransactionDao.TRANSFER_NEEDS_FIX`, kept equal to `TransferRules.needingFix` by a test), flagged in Activity for a guided fix, and never repaired by guessing.

## Actual account postings

A movement keeps its original positive amount. A known actual posting is optional and positive, in the selected account's currency, and applies when that currency differs from the original. Totals use the actual posting, converting it on the movement date if the reporting currency differs. Without an actual posting, totals use the movement-date estimate. Balance Check posts a movement exactly as Today does (`ExchangeRates.postedOnAccount`): the actual posting when there is one, else the movement-date estimate in the account's currency. It says how many movements count at an estimate and offers «View movements» (the 30 days ending on the statement date); only a movement with no known rate is left out, with its own note. The charge invariant (foreign, not a transfer, positive, in the account's currency) is applied by every writer and again inside the repository write transaction, which writes a movement without a charge that breaks it; a backup restore drops such a charge with a log line instead of failing. Typed or imported charge text must be a whole amount (`MoneyParser.parseStrict`: "9-30" is refused, never 930). A credit in the account's currency can link to a purchase in another currency that was charged in it: the refund becomes the purchase's own pair (original amount, prefilled in proportion to the charge, plus the credit as its actual posting) and the over-refund limit stays in the purchase's currency. The month review splits a purchase over its categories with the same normalized shares as the ledger.

Stored splits and the refund link's same-currency rule and cap use the original amounts. Reporting scales splits to the amount counted and converts each refund from its own actual posting when supplied. Duplicate matching accepts an exact actual posting as additional evidence and prefers an original-amount match. Recurring detection uses the original amount.

## Pure logic (each its own file + test)
- `RecurrenceCalculator` (pure): `next(date, cycle, anchorDay)`, `occurrencesBetween(r, from, to)`, `currentNext`, `upcoming`, `nextRenewals`, `following`. One schedule for every reader (Ricorrenti, Home, budgets, reminders, auto-log): walk forward from `nextDate` on `Recurring.anchorDay`, clamping month-end (anchor 31 → 30 Apr, 28/29 Feb, then 31 again). `startDate` is history only. `RecurringLifecycle.edit` re-anchors on the edited `nextDate` (10th → 25th moves every later renewal; picking 30 Apr on a 31st plan keeps the 31st) and keeps `nextDate >= startDate`. An auto-log plan the worker is behind on keeps its stored `nextDate` when saved with its current renewal unchanged (same cycle), so the worker still logs every owed charge; a picked date settles. The form rebases an untouched date on the row as stored at save time. Pausing or cancelling an auto-log plan with a charge due first runs `AutoLogger.logDueCharges` (`RecurringLifecycle.needsCatchUpBefore`); `resume`/`reactivate` then renew from today, skipping renewals that fell while the plan was stopped. Cancelling is never inferred from opening the provider's link: `RecurringLifecycle.confirmCancel(r, CancelConfirmation, today)` applies the user's confirmation. With no charge left the plan is CANCELLED at once; with a final charge (on or after today, positive, same currency) it stays running with `nextDate = endsOn =` that day and `finalAmount` set when the amount differs from the price (`amountOn(date)`; projections read `asCharged()`), every schedule read stops at `endsOn`, reminders cover that charge only. It is over (`hasEnded`) as soon as `nextDate` lies past `endsOn` (auto-log logged it, even on the final day: the worker closes it in the same pass) or, for a plan nobody logs, the day after `endsOn`; `settle` then reports it CANCELLED. Before confirming, owed auto-log charges are logged only through `catchUpThrough` (the day before a final charge due today); a final charge already auto-logged today is corrected to the confirmed amount (`AutoLogger.recordFinalCharge`) and the plan closes instead of being rewound. Saving the edit form keeps the stored `endsOn` unless the user picked a new date. The open «Did you cancel?» draft lives in `SavedStateHandle`, so it survives process death while the provider's page is open. An ending plan is left out of monthly totals, review and subscription insights; `reactivate` clears `endsOn` and `finalAmount`, so the plan renews at its own price. AI-imported plans go through `RecurringLifecycle.edit(null, …)` anchored on the next charge's day, with `startDate = min(today, nextDate)`.
- `CostNormalizer` (pure): `monthly(r): Money`, `yearly(r): Money` (divided by `sharedWith`, rounded half-even); totals per type/status.
- `BudgetPace` (pure): `evaluate(budget, spentSoFar, periodStart, periodEnd, today, previousPeriodUnspent, refunds): Pace(spent, limit, projected, status: ON_TRACK|AT_RISK|OVER, refunds)`; linear projection of **net** spending (spent − refunds that arrived this period, never below zero) compared with the limit: a refund is a one-off, so an €80 purchase refunded on day 1 projects €0, not €2,400. OVER compares gross spending with limit + refunds. Rollover adds the unspent part of the previous period, `BudgetRollover.unspent` = limit + previous refunds − previous spending (≥ 0, not compounding), the one calculation Save, Today and the widget share (Today and the widget apply it to monthly global budgets through `AvailableToSpendCalculator.compute(previousMonth)`; the hero speaks in months, so a weekly rollover shows on Save only).
- `SavingsInsights` (pure): `compute(input: InsightInput, today): List<Insight>` sorted by `yearlySaving` desc then severity.
  ```kotlin
  sealed interface Insight { val id: String; val yearlySaving: Money?; val severity: Severity }
  UnusedSubscription(recurringId, worth)              // worth UNUSED/RARELY -> saving = yearly cost
  OverlappingSubscriptions(recurringIds, categoryId)  // ≥2 active subs in same category -> saving = cheapest yearly
  AnnualPlanSaving(recurringId)                       // annualAlternative < yearly cost -> difference
  PriceIncrease(recurringId, old: Money, new: Money)  // last price point within 90 days higher than previous -> yearly delta
  TrialEnding(recurringId, endsOn)                    // within 7 days; saving = yearly cost if not kept
  CategorySpike(categoryId, thisMonth, average)       // > 25% and > 20 EUR-equivalent over trailing 3-month average
  SmallFrequentSpend(merchantOrCategory, count, monthly) // ≥8 purchases/month each < 10 EUR-equiv -> projected yearly; saving = 50% of it, labelled as estimate
  BudgetAtRisk(budgetId, pace)
  NoSpendStreak(days)                                  // positive reinforcement, no saving
  ```
  Thresholds live in one `InsightRules` data class with defaults so they can be tuned and tested.
- `PaymentNotificationParser` (pure): `parse(packageName, title, text, postedAt): TransactionDraft?`. Rule table of regexes (IT + EN): "Pagamento di 12,50 EUR presso X", "Hai pagato 12,50 € a X", "Addebito ... carta ... importo", "You paid €12.50 to X", "Payment of $3.20 at X", Google Wallet style "€4.50 at X". Ignores OTP/security codes, "accredito"/incoming recognised as INCOME. A refund phrase ("Rimborsato 12,50 EUR", "Refunded $5.00") gives its own amount; the income fallback takes only a number written next to a currency, so a card number in the title ("Carta ****1234") is never the money. Known banking/wallet package list is data, user allowlist overrides it.
- `RefundLedger` / `RefundRules` / `BudgetRefunds` (pure): a refund is an INCOME row with `refundOf` pointing at an EXPENSE in the same currency (a cross-currency link is refused: the net cost is read in the expense's own currency, never through a moving rate). `RefundRules.checkRefund` is the one rule every writer applies (sheet, CSV, AI): the refunds stored against one expense never add up to more than it, and a refund is not dated before its expense; `checkExpenseEdit` keeps a refunded expense an expense, in its currency, at or above its refunds. `checkExpenseEdit` also keeps the expense on or before its first refund, so the date rule holds whichever side is edited; `checkWrite` repeats every check against what is stored inside the write transaction (`TransactionRepository.upsertChecked`, the inbox accept), since the sheet validated a snapshot. `RefundLedger.credits(journal, asOf)` caps on read too (arrival order), ignores malformed or dangling links (deleted expense) and pairs dated the wrong way round, leaves out refunds dated after `asOf` (screens pass the injected today: a refund booked ahead frees nothing, and closes nothing, before its day), and gives each credit to the expense's categories against what each split still has unrefunded, so repeated partial refunds never over-credit one category and a full refund restores every share exactly. Converting a movement to the base currency converts its splits with it (`transactionToBaseOrNull`), so per-category budgets see the same money the refund credits. A dangling link (its expense deleted) is kept until the user unlinks or relinks it; Undo of the delete restores the credit. Linked refunds are labelled on journal rows («Refund · Zalando»). The cancellation sheet shows the total linked refunds on an auto-logged final charge and blocks confirmation when the proposed amount is lower. The write keeps the logged amount if refunds added in the meantime prevent the correction. A linked refund is not income (`countsAsIncome`): it frees margin in the period its money arrives, whatever month the expense was in (`AvailableToSpend.refundsThisMonth`, `BudgetPace.evaluate(refunds)`, a category budget only for its categories); the limit stays the user's and the screens say «+€80 refunds». Category spikes compare spending net of refunds (this month and the trailing average); a purchase refunded in full is not a small frequent purchase. The edit sheet of a refunded expense shows «€80 · refunded €30 · net cost €50». CSV and AI JSON carry `id` + `refund_of` (file-local ids; a broken link imports as plain income with a problem; a link needs both dates); backups keep ids and links. A CSV row is a duplicate only with the same kind too (an expense and its same-day full refund are two rows); a refund whose expense row repeats exactly one stored expense links to it (checked against that expense's stored refunds), and links that cannot be restored are counted in the result. The AI import resolves links among the rows it will actually write (`ImportRefundLinks.resolveSaved`), warns on the refund's row when its expense row is skipped, and writes everything in one transaction (`TransactionRepository.importLinked`). The month review builds credits in each expense's currency, then converts them, like Today.
- `DuplicateMatcher` (pure): `find(PendingBooking, recorded, linked): Transaction?`. Before any inbox item is booked (one-tap confirm, review sheet, notification Add; all through `InboxDuplicateCheck`) it looks for the movement it likely repeats: same account, kind and amount (currency included), for a transfer the same destination too, compatible merchants, and times within 48 h either way; the closest wins.
  - Merchants match when equal once normalized (case, accents and letters like Ł/Đ/ß folded, punctuation, legal suffixes like SRL/S.p.A. and country tags dropped), or when one is contained in the other as whole words and every extra word only describes the shop: a city or country tag, "store"/"shop"/"online", a card-reader prefix (SUMUP, Zettle...), or an address from a street word on ("via", "viale"...). "Amazon" never matches "Amazon Prime". Numbers are kept ("Studio 54" ≠ "Studio 55") except store codes: "N. 12", "#0457", "store 1234", and a trailing code of 3+ digits after a known chain ("CONAD 1234"). A missing, one-letter or digits-only name is weak evidence and never matches.
  - The window is measured on the wall clock: the journal stores `LocalDateTime`, so across a DST change 48 wall hours are 47 or 49 real ones. An hour at the edge is accepted; storage stays wall time.
  - `InboxItem.transactionId` ties an item to the movement it was booked as or confirmed to repeat; tied movements are never offered again. Deleting a movement unties its items (they keep their status) and the delete's Undo ties them again; a backup import drops a tie to a movement the file does not carry.
  - `InboxBookingRules` resolves the account and time for all three paths: a hinted account by name or custom name, else for an expense or income the preferred account (card, then bank, then first); a transfer never borrows one. The time is the draft's, else the notification's arrival; the review sheet keeps that clock time and moves only the day.
  - Every accept and every «Already recorded» is one `InboxLedger` write (Room: one transaction): claim (PENDING → ACCEPTED/DISMISSED only if still PENDING), movement, link, or nothing. A path that loses the claim books nothing and says the payment was already handled. «Already recorded» re-checks the compared movement inside that write: gone or tied to another capture, it books the capture as a normal accept instead. «Record anyway» books it. Undo of an accept deletes the movement and returns the item to PENDING, untied, in one write.
  - The notification's Add, which cannot ask, leaves a likely duplicate pending, says so, and trades Add for Compare: Compare and a tap open the comparison for that item. The notification follows the inbox while shown: an item handled in the app leaves it.
- `RecurringDetector` (pure) finds at least three consecutive monthly charges with the same merchant identity, account, amount and currency. It recognizes statement descriptors through `DuplicateMatcher`, including card processor prefixes and variations in word spacing. Each charge belongs to one billing month within four days of a consistent anchor. At least one charge lands on the scheduled day, and short months clamp the anchor (31 Jan, 28 Feb, 31 Mar). The next renewal follows the last assigned billing month. A pattern expires once its first unobserved renewal is more than 11 days overdue. Only ordinary expenses count. A running, trial, paused or ending cost plan covers the matching merchant, amount, currency and monthly cycle on its own account. A plan without an account covers the match on any account. Dismissal keys contain the merchant, account, amount and currency. Equivalent merchant spellings match existing Room v8 and backup keys, and a different price can form a new suggestion.
- `RecurringSuggestionScanner` scans locally over the last 13 months through the scan day. It checks policy whenever Recurring resumes (first scan, then at most weekly with new movements by `latestId`) and scans immediately after CSV and AI imports. Backup restore clears the DataStore cache and advances its generation, so a suspended scan cannot publish old evidence over the restored journal. Recurring validates only the cached evidence and active accounts on entry and before Add. Add opens the new-plan form with its displayed suggestion's name, amount, monthly cycle, next date, account, category and anchor, or reports the suggestion is unavailable if the evidence or prefill changed. Saving the plan and recording the suggestion as answered is one Room transaction.
- `ReceiptTextParser` (pure): OCR text → `TransactionDraft` (total from TOTALE/TOTAL/IMPORTO PAGATO lines, date in common IT/EN formats, merchant = first meaningful line, items as `name  amount` lines). Fallback when no LLM is available.
- `AiExchangeFormat` (pure): see below.
- `DeepLinkRequest` (pure): parses `tameki://add?amount=&currency=&kind=&merchant=&category=&account=&to_account=&date=&note=&tags=&save=` into a `TransactionDraft` + `save: Boolean`; rejects malformed input with a reason.
- `CategoryMatcher` (pure): maps a free-text hint ("Groceries", "spesa", "supermarket") to a category id via names, synonyms (IT/EN) and history of merchant→category.

## AI exchange format v1
The single contract between the app and any chatbot/agent/automation. Documented in `docs/ai-format.md` with a JSON Schema at `docs/ai-format.schema.json` (generated from tests to stay in sync).
```json
{ "tameki": 1,
  "transactions": [{ "date": "2026-11-18", "time": "13:05", "kind": "expense", "amount": "12.50", "currency": "EUR",
                     "merchant": "Esselunga", "category": "Groceries", "account": "Card", "note": "", "tags": [],
                     "items": [{ "name": "Latte", "amount": "1.29", "quantity": 1 }] }],
  "subscriptions": [{ "name": "Netflix", "amount": "13.99", "currency": "EUR", "cycle": "1 month", "next_date": "2026-12-01",
                      "trial_ends_on": null, "category": "Entertainment", "cancel_url": null }] }
```
- `AiExchangeFormat.parse(text): AiImportResult` is lenient: strips Markdown code fences and prose around the first JSON object, accepts numbers or strings for amounts, comma decimals, missing currency (= base), missing date (= today). Returns parsed drafts plus a list of per-item `Problem(path, message)`; never throws.
- `AiPrompts` builds prompts (IT/EN by app locale) embedding the user's category and account names and the schema: `receiptExtraction()`, `naturalLanguageEntry()`, `subscriptionDiscovery()` (paste bank statement → subscriptions), `monthReview(summary: MonthSummary)` (Markdown export of the month with totals, categories, subscriptions, insights, asking the chatbot for advice).

## Repositories (interfaces in core:model, Room implementations in core:data)
`AccountRepository`, `CategoryRepository`, `TransactionRepository` (paged/filtered flows: period, account, category, text, tag, source), `RecurringRepository`, `BudgetRepository`, `GoalRepository`, `ReceiptRepository`, `InboxRepository`, `SettingsRepository` (base currency, lock, theme, notification capture allowlist, silent automation saves, insight rules). All reads are `Flow`, writes `suspend`.

## Services (interfaces in core:model or scan:api)
`ReceiptReader { suspend fun read(imagePath: String): ReceiptReadResult }` chained: Gemini Nano Prompt API (image+text, JSON output) → ML Kit OCR + `ReceiptTextParser`. `ReminderScheduler`, `BackupService` (export/import encrypted archive: JSON + receipts, AES-GCM, key from password via PBKDF2-HMAC-SHA256 310k iterations), `CsvService` (import with column mapping + export).
