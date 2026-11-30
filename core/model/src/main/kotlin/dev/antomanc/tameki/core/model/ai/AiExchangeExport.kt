package dev.antomanc.tameki.core.model.ai

import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.money.Currencies
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Writes the journal as tameki v1 JSON, the format [AiExchangeFormat] reads, so a JSON export
 * comes back in through the AI import. Accounts and categories are written by name; a transfer
 * keeps its destination as `to_account`, like the CSV export. Every row carries its `id`, and a
 * refund the `refund_of` id of its expense when that expense is exported too. Pure.
 */
object AiExchangeExport {
    private val json = Json { prettyPrint = true }
    private val time = DateTimeFormatter.ofPattern("HH:mm")

    fun transactions(
        transactions: List<Transaction>,
        accountNames: Map<Long, String>,
        categoryNames: Map<Long, String>,
    ): String {
        val exported = transactions.map { it.id }.toSet()
        val root = buildJsonObject {
            put("tameki", AiExchangeFormat.VERSION)
            put(
                "transactions",
                buildJsonArray {
                    for (tx in transactions) {
                        add(
                            buildJsonObject {
                                put("id", tx.id)
                                put("date", tx.occurredAt.toLocalDate().toString())
                                put("time", tx.occurredAt.format(time))
                                put("amount", plainAmount(tx.amount))
                                put("currency", tx.amount.currency.value)
                                tx.chargedAmount?.let { actual ->
                                    put("charged_amount", plainAmount(actual))
                                    put("charged_currency", actual.currency.value)
                                }
                                put("kind", tx.kind.name.lowercase())
                                put("merchant", tx.merchant.orEmpty())
                                put("category", tx.categoryId?.let { categoryNames[it] }.orEmpty())
                                put("account", accountNames[tx.accountId].orEmpty())
                                tx.toAccountId?.let { accountNames[it] }?.let { put("to_account", it) }
                                put("note", tx.note.orEmpty())
                                tx.refundOf?.takeIf { it in exported }?.let { put("refund_of", it) }
                            },
                        )
                    }
                },
            )
        }
        return json.encodeToString(JsonElement.serializer(), root)
    }

    /** "1234.50" for EUR, "1200" for JPY: a dot decimal the importer's parser reads exactly. */
    internal fun plainAmount(money: Money): String {
        val digits = Currencies.fractionDigits(money.currency)
        if (digits == 0) return money.minor.toString()
        var scale = 1L
        repeat(digits) { scale *= 10 }
        val abs = kotlin.math.abs(money.minor)
        val body = "${abs / scale}.${(abs % scale).toString().padStart(digits, '0')}"
        return if (money.minor < 0) "-$body" else body
    }
}
