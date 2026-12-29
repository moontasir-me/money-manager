package app.dotledger.sms

import app.dotledger.model.Account
import app.dotledger.model.Direction
import java.time.LocalDate

/** Special transaction kinds that also update loans / DPS. */
enum class TxnTag { LOAN_IN, LOAN_REPAY, DPS }

sealed interface ParseResult {
    /** Sender is not one of the tracked accounts. */
    data object NotTracked : ParseResult

    /** OTP / verification code. Dropped without being stored anywhere. */
    data object Otp : ParseResult

    /** From a tracked sender, but no transaction or balance could be read. */
    data class Unmatched(val account: Account) : ParseResult

    data class BalanceOnly(val account: Account, val balance: Long) : ParseResult

    data class Transaction(
        val account: Account,
        val direction: Direction,
        val amount: Long,
        val fee: Long,
        val balance: Long?,
        val counterparty: String?,
        val trxId: String?,
        val tag: TxnTag? = null,
    ) : ParseResult

    /** "You have received Loan of Tk X from Y … first repayment of TK Z is due on D" – a loan, not money movement. */
    data class LoanNotice(
        val account: Account,
        val lender: String,
        val principal: Long,
        val installment: Long,
        val firstDue: LocalDate,
    ) : ParseResult

    /** "Tk X will be deducted … as Loan instalment on D" – announces a due date; no money has moved. */
    data class LoanDue(val account: Account, val amount: Long, val due: LocalDate) : ParseResult
}

/**
 * Pattern-based reader for Bangladeshi bank / MFS / operator SMS.
 * All money values are in paisa (1 Tk = 100).
 * Pure Kotlin so it is unit-tested on the JVM (see SmsParserTest).
 */
object SmsParser {

    internal enum class Kind { MAIN, BALANCE, FEE, SKIP }
    internal data class Amount(val value: Long, val start: Int, val end: Int, val kind: Kind)

    private const val NUM = "([0-9][0-9,]*(?:\\.[0-9]{1,2})?)"
    private val PREFIX = Regex("(?i)(?:\\b(?:tk|bdt|taka)|৳)\\s*[.:]?\\s*$NUM")
    private val SUFFIX = Regex("(?i)(?<![\\w.,])$NUM\\s*(?:tk|taka|bdt)\\b")

    private val BAL_KW = Regex("(?i)\\b(balance|bal|avl|available|avail|current|curr|closing|remaining|ledger|c/b)\\b|ব্যালেন্স|ব্যালান্স")
    private val FEE_KW = Regex("(?i)\\b(fee|fees|charge|charges|vat|commission)\\b")
    private val SKIP_KW = Regex("(?i)\\b(limit|due|minimum|min|outstanding|upto|up\\s+to)\\b")

    private class Kw(val re: Regex, val dir: Direction?)

    /** ASCII words get word boundaries; Bangla words can't use \\b in Java regex. */
    private fun kw(dir: Direction?, vararg words: String) = words.map { w ->
        val body = w.replace(" ", "\\s+")
        Kw(Regex(if (w.all { it.code < 128 }) "(?i)\\b$body\\b" else body), dir)
    }

    /** Explicit bank verbs win over anything else nearby, e.g. "debited (Add Money) by Tk 1,200". */
    private val STRONG_KWS: List<Kw> =
        kw(Direction.OUT, "debited", "withdrawn") + kw(Direction.IN, "credited", "deposited")

    /** dir == null means "recharge": incoming for the phone account, outgoing everywhere else. */
    private val DIR_KWS: List<Kw> =
        kw(
            Direction.OUT,
            "debited", "debit of", "withdrawn", "withdrawal", "withdraw", "cash out", "cash-out",
            "cashout", "send money", "sent", "payment", "paid", "purchase", "purchased", "spent",
            "deducted", "transferred to", "transfer to", "fund transfer", "bill pay", "pay bill",
            "pos", "e-com", "ecom", "atm", "from your a/c", "from your ac", "from your account",
            "from your card", "from a/c", "charged", "repayment", "repaid", "repay", "installment", "auto debit",
            "কাটা হয়েছে", "কাটা",
        ) + kw(
            Direction.IN,
            "received", "credited", "credit of", "deposited", "deposit", "cash in", "cash-in",
            "cashin", "cashback", "refund", "refunded", "reversed", "reversal", "add money",
            "added", "remittance", "salary", "interest", "to your a/c", "to your account",
            "into your", "received a payment", "payment received", "জমা হয়েছে",
        ) + kw(null, "recharge", "recharged", "mobile recharge", "রিচার্জ")

