package dev.jasper.ishav2.data

import kotlinx.serialization.Serializable
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * One of the user's bank or e-wallet accounts. Bank emails say what moved, never
 * what is left, so a balance is the amount the user read off the bank's own app
 * plus every movement seen after that moment.
 */
@Serializable
data class BankAccount(
    val bank: String,
    val last4: String,
    /** Balance the user entered, or null until they do. */
    val balance: Double? = null,
    val balanceAt: Long = 0,
    /** Removed, or marked "not mine": kept so mail doesn't bring it back. */
    val hidden: Boolean = false
) {
    val id: String get() = accountKey(bank, last4)
}

@Serializable
enum class MovementKind { PAYMENT, TRANSFER_IN, DEPOSIT_PLACED, DEPOSIT_RETURNED, INTEREST }

/** Money moving on an account, read from one bank email. */
@Serializable
data class BankMovement(
    /** Built from the bank's own reference number, so the same event always has the same key. */
    val key: String,
    val kind: MovementKind,
    val bank: String,
    /** Null when the email doesn't name the account. */
    val last4: String? = null,
    /** Positive in, negative out. */
    val amount: Double,
    val at: Long,
    /** Who was paid, or who sent it. */
    val party: String = "",
    val partyLast4: String? = null
)

/** A bank email about money that no rule could read, so a balance may be off. */
@Serializable
data class UnreadBankMail(val id: String, val bank: String, val subject: String, val at: Long)

data class AccountBalance(
    val account: BankAccount,
    /** Null until a starting balance is set. */
    val balance: Double?,
    val lastMovementAt: Long?,
    val unreadMails: Int
)

data class AccountsView(
    val accounts: List<AccountBalance> = emptyList(),
    /** Accounts that sent the user money and may be theirs too. */
    val suggestions: List<BankAccount> = emptyList()
) {
    val total: Double? get() = accounts.mapNotNull { it.balance }.takeIf { it.isNotEmpty() }?.sum()?.let(::centavos)
}

fun centavos(amount: Double): Double = (amount * 100).roundToLong() / 100.0

/** "GoTyme Bank" and "gotyme" are the same bank. */
fun accountKey(bank: String, last4: String): String =
    bank.lowercase(Locale.ROOT).replace(Regex("""\b(bank|philippines|ph|inc)\b|[^a-z0-9]"""), "") + ":" + last4

object BankLedger {

    fun view(data: BudgetData): AccountsView {
        val mine = data.accounts.filterNot { it.hidden }
        val balances = mine.map { account ->
            val moves = data.movements.mapNotNull { move -> effect(move, account, mine)?.let { move.at to it } }
            val unread = data.unreadBankMail.count { it.at > account.balanceAt && accountKey(it.bank, "") == accountKey(account.bank, "") }
            AccountBalance(
                account = account,
                balance = account.balance?.let { start ->
                    centavos(start + moves.filter { it.first > account.balanceAt }.sumOf { it.second })
                },
                lastMovementAt = moves.maxOfOrNull { it.first },
                unreadMails = unread
            )
        }
        val known = data.accounts.map { it.id }.toSet()
        val suggestions = data.movements
            .filter { it.kind == MovementKind.TRANSFER_IN && it.partyLast4 != null }
            .map { BankAccount(it.party, it.partyLast4.orEmpty()) }
            .distinctBy { it.id }
            .filterNot { it.id in known }
        return AccountsView(balances, suggestions)
    }

    /**
     * What [move] does to [account], or null if nothing. A transfer between two of
     * the user's accounts arrives as one email from the receiving bank; the
     * sending account goes down by the same amount.
     */
    private fun effect(move: BankMovement, account: BankAccount, mine: List<BankAccount>): Double? = when {
        move.last4 != null && accountKey(move.bank, move.last4) == account.id -> move.amount
        move.last4 == null && mine.filter { accountKey(it.bank, "") == accountKey(move.bank, "") }.singleOrNull() == account -> move.amount
        move.partyLast4 != null && accountKey(move.party, move.partyLast4) == account.id -> -move.amount
        else -> null
    }

    /**
     * Adds what is new in [movements] to [data]; anything already seen is skipped,
     * so running this twice on the same emails changes nothing. Payments also
     * become expenses, unless the user already logged the same one by hand.
     * @return the new data and the expenses that were added.
     */
    fun merge(
        data: BudgetData,
        movements: List<BankMovement>,
        unread: List<UnreadBankMail> = emptyList(),
        readIds: Set<String> = emptySet(),
        at: Long = System.currentTimeMillis()
    ): Pair<BudgetData, List<Transaction>> {
        val seen = data.movements.map { it.key }.toSet()
        val fresh = movements.distinctBy { it.key }.filterNot { it.key in seen }.sortedBy { it.at }

        val accounts = data.accounts.toMutableList()
        for (move in fresh) {
            val last4 = move.last4 ?: continue
            if (accounts.none { it.id == accountKey(move.bank, last4) }) accounts += BankAccount(move.bank, last4)
        }

        val transactions = data.transactions.toMutableList()
        val added = mutableListOf<Transaction>()
        for (move in fresh.filter { it.kind == MovementKind.PAYMENT }) {
            val expense = Transaction(
                type = TxType.EXPENSE,
                amount = -move.amount,
                category = BudgetCategories.guess(move.party),
                note = "${move.party} · ${move.bank}",
                at = move.at,
                mailKey = move.key
            )
            val manual = transactions.indexOfFirst { it.mailKey == null && samePurchase(expense, it) }
            if (manual >= 0) {
                transactions[manual] = transactions[manual].copy(mailKey = move.key, confirmed = true)
            } else {
                transactions += expense
                added += expense
            }
        }

        return data.copy(
            transactions = transactions,
            accounts = accounts,
            movements = data.movements + fresh,
            unreadBankMail = (data.unreadBankMail + unread).distinctBy { it.id }.filterNot { it.id in readIds }.takeLast(100),
            bankSyncedAt = at
        ) to added
    }

    /**
     * Adds an entry the user logged by hand. If the bank email for the same
     * purchase got there first, that entry takes the user's category and note
     * instead of a second one appearing. Each email can absorb only one entry.
     */
    fun addManual(data: BudgetData, entry: Transaction): BudgetData {
        val index = data.transactions.indexOfFirst { it.mailKey != null && !it.confirmed && samePurchase(it, entry) }
        if (index < 0) return data.copy(transactions = data.transactions + entry)
        val mail = data.transactions[index]
        val merged = entry.copy(
            at = mail.at,
            note = entry.note.ifBlank { mail.note },
            mailKey = mail.mailKey,
            confirmed = true
        )
        return data.copy(transactions = data.transactions.toMutableList().also { it[index] = merged })
    }

    /** Same amount, at most a day apart, and nothing about it says it was something else. */
    private fun samePurchase(mail: Transaction, manual: Transaction): Boolean {
        if (manual.type != TxType.EXPENSE || abs(mail.amount - manual.amount) >= 0.005) return false
        if (abs(mail.date.toEpochDay() - manual.date.toEpochDay()) > 1) return false
        val merchant = mail.note.substringBefore(" · ")
        return manual.category == mail.category || manual.category == "Other" ||
            merchant.isNotBlank() && manual.note.contains(merchant, ignoreCase = true)
    }
}
