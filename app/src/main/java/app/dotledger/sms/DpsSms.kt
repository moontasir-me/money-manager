package app.dotledger.sms


/**
 * SMS sent by a DPS provider itself, e.g. IDLC:
 *  - "BDT 1,000 has been successfully deposited as installment in your IDLC Weekly DPS A/C 0000…1234.
 *     Current Balance is BDT 23,000."
 *  - "Dear Client, maturity amount of BDT 26,400.50 against your IDLC Weekly DPS …"
 * Matched by content, so it works whatever the sender ID is. Only the last 4 digits of the account are kept.
 */
object DpsSms {

    sealed interface Event {
        val provider: String
        val weekly: Boolean?

        data class Installment(
            override val provider: String,
            val amount: Long,
            val balance: Long?,
            override val weekly: Boolean?,
            val accountTail: String?,
        ) : Event

        data class Matured(override val provider: String, val amount: Long, override val weekly: Boolean?, val accountTail: String? = null) : Event
    }

    private const val MONEY = "([0-9][0-9,]*(?:\\.[0-9]{1,2})?)"
    private const val PLAN = "([A-Za-z]+)\\s+(?:(weekly|monthly)\\s+)?DPS"

    private val INSTALLMENT = Regex(
        "(?i)(?:BDT|Tk)\\.?\\s*$MONEY\\s+(?:has\\s+been\\s+)?(?:successfully\\s+)?deposited\\s+as\\s+installment\\s+" +
            "(?:in|to)\\s+your\\s+$PLAN(?:\\s+A/?C\\s*(?:no\\.?)?\\s*[:#]?\\s*([0-9X*]+))?",
    )
    /** "your Weekly DPS A/C 0000… with IDLC has been opened on 23 Nov 2026 with installment of BDT 1,000" – the first installment. */
    private val OPENED = Regex(
        "(?i)your\\s+(?:(weekly|monthly)\\s+)?DPS\\s+A/?C\\s*(?:no\\.?)?\\s*[:#]?\\s*([0-9X*]+)\\s+with\\s+([A-Za-z]+)\\s+has\\s+been\\s+opened\\b" +
            ".*?installment\\s+of\\s+(?:BDT|Tk)\\.?\\s*$MONEY",
    )
    private val BALANCE = Regex("(?i)balance\\s+(?:is\\s+)?(?:BDT|Tk)\\.?\\s*$MONEY")
    private val MATURITY = Regex("(?i)maturity\\s+amount\\s+of\\s+(?:BDT|Tk)\\.?\\s*$MONEY\\s+against\\s+your\\s+$PLAN")

    /** Provider notices must also come from that provider, not from a personal SMS sender. */
    fun trustedSender(sender: String, provider: String): Boolean {
        val name = sender.filter { it.isLetterOrDigit() }.uppercase()
        val base = provider.uppercase()
        return name in setOf(base, base + "FINANCE", base + "FINANCEPLC")
    }

    fun parse(body: String): Event? {
        val text = body.replace(Regex("\\s+"), " ")
        INSTALLMENT.find(text)?.let { m ->
            val amount = paisa(m.groupValues[1]) ?: return null
            return Event.Installment(
                provider = m.groupValues[2].uppercase(),
                amount = amount,
                balance = BALANCE.find(text, m.range.last)?.groupValues?.get(1)?.let(::paisa),
                weekly = frequency(m.groupValues[3]),
                accountTail = m.groupValues[4].takeLast(4).ifEmpty { null },
            )
        }
        OPENED.find(text)?.let { m ->
            val amount = paisa(m.groupValues[4]) ?: return null
            return Event.Installment(m.groupValues[3].uppercase(), amount, null, frequency(m.groupValues[1]), m.groupValues[2].takeLast(4))
        }
        MATURITY.find(text)?.let { m ->
            val amount = paisa(m.groupValues[1]) ?: return null
            val tail = Regex("(?i)A/?C\\s*([0-9X*]+)").find(text)?.groupValues?.get(1)?.takeLast(4)
            return Event.Matured(m.groupValues[2].uppercase(), amount, frequency(m.groupValues[3]), tail)
        }
        return null
    }

    /** "IDLC Finance PLC" → "IDLC": the provider key shared by bKash payment SMS and provider SMS. */
    fun providerOf(name: String): String = name.trim().split(Regex("\\s+")).first().uppercase()

    /**
     * Provider of a recorded DPS payment. Statement rows carry the transaction type in front of the
     * name ("DPS Payment · IDLC Finance PLC"), sometimes with the name only on the next line.
     */
    fun providerOf(counterparty: String?, statementText: String?): String =
        WORD.findAll(counterparty.orEmpty() + "\n" + statementText.orEmpty()).map { it.value.uppercase() }
            .firstOrNull { it !in NOT_A_NAME } ?: "DPS"

    private val WORD = Regex("[A-Za-z][A-Za-z&]+")
    private val NOT_A_NAME = setOf("DPS", "PAYMENT", "INSTALLMENT", "INSTALMENT", "DEPOSIT", "WEEKLY", "MONTHLY", "TO", "FOR", "OF", "TRX", "TRXID", "ID")

    private fun frequency(word: String): Boolean? = when (word.lowercase()) {
        "weekly" -> true
        "monthly" -> false
        else -> null
    }

    private fun paisa(s: String): Long? = app.dotledger.model.Money.paisa(s)
}