    private val MARKER = Regex(
        "(?i)\\b(successful|successfully|success|debited|credited|withdrawn|received|deposited|paid|repaid|" +
            "purchased|deducted|recharged|transferred|sent|refunded|reversed|charged|added)\\b|কাটা হয়েছে|সফল|জমা হয়েছে",
    )
    private val TRX = Regex(
        "(?i)\\b(?:trx\\s*id|txn\\s*id|trxid|txnid|tran\\s*id|transaction\\s*id)\\s*(?:no\\.?|is)?\\s*[:.#-]?\\s*([a-z0-9]{6,})",
    )

    // ---------- OTP ----------
    private val OTP_WORD = Regex(
        "(?i)\\b(otp|one[- ]?time\\s+(?:password|passcode|pin|code)|verification\\s+code|verify\\s+code|" +
            "security\\s+code|passcode|authentication\\s+code|auth\\s+code|login\\s+code|" +
            "confirmation\\s+code|activation\\s+code|secret\\s+code)\\b",
    )
    private val CODE_IS = Regex("(?i)\\b(?:code|pin)\\s*(?:is|:)\\s*[0-9]{4,8}\\b")
    private val DISCLAIMER = Regex(
        "(?i)(never|do not|don't|dont|not to)\\s+(share|disclose|tell|give)|will never ask|won't ask|never ask",
    )
    private val SENTENCE_SPLIT = Regex("(?<=[.!?])\\s+")

    /**
     * True when the message is itself an OTP. Bank alerts often end with
     * "Never share your OTP" – those disclaimer sentences are ignored so the
     * real transaction is still read.
     */
    fun isOtp(body: String): Boolean {
        val normalized = app.dotledger.model.Money.normalizeDigits(body)
        if (Regex("(?i)\\b(?:otp|code|pin)\\s*(?:is|:|-)?\\s*[0-9]{4,8}\\b|\\b[0-9]{4,8}\\s+(?:is\\s+your\\s+)?otp\\b").containsMatchIn(normalized)) return true
        val kept = normalized.split(SENTENCE_SPLIT).filterNot { DISCLAIMER.containsMatchIn(it) }.joinToString(" ")
        return OTP_WORD.containsMatchIn(kept) || CODE_IS.containsMatchIn(kept)
    }

    /** Stricter check used before storing anything raw: any OTP mention at all. */
    fun mentionsOtp(body: String) = OTP_WORD.containsMatchIn(body) || CODE_IS.containsMatchIn(body)

    // ---------- sender ----------
    private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    fun accountFor(sender: String, senders: Map<Account, List<String>>): Account? {
        val s = norm(sender)
        if (s.isEmpty()) return null
        for (acc in Account.smsAccounts) {
            for (key in senders[acc].orEmpty()) {
                val k = norm(key)
                if (k.isEmpty()) continue
                if (s == k) return acc
                // Preserve separated labels such as "EBL ALERT", not arbitrary "EBLanything".
                val raw = sender.trim().lowercase()
                val alias = key.trim().lowercase()
                if (k.length >= 3 && k.any { it.isLetter() } && raw.startsWith(alias) &&
                    raw.getOrNull(alias.length)?.let { !it.isLetterOrDigit() } == true) return acc
                // Explicit sender formats verified in the user's DBBL screenshots.
                if (acc == Account.DBBL && k == "16216" && s in setOf("01841016216", "8801841016216", "88016216")) return acc
            }
        }
        return null
    }

    // ---------- main entry ----------
    fun parse(sender: String, rawBody: String, senders: Map<Account, List<String>>): ParseResult {
        val account = accountFor(sender, senders) ?: return ParseResult.NotTracked
        val body = app.dotledger.model.Money.normalizeDigits(rawBody).replace(Regex("\\s+"), " ").trim()
        if (body.isEmpty()) return ParseResult.Unmatched(account)
        if (isOtp(body)) return ParseResult.Otp
        return parseBody(account, body)
    }

    private const val N2 = "([0-9][0-9,]*(?:\\.[0-9]{1,2})?)"
    private val LOAN_NOTICE = Regex(
        "(?i)received\\s+loan\\s+of\\s+tk\\.?\\s*$N2\\s+from\\s+(.+?)\\s+in\\s+your.*?" +
            "repayment\\s+of\\s+tk\\.?\\s*$N2\\s+is\\s+due\\s+on\\s+(\\d{1,2})[/-](\\d{1,2})[/-](\\d{2,4})",
    )
    private val LOAN_DUE = Regex(
        "(?i)tk\\.?\\s*$N2\\s+will\\s+be\\s+deducted\\b.*?\\bloan\\s+instal+ment\\s+on\\s+(\\d{1,2})[/-](\\d{1,2})[/-](\\d{2,4})",
    )

