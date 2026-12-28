package dev.jasper.ishav2.net

import dev.jasper.ishav2.data.BankLedger
import dev.jasper.ishav2.data.BudgetData
import dev.jasper.ishav2.data.BudgetStore
import dev.jasper.ishav2.data.MovementKind
import dev.jasper.ishav2.data.Transaction
import dev.jasper.ishav2.data.TxType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId

/** Wording copied from real alerts; names, digits and references are made up. */
class BankMailTest {
    private val sender = BankMailParser.MARIBANK_SENDER

    private fun mail(id: String, text: String, from: String = sender) = BankMail(id, from, "Subject", text, at("20 12:00"))

    private fun at(dayTime: String): Long {
        val (day, time) = dayTime.split(" ")
        return LocalDateTime.parse("2026-12-${day}T$time").atZone(ZoneId.of("Asia/Manila")).toInstant().toEpochMilli()
    }

    private fun payment(id: String, amount: String, time: String, ref: String) = mail(
        id,
        "| Dear JUAN CRUZ , Your payment request has been processed successfully. Transaction Time: $time Paid from: JUAN CRUZ - " +
            "Account ending in 1111 Paid to:Shopee - juan01 Payment amount: ₱ $amount Payment fee: ₱ 0.00 Reference No: $ref Please keep this email |"
    )

    private fun transfer(id: String, amount: String, time: String) = mail(
        id,
        "Dear JUAN C., You have received a funds transfer to your account. Transaction time: $time Transfer from: GoTyme Bank - 2222 " +
            "Transfer to: JUAN C. - 1111 Transfer amount: PHP $amount Reference No: 555 Please save this email"
    )

    private val placed = mail(
        "p", "You have made an Upfront Time Deposit placement of PHP 1000.00 from your Account ending 1111 Upfront Time Deposit Reference Number: " +
            "TD1-3 Transaction Time: 18 Dec 2026 10:29 Amount: PHP 1000.00 Upfront Interest Earned: PHP 2.46 Time Deposit Term: 1-month"
    )
    private val interest = mail(
        "i", "Your Time Deposit Placement was successful. The upfront interest amount will be credited to your account ending 1111. Upfront Time " +
            "Deposit Reference Number: TD1-3 Transaction Time: 18 Dec 2026 10:30 Amount: PHP 2.46 Time Deposit Term: 1-month"
    )
    private val returned = mail(
        "r", "We have processed the early termination of your 1-month Upfront Time Deposit on 19 Dec 2026 21:03. PHP 996.92 has been returned to " +
            "your account. Upfront Time Deposit Reference Number: TD1-3 Transaction Time: 19 Dec 2026 21:03 Amount: PHP 996.92"
    )
    private val renewed = mail(
        "n", "Your Upfront Time Deposit have matured and automatically renewed according to the maturity instructions you selected. " +
            "Upfront Time Deposit Reference Number: TD1-3 Amount: PHP 1000.00"
    )

    private fun BudgetData.apply(vararg mails: BankMail): BudgetData {
        val result = BankMailParser.parseAll(mails.toList())
        return BankLedger.merge(this, result.movements, result.unread, result.readIds).first
    }

    private fun BudgetData.withBalance(bank: String, last4: String, amount: Double, at: Long) = copy(
        accounts = accounts.filterNot { it.last4 == last4 } + dev.jasper.ishav2.data.BankAccount(bank, last4, amount, at)
    )

    private fun BudgetData.balance(last4: String) = BankLedger.view(this).accounts.first { it.account.last4 == last4 }.balance

    @Test
    fun readsPaymentsAndTransfers() {
        val paid = BankMailParser.parse(payment("a", "1,384.50", "20 Dec 2026 09:06", "R1"))!!.single()
        assertEquals(-1384.5, paid.amount, 0.0)
        assertEquals("1111", paid.last4)
        assertEquals("Shopee", paid.party)
        assertEquals(at("20 09:06"), paid.at)

        val moved = BankMailParser.parse(transfer("b", "2500.00", "20 Dec 2026 10:27"))!!.single()
        assertEquals(MovementKind.TRANSFER_IN, moved.kind)
        assertEquals(2500.0, moved.amount, 0.0)
        assertEquals("GoTyme Bank" to "2222", moved.party to moved.partyLast4)
    }

