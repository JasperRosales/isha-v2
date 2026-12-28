package dev.jasper.ishav2.net

import dev.jasper.ishav2.data.BankMovement
import dev.jasper.ishav2.data.MovementKind
import dev.jasper.ishav2.data.UnreadBankMail
import dev.jasper.ishav2.data.centavos
import dev.jasper.ishav2.net.ComposioJson.obj
import dev.jasper.ishav2.net.ComposioJson.str
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jsoup.Jsoup
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class BankMail(val id: String, val sender: String, val subject: String, val text: String, val receivedAt: Long)

data class BankMailResult(
    val movements: List<BankMovement>,
    val unread: List<UnreadBankMail>,
    /** Every email that was understood, so earlier failures on it can be forgotten. */
    val readIds: Set<String> = emptySet()
)

/** Reads transaction emails from known banks. Fixed rules only: no model sees them. */
class BankMailSync(private val calls: ComposioCalls) {

    /** @param known ids already found unreadable, not worth fetching one by one again. */
    suspend fun fetch(known: Set<String> = emptySet()): BankMailResult {
        val mails = parseMails(
            calls.run(
                GmailSync.FETCH_EMAILS,
                buildJsonObject {
                    put("query", QUERY)
                    put("max_results", 50)
                    // The amount sits below the preview's cut-off, so the whole text is needed.
                    put("verbose", true)
                    put("include_payload", false)
                    put("include_spam_trash", true)
                    put("user_id", "me")
                }
            )
        )
        // Some Composio versions only list a shortened text: get the full one where it matters.
        return BankMailParser.parseAll(
            mails.map { if (it.id !in known && BankMailParser.parse(it) == null) fullMail(it) else it }
        )
    }

    private suspend fun fullMail(mail: BankMail): BankMail = try {
        val data = calls.run(FETCH_ONE, buildJsonObject {
            put("message_id", mail.id)
            put("format", "full")
            put("user_id", "me")
        })
        ComposioJson.findText(data, setOf("messageText", "message_text"))?.let { mail.copy(text = it) } ?: mail
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        mail
    }

    companion object {
        private val FETCH_ONE = listOf("GMAIL_FETCH_MESSAGE_BY_MESSAGE_ID")

        /** Trash is included because bank alerts are often deleted unread; spam never is. */
        const val QUERY = "from:${BankMailParser.MARIBANK_SENDER} newer_than:30d in:anywhere -in:spam"

        fun parseMails(element: JsonElement): List<BankMail> =
            ComposioJson.findArray(element, setOf("messages", "emails")).orEmpty().mapNotNull { node ->
                val obj = ComposioJson.unwrap(node) as? JsonObject ?: return@mapNotNull null
                BankMail(
                    id = obj.str("messageId", "message_id", "id") ?: return@mapNotNull null,
                    sender = address(obj.str("sender", "from").orEmpty()),
                    subject = obj.str("subject") ?: obj.obj("preview")?.str("subject").orEmpty(),
                    text = obj.str("messageText", "message_text", "body")
                        ?: obj.obj("preview")?.str("body") ?: obj.str("snippet").orEmpty(),
                    receivedAt = GmailSync.parseTime(obj.str("messageTimestamp", "internalDate", "date", "timestamp"))
                )
            }

        /** "MariBank <alerts@x.ph>" → "alerts@x.ph"; the display name can say anything, so it is ignored. */
        fun address(raw: String): String =
            (if ('<' in raw) raw.substringAfterLast('<').substringBefore('>') else raw).trim().lowercase(Locale.ROOT)
    }
}

object BankMailParser {
    const val MARIBANK_SENDER = "alerts@maribank.com.ph"
    private const val BANK = "MariBank"
    private val MANILA = ZoneId.of("Asia/Manila")
    private val WHEN = DateTimeFormatter.ofPattern("d MMM yyyy HH:mm", Locale.ENGLISH)

    private const val MONEY = """(?:₱|PHP)\s*(\d[\d,]*(?:\.\d+)?)"""
    private val IC = RegexOption.IGNORE_CASE
    private val ANY_MONEY = Regex(MONEY, IC)
    private val TIME = Regex("""Transaction time:\s*(\d{1,2} \w{3} \d{4} \d{2}:\d{2})""", IC)
    private val REF = Regex("""Reference (?:No|Number):\s*([\w-]+)""", IC)

    /** Openings of the emails handled below, recognisable even when the rest is cut off. */
    private val MOVES_MONEY = Regex(
        """payment request has been processed|received a funds transfer|Time Deposit placement of|interest amount will be credited|early termination of your""", IC
    )

    private val PAID_FROM = Regex("""Paid from:.*?Account ending in (\d{4})""", IC)
    private val PAID_TO = Regex("""Paid to:\s*(.+?)\s*Payment amount:\s*$MONEY""", IC)
    private val FEE = Regex("""Payment fee:\s*$MONEY""", IC)