    private fun date(day: String, month: String, year: String): LocalDate? = runCatching {
        LocalDate.of(year.toInt().let { if (it < 100) 2000 + it else it }, month.toInt(), day.toInt())
    }.getOrNull()
    private val LOAN = Regex("(?i)\\bloan\\b")
    private val REPAY = Regex("(?i)\\b(repayment|repaid|repay|installment|instalment|emi)\\b")
    private val DPS = Regex("(?i)\\bdps\\b")

    /** Loan / DPS tag from any text (SMS body or statement description). */
    fun tagFor(direction: Direction, text: String): TxnTag? = when {
        direction == Direction.OUT && DPS.containsMatchIn(text) -> TxnTag.DPS
        direction == Direction.OUT && REPAY.containsMatchIn(text) -> TxnTag.LOAN_REPAY
        direction == Direction.IN && LOAN.containsMatchIn(text) -> TxnTag.LOAN_IN
        else -> null
    }

    private val NOT_COMPLETED = Regex("(?i)\\b(?:failed|unsuccessful|declined|pending|cancelled|canceled|rejected|not\\s+successful|could\\s+not|insufficient\\s+(?:funds|balance))\\b")

    private val PAYMENT_KIND = Regex("(?i)\\b(dps|loan|repayment|installment|instalment)\\b")

    /**
     * True when an unreadable SMS still looks like money moved (a TrxID, or a completed DPS / loan
     * payment), so the user is told about it. Offers and failed payments don't count.
     */
    fun looksLikePayment(body: String): Boolean = !mentionsOtp(body) && !isNonCompleted(body) &&
        (TRX.containsMatchIn(body) || PAYMENT_KIND.containsMatchIn(body) && MARKER.containsMatchIn(body) && body.any { it.isDigit() })

    private val FUTURE = Regex(
        "(?i)\\b(?:will|shall)\\s+be\\s+(?:auto(?:matically)?[\\s-]*)?" +
            "(?:deducted|debited|charged|collected|adjusted|realized|withdrawn|credited|deposited|paid|transferred)\\b",
    )

    /** Only announces money that will move later, e.g. "will be deducted on 01/01/2027". */
    private fun isAnnouncement(body: String): Boolean =
        FUTURE.containsMatchIn(body) && !TRX.containsMatchIn(body) && !MARKER.containsMatchIn(FUTURE.replace(body, " "))

    /** No money moved: the message reports a failure or announces something for later. */
    fun isNonCompleted(body: String): Boolean = NOT_COMPLETED.containsMatchIn(body) || isAnnouncement(body)

    fun parseBody(account: Account, body: String): ParseResult {
        LOAN_DUE.find(body)?.takeIf { isAnnouncement(body) }?.let { m ->
            val g = m.groupValues
            val amount = toPaisa(g[1])
            val due = date(g[2], g[3], g[4])
            if (amount != null && amount > 0 && due != null) return ParseResult.LoanDue(account, amount, due)
        }
        // A balance in a failed/pending notice is not evidence that money moved.
        if (isNonCompleted(body)) return ParseResult.Unmatched(account)
        LOAN_NOTICE.find(body)?.let { m ->
            val g = m.groupValues
            val principal = toPaisa(g[1])
            val inst = toPaisa(g[3])
            val due = date(g[4], g[5], g[6])
            if (principal != null && inst != null && inst > 0 && due != null) {
                return ParseResult.LoanNotice(account, g[2].trim().take(40), principal, inst, due)
            }
        }
        val amounts = findAmounts(body)
        val balance = amounts.firstOrNull { it.kind == Kind.BALANCE }?.value
        val fee = amounts.firstOrNull { it.kind == Kind.FEE }?.value ?: 0L
        val main = amounts.firstOrNull { it.kind == Kind.MAIN }
        val trxId = TRX.find(body)?.groupValues?.get(1)?.uppercase()

        if (main != null && main.value > 0) {
            val dir = direction(body, main, account)
            val marked = trxId != null || balance != null || MARKER.containsMatchIn(body)
            if (dir != null && marked) {
                return ParseResult.Transaction(account, dir, main.value, fee, balance, counterparty(body, main), trxId, tagFor(dir, body))
            }
        }
        if (balance != null) return ParseResult.BalanceOnly(account, balance)
        return ParseResult.Unmatched(account)
    }

    /** Reads a balance out of a USSD reply such as "Main Bal: Tk 23.45, valid till ...". */
    fun parseUssd(text: String): Long? {
        val amounts = findAmounts(app.dotledger.model.Money.normalizeDigits(text).replace(Regex("\\s+"), " "))
        return (amounts.firstOrNull { it.kind == Kind.BALANCE } ?: amounts.firstOrNull())?.value
    }