    @Test
    fun readsHtmlBodies() {
        val html = "<html><body><p>Your payment request has been processed successfully.</p>Transaction Time: 20 Dec 2026 09:06<br>" +
            "Paid from: JUAN CRUZ - Account ending in 1111<br>Paid to:Shopee&nbsp;- juan01<br>Payment amount: ₱ 99.00<br>" +
            "Payment fee: ₱ 1.00<br>Reference No: R9</body></html>"
        val paid = BankMailParser.parse(mail("h", html))!!.single()
        assertEquals(-100.0, paid.amount, 0.0)
        assertEquals("Shopee", paid.party)
    }

    @Test
    fun sameEmailsTwiceChangeNothing() {
        val mails = arrayOf(payment("a", "384.00", "20 Dec 2026 09:06", "R1"), transfer("b", "50.00", "20 Dec 2026 10:00"), placed, returned)
        val once = BudgetData().apply(*mails)
        val twice = once.apply(*mails).apply(payment("resent", "384.00", "20 Dec 2026 09:06", "R1"))
        assertEquals(once.movements, twice.movements)
        assertEquals(1, twice.transactions.size)
        assertEquals("Shopping", twice.transactions.single().category)
        assertEquals(1, twice.accounts.size)
    }

    @Test
    fun samePriceTwiceIsTwoPurchases() {
        val data = BudgetData().apply(payment("a", "100.00", "20 Dec 2026 09:06", "R1"), payment("b", "100.00", "20 Dec 2026 09:06", "R2"))
        assertEquals(2, data.transactions.size)
    }

    @Test
    fun handLoggedPurchaseIsMatchedInEitherOrder() {
        val mail = payment("a", "384.00", "20 Dec 2026 09:06", "R1")
        val byHand = Transaction(type = TxType.EXPENSE, amount = 384.0, category = "Shopping", note = "phone case", at = at("20 20:00"))

        val handFirst = BudgetData(transactions = listOf(byHand)).apply(mail)
        assertEquals("phone case", handFirst.transactions.single().note)

        val mailFirst = BankLedger.addManual(BudgetData().apply(mail), byHand)
        assertEquals("phone case", mailFirst.transactions.single().note)
        assertEquals(byHand.id, mailFirst.transactions.single().id)

        // One email only ever stands for one purchase.
        assertEquals(2, BankLedger.addManual(mailFirst, byHand.copy(id = "other")).transactions.size)
        // Same price, clearly something else.
        val food = byHand.copy(category = "Food", note = "dinner")
        assertEquals(2, BankLedger.addManual(BudgetData().apply(mail), food).transactions.size)
    }

    @Test
    fun deletedExpenseStaysDeleted() = runBlocking {
        val file = File.createTempFile("budget", ".json").also { it.delete() }
        val store = BudgetStore(file)
        val found = BankMailParser.parseAll(listOf(payment("a", "384.00", "20 Dec 2026 09:06", "R1"))).movements
        store.applyBankMail(found, emptyList())
        store.delete(store.data.value.transactions.single().id)
        // Survives an app restart too.
        val reopened = BudgetStore(file)
        reopened.applyBankMail(found, emptyList())
        assertTrue(reopened.data.value.transactions.isEmpty())
        file.delete()
        Unit
    }

    @Test
    fun balanceStartsFromWhatTheUserEntered() {
        var data = BudgetData().apply(payment("a", "384.00", "20 Dec 2026 09:06", "R1"))
        assertNull(data.balance("1111"))
        data = data.withBalance("MariBank", "1111", 1000.0, at("20 09:30"))
        assertEquals(1000.0, data.balance("1111")!!, 0.0)
        data = data.apply(payment("b", "100.10", "20 Dec 2026 11:00", "R2"), transfer("c", "50.00", "20 Dec 2026 12:00"))
        assertEquals(949.9, data.balance("1111")!!, 0.0)
        assertEquals("GoTyme Bank", BankLedger.view(data).suggestions.single().bank)
    }