    private val TRANSFER = Regex(
        """Transfer from:\s*(.+?) - (\d{4}) Transfer to:.*? - (\d{4}) Transfer amount:\s*$MONEY""", IC
    )
    private val PLACED = Regex("""Time Deposit placement of $MONEY from your Account ending (\d{4})""", IC)
    private val INTEREST_EARNED = Regex("""Interest Earned:\s*$MONEY""", IC)
    private val INTEREST = Regex("""interest amount will be credited to your account ending (\d{4}).*?\bAmount:\s*$MONEY""", IC)
    private val RETURNED = Regex("""$MONEY has been returned to your account""", IC)

    fun parseAll(mails: List<BankMail>): BankMailResult {
        val movements = mutableListOf<BankMovement>()
        val unread = mutableListOf<UnreadBankMail>()
        val readIds = mutableSetOf<String>()
        for (mail in mails) {
            if (mail.sender != MARIBANK_SENDER) continue
            val found = parse(mail)
            when {
                found == null -> unread += UnreadBankMail(mail.id, BANK, mail.subject, mail.receivedAt)
                else -> {
                    movements += found
                    readIds += mail.id
                }
            }
        }
        return BankMailResult(movements, unread, readIds)
    }

    /**
     * Movements in [mail]; empty if it moves no money, null if it seems to but can't
     * be read in full. A movement always needs the bank's own time and reference:
     * guessing either would give the same event two different keys.
     */
    fun parse(mail: BankMail): List<BankMovement>? {
        val raw = if (Regex("<[a-zA-Z!/]").containsMatchIn(mail.text)) Jsoup.parse(mail.text).text() else mail.text
        val text = raw.replace(Regex("""[\s\u00A0]+"""), " ").trim()
        // A renewal keeps the money where it is; mail without an amount moves nothing.
        if (text.contains("automatically renewed", ignoreCase = true)) return emptyList()
        if (!MOVES_MONEY.containsMatchIn(text) && !(ANY_MONEY.containsMatchIn(text) && (TIME.containsMatchIn(text) || REF.containsMatchIn(text)))) {
            return emptyList()
        }
        val at = TIME.find(text)?.let { match ->
            runCatching { LocalDateTime.parse(match.groupValues[1], WHEN).atZone(MANILA).toInstant().toEpochMilli() }.getOrNull()
        } ?: return null
        val ref = REF.find(text)?.groupValues?.get(1) ?: return null

        fun key(kind: MovementKind, amount: Double, time: String = (at / 60_000).toString()): String =
            "$BANK|$kind|$ref|$time|${String.format(Locale.US, "%.2f", amount)}"

        // Interest can be reported by both the placement email and its own, so it is keyed by day.
        fun interest(amount: Double, last4: String) = BankMovement(
            key = key(MovementKind.INTEREST, amount, Instant.ofEpochMilli(at).atZone(MANILA).toLocalDate().toString()),
            kind = MovementKind.INTEREST, bank = BANK, last4 = last4, amount = amount, at = at, party = "Interest"
        )

        PAID_TO.find(text)?.let { paid ->
            val last4 = PAID_FROM.find(text)?.groupValues?.get(1) ?: return null
            val total = centavos((money(paid.groupValues[2]) ?: return null) + (FEE.find(text)?.let { money(it.groupValues[1]) } ?: 0.0))
            if (total <= 0) return null
            return listOf(
                BankMovement(
                    key = key(MovementKind.PAYMENT, total), kind = MovementKind.PAYMENT, bank = BANK, last4 = last4,
                    amount = -total, at = at, party = paid.groupValues[1].substringBefore(" - ").trim().take(40)
                )
            )
        }
        if (text.contains("You have received a funds transfer", ignoreCase = true)) {
            val (from, fromLast4, toLast4, value) = TRANSFER.find(text)?.destructured ?: return null
            val amount = money(value) ?: return null
            return listOf(
                BankMovement(
                    key = key(MovementKind.TRANSFER_IN, amount), kind = MovementKind.TRANSFER_IN, bank = BANK,
                    last4 = toLast4, amount = amount, at = at, party = from.trim().take(40), partyLast4 = fromLast4
                )
            )
        }
        PLACED.find(text)?.let { placed ->
            val amount = money(placed.groupValues[1]) ?: return null
            val last4 = placed.groupValues[2]
            val out = BankMovement(
                key = key(MovementKind.DEPOSIT_PLACED, amount), kind = MovementKind.DEPOSIT_PLACED, bank = BANK,
                last4 = last4, amount = -amount, at = at, party = "Time deposit"
            )
            val earned = INTEREST_EARNED.find(text)?.let { money(it.groupValues[1]) }?.takeIf { it > 0 }
            return listOfNotNull(out, earned?.let { interest(it, last4) })
        }
        INTEREST.find(text)?.let { found ->
            return listOf(interest(money(found.groupValues[2]) ?: return null, found.groupValues[1]))
        }
        RETURNED.find(text)?.let { found ->
            val amount = money(found.groupValues[1]) ?: return null
            return listOf(
                BankMovement(
                    key = key(MovementKind.DEPOSIT_RETURNED, amount), kind = MovementKind.DEPOSIT_RETURNED, bank = BANK,
                    amount = amount, at = at, party = "Time deposit"
                )
            )
        }
        return null
    }

    private fun money(text: String): Double? = text.replace(",", "").toDoubleOrNull()
}