    // ---------- internals ----------
    internal fun findAmounts(body: String): List<Amount> {
        val found = mutableListOf<Amount>()
        for (m in PREFIX.findAll(body)) {
            val v = toPaisa(m.groupValues[1]) ?: continue
            found += Amount(v, m.range.first, m.range.last + 1, Kind.MAIN)
        }
        for (m in SUFFIX.findAll(body)) {
            if (found.any { m.range.first < it.end && m.range.last + 1 > it.start }) continue
            val v = toPaisa(m.groupValues[1]) ?: continue
            found += Amount(v, m.range.first, m.range.last + 1, Kind.MAIN)
        }
        return found.sortedBy { it.start }.map { it.copy(kind = kindOf(body.substring(maxOf(0, it.start - 40), it.start))) }
    }

    private fun toPaisa(s: String): Long? = app.dotledger.model.Money.paisa(s.trimEnd(','))

    private fun kindOf(window: String): Kind {
        val cands = listOfNotNull(
            BAL_KW.findAll(window).lastOrNull()?.let { it to Kind.BALANCE },
            FEE_KW.findAll(window).lastOrNull()?.let { it to Kind.FEE },
            SKIP_KW.findAll(window).lastOrNull()?.let { it to Kind.SKIP },
        )
        val best = cands.maxByOrNull { it.first.range.last } ?: return Kind.MAIN
        // "balance has been debited by Tk 50" – a verb after the keyword means this is the transaction amount.
        val tail = window.substring(best.first.range.last + 1)
        if (DIR_KWS.any { it.re.containsMatchIn(tail) }) return Kind.MAIN
        return best.second
    }

    private fun direction(body: String, main: Amount, account: Account): Direction? =
        nearest(STRONG_KWS, body, main, account) ?: nearest(DIR_KWS, body, main, account)

    private fun nearest(kws: List<Kw>, body: String, main: Amount, account: Account): Direction? {
        var bestDist = Int.MAX_VALUE
        var bestLen = 0
        var bestDir: Direction? = null
        for (k in kws) {
            for (m in k.re.findAll(body)) {
                val dist = when {
                    m.range.last < main.start -> main.start - m.range.last - 1
                    m.range.first >= main.end -> m.range.first - main.end
                    else -> 0
                }
                if (dist > 90) continue
                val len = m.value.length
                if (dist < bestDist || (dist == bestDist && len > bestLen)) {
                    bestDist = dist
                    bestLen = len
                    bestDir = k.dir ?: if (account == Account.PHONE) Direction.IN else Direction.OUT
                }
            }
        }
        return bestDir
    }

    private val BILLER = Regex("(?i)\\b(?:biller|merchant)\\s*(?:name)?\\s*[:\\-]\\s*([^,.;]+)")
    private val CP_START = Regex("(?i)\\b(?:to|from|at|as)\\s+")
    private val PAREN = Regex("(?i)\\b(?:debited|credited)\\s*\\(\\s*([^)]{2,60}?)\\s*\\)")
    private val CP_VALUE = Regex(
        "(?i)^(.+?)(?=\\s*(?:\\bsuccessful|\\bis\\b|\\bwas\\b|\\bhas\\b|\\bon\\s|\\bat\\s+\\d|\\bfee\\b|\\bref\\b|" +
            "\\btrx|\\btxn|\\bbalance|\\bbal\\b|\\bvia\\b|\\bfor\\b|\\bwith\\b|\\busing\\b|\\(|\\.\\s|\\.$|,|;|$))",
    )
    private val DATE_LIKE = Regex("^\\d{1,2}[/.-]\\d{1,2}[/.-]\\d{2,4}")
    private val NOT_CP = Regex("(?i)^(your|you|a/c|ac|acct|account|card|the|this|my)\\b")

    private fun counterparty(body: String, main: Amount): String? {
        BILLER.find(body)?.let { m -> clean(m.groupValues[1])?.let { return it } }
        PAREN.find(body)?.let { m -> clean(m.groupValues[1])?.let { return it } }
        val tail = body.substring(main.end, minOf(body.length, main.end + 140))
        for (s in CP_START.findAll(tail)) {
            val rest = tail.substring(s.range.last + 1)
            val v = CP_VALUE.find(rest)?.groupValues?.get(1)?.trim() ?: continue
            if (v.isEmpty() || NOT_CP.containsMatchIn(v) || DATE_LIKE.containsMatchIn(v)) continue
            clean(v)?.let { return it }
        }
        return null
    }

    private fun clean(s: String): String? = s.trim().trim('.', ',', ':', '-', ' ').take(40).ifBlank { null }
}