    @Test
    fun ownTransferMovesBothAccountsAndIsNotIncome() {
        val data = BudgetData()
            .withBalance("MariBank", "1111", 100.0, at("20 08:00"))
            .withBalance("GoTyme", "2222", 3000.0, at("20 08:00"))
            .apply(transfer("c", "2500.00", "20 Dec 2026 12:00"))
        assertEquals(2600.0, data.balance("1111")!!, 0.0)
        assertEquals(500.0, data.balance("2222")!!, 0.0)
        assertEquals(3100.0, BankLedger.view(data).total!!, 0.0)
        assertTrue(data.transactions.isEmpty())
        assertTrue(BankLedger.view(data).suggestions.isEmpty())
    }

    @Test
    fun timeDepositMovesBalanceButIsNotSpending() {
        val data = BudgetData().withBalance("MariBank", "1111", 1500.0, at("18 08:00")).apply(placed, interest, returned, renewed)
        // 1500 - 1000 + 2.46 (reported by two emails, counted once) + 996.92
        assertEquals(1499.38, data.balance("1111")!!, 0.0)
        assertTrue(data.transactions.isEmpty())
        assertTrue(data.unreadBankMail.isEmpty())
    }

    @Test
    fun ignoresImpostorsAndFlagsUnknownFormats() {
        assertEquals("evil@x.com", BankMailSync.address("alerts@maribank.com.ph <evil@x.com>"))
        val fake = payment("f", "9999.00", "20 Dec 2026 09:06", "R1").copy(sender = "evil@x.com")
        val unknown = mail("u", "Your card was used. Transaction Time: 20 Dec 2026 13:00 Amount: PHP 75.00")
        val data = BudgetData().withBalance("MariBank", "1111", 100.0, at("20 08:00")).apply(fake, unknown, unknown)
        assertTrue(data.movements.isEmpty())
        assertEquals(1, BankLedger.view(data).accounts.single().unreadMails)
    }

    @Test
    fun cutOffEmailIsFlaggedThenReadOnceComplete() {
        val whole = payment("a", "384.00", "20 Dec 2026 09:06", "R1")
        val cut = whole.copy(text = whole.text.substringBefore(" - juan01"))
        assertNull(BankMailParser.parse(cut))
        val flagged = BudgetData().apply(cut)
        assertEquals(1, flagged.unreadBankMail.size)
        assertNull(BankMailParser.parse(placed.copy(text = placed.text.substringBefore("Transaction Time"))))
        val fixed = flagged.apply(whole)
        assertTrue(fixed.unreadBankMail.isEmpty())
        assertEquals(1, fixed.transactions.size)
        val one = ComposioJson.parse("""{"data":{"results":[{"response":{"data":{"messageId":"a","messageText":"full"}}}]}}""")
        assertEquals("full", ComposioJson.findText(one, setOf("messageText")))
    }

    @Test
    fun readsComposioMessages() {
        val raw = """{"successful":true,"data":{"results":[{"response":{"successful":true,"data":{"messages":[{"messageId":"m1",
            "sender":"MariBank PH Alerts <alerts@maribank.com.ph>","subject":"S","messageText":"hello","messageTimestamp":"2026-12-20T01:06:42Z"}]}}}]}}"""
        val mail = BankMailSync.parseMails(ComposioJson.parse(raw)).single()
        assertEquals(listOf("m1", sender, "hello"), listOf(mail.id, mail.sender, mail.text))
    }

    @Test
    fun opensBudgetsSavedByOlderVersions() {
        val file = File.createTempFile("budget", ".json")
        file.writeText("""{"currency":"₱","transactions":[{"id":"x","type":"EXPENSE","amount":5.0,"category":"Food","note":"","at":1}],"budgets":{"Food":10.0}}""")
        val data = BudgetStore(file).data.value
        assertEquals(1, data.transactions.size)
        assertTrue(data.accounts.isEmpty())
        file.delete()
    }
}
