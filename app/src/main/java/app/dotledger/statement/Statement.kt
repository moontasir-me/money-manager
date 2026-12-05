package app.dotledger.statement

import app.dotledger.model.Account
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import kotlin.math.abs

/**
 * One statement line. [amount] is signed: + money in, − money out; [fee] is a separate charge
 * (bKash's Charge/Fee column). All money in paisa.
 */
data class StmtRow(
    val date: LocalDate,
    val amount: Long,
    val balance: Long?,
    val desc: String,
    val time: LocalTime? = null,
    val trxId: String? = null,
    val fee: Long = 0,
    val uncertain: Boolean = false,
    val lineKey: String? = null,
)

data class Statement(val account: Account?, val rows: List<StmtRow>, val opening: Long?, val closing: Long?, val coverageEnd: LocalDate? = null) {
    /** The month most rows fall in. */
    val month: YearMonth? get() = rows.groupingBy { YearMonth.from(it.date) }.eachCount().maxByOrNull { it.value }?.key

    /** All months the statement covers, oldest first. */
    val months: List<YearMonth> get() = rows.map { YearMonth.from(it.date) }.distinct().sorted()
}

/**
 * Reads bank / bKash statements from plain text (PDF text or CSV). Built against the bKash
 * customer statement (Out / In / Charge-Fee / Balance, time under the date), EBL e-statement
 * (Debits / Credits / Balance, wrapped descriptions) and DBBL online statement (BRN column,
 * split opening-balance line), but kept layout-agnostic: every statement has a running balance,
 * so direction comes from the balance change (allowing for a fee); keywords are only a fallback.
 */
object StatementParser {

    private val MONEY = Regex("(?<![\\d.,])-?(?:\\d{1,3}(?:,\\d{2,3})+|\\d+)\\.\\d{2}(?!\\d)")
    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val D_MON_Y = Regex("(?i)(?<!\\d)(\\d{1,2})[-/. ]?([a-z]{3})[a-z]*[-/., ]*(\\d{2,4})(?!\\d)")
    private val Y_M_D = Regex("\\b(\\d{4})[-/.](\\d{1,2})[-/.](\\d{1,2})\\b")
    private val D_M_Y = Regex("\\b(\\d{1,2})[-/.](\\d{1,2})[-/.](\\d{2,4})\\b")
    private val TIME = Regex("(?i)^\\s*(\\d{1,2}):(\\d{2})(?::(\\d{2}))?\\s*([AP]M)?\\b")
    /** DBBL's BRN column ("100 BKASH ADDMONEY …"). */
    private val BRANCH_CODE = Regex("^\\d{1,4}\\s+")
    /** Text printed after the last row (DBBL's legend and disclaimer). */
    private val FOOTER = Regex("(?i)end\\s+of\\s+statement|uncollected\\s+funds|please\\s+note\\s+that\\s+any\\s+discrepancy")
    private val TRX = Regex("(?i)\\btrx\\s*id\\s*[:#]?\\s*([A-Z0-9]{8,})")

    private val OPENING = Regex("(?i)\\bopening\\b|balance\\s+b/?f|brought\\s+forward|previous\\s+balance")
    private val CLOSING = Regex("(?i)\\bclosing\\b|balance\\s+c/?f|carried\\s+forward")

    /** Headers, summaries and page furniture: never transactions, never part of a description. */
    private val IGNORE = Regex(
        "(?i)statement\\s*period|issue\\s*date|period\\s*from|open\\s+date|account\\s+(?:no|number)|customer\\s+id|" +
            "user\\s+type|currency|branch\\s+code|product\\s+name|total\\s+(?:out|in|debits?|credits?)|overview|" +
            "page\\s*:?\\s*\\d+(?:\\s+of\\s+\\d+)?|www\\.|date\\s*&\\s*time|transaction\\s+(?:type|details)|" +
            "trn\\.?\\s*date|^\\s*descriptions?\\b|online\\s+statement|e-statement|head\\s+office|^\\s*\\d+\\s*$",
    )

    private val OUT_WORDS = Regex(
        "(?i)\\b(dr|debit|withdraw\\w*|purchase|payment|paid|cash\\s*out|transfer\\s+to|charge|fee|pay\\s+bill|" +
            "mobile\\s+recharge|repayment|addmoney|add\\s+money)\\b",
    )
    private val IN_WORDS = Regex(
        "(?i)\\b(cr|credit|deposit\\w*|received|cash\\s*in|salary|refund|interest|transfer\\s+from|to\\s+bkash|" +
            "cashback|disbursement)\\b",
    )

    /**
     * Which account a statement belongs to, from its header — not from any mention, since a bKash
     * statement lists "/ DBBL" rows and an EBL one lists "MFS Transfer-bKash" rows.
     */
    fun detectAccount(text: String): Account? {
        val t = text.lowercase()
        val header=t.lineSequence().takeWhile{!Regex("trn\\.?\\s*date|^date(?:\\s|,|&)").containsMatchIn(it)}.joinToString("\n")
        return when {
            "bkash statement" in header || "bkash account number" in header || "bkash.com" in header -> Account.BKASH
            "eastern bank" in header || Regex("\\bebl\\s+salary\\b|product\\s+name[^\n]*\\bebl\\b").containsMatchIn(header) -> Account.EBL
            "dutch-bangla" in header || "dutch bangla" in header -> Account.DBBL
            "eastern bank" in t -> Account.EBL
            "dutch-bangla" in t || "dutch bangla" in t -> Account.DBBL
            Regex("\\bebl\\b").containsMatchIn(t) -> Account.EBL
            Regex("\\bdbbl\\b").containsMatchIn(t) || "rocket" in t -> Account.DBBL
            "bkash" in t -> Account.BKASH
            else -> null
        }
    }

    private fun paisa(s: String): Long = requireNotNull(app.dotledger.model.Money.paisa(s, signed = true)) { "Statement amount is outside the supported range" }

    private data class Found(val date: LocalDate, val range: IntRange)

    private fun findDate(line: String): Found? {
        val head = line.take(40)
        D_MON_Y.find(head)?.let { m ->
            val mon = MONTHS.indexOf(m.groupValues[2].lowercase().take(3))
            if (mon >= 0) date(m.groupValues[3], mon + 1, m.groupValues[1])?.let { return Found(it, m.range) }
        }
        Y_M_D.find(head)?.let { m ->
            runCatching { LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) }
                .getOrNull()?.let { return Found(it, m.range) }
        }
        D_M_Y.find(head)?.let { m ->
            date(m.groupValues[3], m.groupValues[2].toInt(), m.groupValues[1])?.let { return Found(it, m.range) }
        }
        return null
    }

    private fun date(y: String, m: Int, d: String): LocalDate? {
        val year = y.toInt().let { if (it < 100) 2000 + it else it }
        return runCatching { LocalDate.of(year, m, d.toInt()) }.getOrNull()
    }

    /** "03:44:34 AM" at the start of [s], with the rest of the line. */
    private fun leadingTime(s: String): Pair<LocalTime, String>? {
        val m = TIME.find(s) ?: return null
        var h = m.groupValues[1].toInt()
        when (m.groupValues[4].uppercase()) {
            "PM" -> if (h < 12) h += 12
            "AM" -> if (h == 12) h = 0
        }
        val t = runCatching { LocalTime.of(h, m.groupValues[2].toInt(), m.groupValues[3].ifEmpty { "0" }.toInt()) }.getOrNull()
            ?: return null
        return t to s.substring(m.range.last + 1)
    }

    private class Raw(val date: LocalDate, val nums: List<Long>, val head: String, var time: LocalTime?) {
        /** Everything written for this row, continuation lines included. */
        val text = StringBuilder(head)
    }

    private fun clean(s: String) = s.replace('_', ' ').replace(' ', ' ')

    private fun coverage(text:String):LocalDate? {
        val lines=text.lines();val found=mutableListOf<LocalDate>()
        val boundary=Regex("(?i)issue\\s*date|^\\s*(?:page|currency|branch|customer|date\\b|trn\\.)")
        for(i in lines.indices)if(Regex("(?i)statement\\s*period|period\\s*from").containsMatchIn(lines[i])) {
            val period=mutableListOf<LocalDate>()
            for(j in i until minOf(i+5,lines.size)) {
                if(j>i && boundary.containsMatchIn(lines[j]))break
                val line=lines[j].substringBefore(Regex("(?i)issue\\s*date").find(lines[j])?.value ?: "\u0000")
                D_MON_Y.findAll(line).mapNotNullTo(period){m->date(m.groupValues[3],MONTHS.indexOf(m.groupValues[2].lowercase().take(3))+1,m.groupValues[1])}
                D_M_Y.findAll(line).mapNotNullTo(period){m->date(m.groupValues[3],m.groupValues[2].toInt(),m.groupValues[1])}
                if(period.size>=2)break
            }
            found+=period
        }
        return found.maxOrNull()
    }

    fun parse(text: String, account: Account? = detectAccount(text)): Statement {
        parseTabular(text, account)?.let { return it }
        var opening: Long? = null
        var coverageEnd: LocalDate? = coverage(text)
        var hasFeeColumn = false
        var closing: Long? = null
        val raws = mutableListOf<Raw>()
        // A dated line whose amounts are on the next line (wrapped rows).
        var pending: Pair<LocalDate, String>? = null
        var ended = false

        for (rawLine in text.lines()) {
            val line = clean(rawLine).trim()
            if (line.isEmpty()) continue
            if (Regex("(?i)charge/?fee|fees?\\s+balance|charge\\s+balance").containsMatchIn(line)) hasFeeColumn = true
            if (line.contains("period", true)) {
                val dates = (D_MON_Y.findAll(line).mapNotNull { m -> date(m.groupValues[3], MONTHS.indexOf(m.groupValues[2].lowercase().take(3))+1, m.groupValues[1]) } +
                    D_M_Y.findAll(line).mapNotNull { m -> date(m.groupValues[3],m.groupValues[2].toInt(),m.groupValues[1]) }).toList()
                dates.maxOrNull()?.let { coverageEnd = it }
            }
            if (OPENING.containsMatchIn(line)) {
                MONEY.findAll(line).lastOrNull()?.let { if (opening == null) opening = paisa(it.value) }
                pending = null
                continue
            }
            if (CLOSING.containsMatchIn(line)) {
                MONEY.findAll(line).lastOrNull()?.let { closing = paisa(it.value) }
                pending = null
                continue
            }
            val found = findDate(line)
            // Real rows start with their date; header lines merely mention one ("Period From : 01-JAN-26").
            val startsWithDate = found != null && found.range.first <= 2
            if (startsWithDate) ended = false
            if (!startsWithDate && FOOTER.containsMatchIn(line)) { ended = true; pending = null; continue }
            if (!startsWithDate && ended) continue
            // A long number inside a row (terminal or deposit ID) belongs to its description.
            if (!startsWithDate && pending != null && Regex("^\\d{5,}$").matches(line)) {
                pending = pending.first to (pending.second + " " + line)
                continue
            }
            // Page furniture is skipped without dropping a row whose amounts are still to come.
            if (!startsWithDate && IGNORE.containsMatchIn(line)) continue

            if (found == null || !startsWithDate) {
                // bKash prints the time under the date; the line may carry more description after it.
                val last = raws.lastOrNull()
                val timed = leadingTime(line)
                if (timed != null && last != null && last.time == null) {
                    last.time = timed.first
                    if (timed.second.isNotBlank()) last.text.append(' ').append(timed.second.trim())
                    continue
                }
                val p = pending
                if (p != null && MONEY.find(line) != null) {
                    raws += row(p.first, p.second + " " + line, null) ?: continue
                    pending = null
                } else if(p!=null) {
                    pending=p.first to (p.second+" "+line)
                } else if (last != null && MONEY.find(line) == null) {
                    last.text.append(' ').append(line)     // wrapped description
                }
                continue
            }

            var rest = line.removeRange(found.range)
            var time: LocalTime? = null
            leadingTime(rest)?.let { (t, after) -> time = t; rest = after }
            if (MONEY.find(rest) == null) {
                pending = found.date to rest.trim()
                continue
            }
            pending = null
            raws += row(found.date, rest, time) ?: continue
        }

        // Newest-first statements: put them in time order so balance changes read correctly.
        if (raws.size >= 2 && raws.first().date > raws.last().date) raws.reverse()

        val rows = mutableListOf<StmtRow>()
        var prev = opening
        for (r in raws) {
            val full = r.text.toString()
            val balance = if (r.nums.size >= 2) r.nums.last() else null
            val cells = if (r.nums.size >= 2) r.nums.dropLast(1) else r.nums
            // Negative cells are charges (bKash's Charge/Fee column); the amount is the last positive cell.
            val positives = cells.filter { it > 0 }
            var fee = cells.filter { it < 0 }.sumOf { -it }
            var uncertain = false
            val amount = when {
                hasFeeColumn && cells.size == 3 && (cells[0] == 0L || cells[1] == 0L) -> {
                    fee = abs(cells[2]); maxOf(cells[0],cells[1])
                }
                hasFeeColumn && cells.size == 2 -> { fee = abs(cells[1]); abs(cells[0]) }
                positives.size == 1 -> positives.single()
                // A lone negative amount is a reversal (DBBL "-1.00"), not a fee.
                positives.isEmpty() && !hasFeeColumn && fee > 0 -> { val v = fee; fee = 0; v }
                positives.isEmpty() -> continue
                else -> { uncertain = true; positives.first() }
            }
            if (amount <= 0) continue
            val hint = when {
                OUT_WORDS.containsMatchIn(full) && !IN_WORDS.containsMatchIn(full) -> -1
                IN_WORDS.containsMatchIn(full) && !OUT_WORDS.containsMatchIn(full) -> 1
                else -> 0
            }
            val diff = if (prev != null && balance != null) balance - prev else null
            val sign = when {
                diff == null -> if (hint != 0) hint else -1
                diff == amount - fee || diff == amount -> 1
                diff == -(amount + fee) || diff == -amount -> -1
                cells.size >= 2 && cells[0] == 0L -> 1          // [debit = 0, credit = x]
                cells.size >= 2 && cells[1] == 0L -> -1         // [debit = x, credit = 0]
                hint != 0 -> hint
                else -> if (diff >= 0) 1 else -1
            }
            // Amounts removed: a TrxID can wrap past them onto the next line ("TRX ID: 500.00 … DF681DVQPW").
            val words = (MONEY.replace(r.head," ")+full.removePrefix(r.head)).replace(Regex("\\s+"), " ").trim()
            rows += StmtRow(
                date = r.date,
                amount = sign * amount,
                balance = balance,
                desc = words.replace(BRANCH_CODE, ""),
                time = r.time,
                trxId = TRX.find(words)?.groupValues?.get(1)?.uppercase(),
                fee = fee, uncertain = uncertain,
            )
            if (balance != null) prev = balance
        }
        val first = rows.firstOrNull()
        if (opening == null && first?.balance != null) opening = first.balance - first.amount + first.fee
        if (closing == null) closing = rows.lastOrNull { it.balance != null }?.balance
        return Statement(account, rows, opening, closing, coverageEnd ?: rows.lastOrNull()?.date)
    }

    private fun row(date: LocalDate, rest: String, time: LocalTime?): Raw? {
        val nums = MONEY.findAll(rest).map { paisa(it.value) }.toList()
        if (nums.isEmpty()) return null
        return Raw(date, nums, rest.trim(), time)
    }

    /** RFC4180 fields retain column positions, empty values and escaped quotes. */
    fun csvToText(csv: String): String {
        val records = mutableListOf<List<String>>()
        val fields = mutableListOf<String>(); val cell = StringBuilder(); var quoted = false; var i = 0
        fun field() { fields += cell.toString().trim(); cell.setLength(0) }
        fun row() { field(); records += fields.toList(); fields.clear() }
        while (i < csv.length) {
            val ch = csv[i]
            when {
                ch == '"' && quoted && csv.getOrNull(i+1) == '"' -> { cell.append('"'); i++ }
                ch == '"' -> quoted = !quoted
                ch == ',' && !quoted -> field()
                (ch == '\n' || ch == '\r') && !quoted -> { if(ch == '\r' && csv.getOrNull(i+1)=='\n') i++; row() }
                else -> cell.append(if (ch == '\n' || ch == '\r' || ch == '\t') ' ' else ch)
            }; i++
        }
        require(!quoted) { "Unclosed CSV quote" }
        if (cell.isNotEmpty() || fields.isNotEmpty()) row()
        return records.joinToString("\n") { it.joinToString("\t") }
    }

    private fun parseTabular(text: String, account: Account?): Statement? {
        val lines = text.lineSequence().filter { it.isNotBlank() }.toList()
        val h=lines.indexOfFirst { line ->
            val columns=line.split('\t').map{it.lowercase().trim().replace(Regex("[^a-z]"),"")}
            columns.any{it in setOf("date","transactiondate","trndate","datetime","dateandtime")} &&
                (columns.any{it in setOf("out","debit","debits","withdrawal","withdrawals","in","credit","credits","deposit","deposits")} ||
                    "amount" in columns && columns.any{it in setOf("direction","type","drcr")})
        }
        if (h < 0) return null
        val headers = lines[h].split('\t').map { it.lowercase().trim().replace(Regex("[^a-z]"), "") }
        fun col(vararg names: String) = headers.indexOfFirst { it in names }
        val di=col("date","transactiondate","trndate","datetime","dateandtime")
        val debit=col("out","debit","debits","withdrawal","withdrawals")
        val credit=col("in","credit","credits","deposit","deposits")
        val amt=col("amount"); val dir=col("direction","type","drcr")
        if(di<0 || (debit<0 && credit<0 && (amt<0 || dir<0))) return null
        val fee=col("fee","charge","charges","chargefee"); val bal=col("balance","balanceafter","balanceaftertransaction")
        val desc=col("description","descriptions","details","transactiondetails","note","narration")
        val ref=col("trxid","transactionid","reference","referenceid","txnid")
        val rows=mutableListOf<StmtRow>(); var opening:Long?=null
        fun fullDescription(description:String,reference:String):String {
            val result=description.trim()+(if(reference.isNotBlank()) "\nReference: "+reference.trim() else "")
            require(result.length<=20000){"Statement description exceeds 20,000 characters"}
            return result.trim()
        }
        fun append(previous:String,next:String)=listOf(previous,next).filter{it.isNotBlank()}.joinToString("\n")
        for(line in lines.drop(h+1)) {
            val c=line.split('\t'); fun cell(i:Int)=c.getOrNull(i).orEmpty().trim()
            if(cell(di).lowercase().replace(Regex("[^a-z]"),"") in setOf("date","trndate","transactiondate"))continue
            val found=findDate(cell(di))
            if(found==null) {
                if(cell(di).isBlank()&&cell(debit).isBlank()&&cell(credit).isBlank()&&cell(bal).isBlank()&&rows.isNotEmpty()) {
                    val last=rows.last();val extra=fullDescription(cell(desc),cell(ref))
                    if(extra.isNotBlank()) {
                        val combined=append(last.desc,extra)
                        require(combined.length<=20000){"Statement description exceeds 20,000 characters"}
                        rows[rows.lastIndex]=last.copy(desc=combined,trxId=last.trxId ?: TRX.find(combined)?.groupValues?.get(1)?.uppercase())
                    }
                }
                continue
            }
            fun value(i:Int):Long = if(cell(i).isBlank()) 0 else requireNotNull(app.dotledger.model.Money.paisa(cell(i), signed=true)) { "Invalid amount in CSV column ${i+1}" }
            val signed=if(amt>=0 && dir>=0) {
                val amount=abs(value(amt)); when(cell(dir).uppercase()) { "OUT","DR","DEBIT","EXPENSE" -> -amount; "IN","CR","CREDIT","INCOME" -> amount; else -> error("Unknown CSV direction") }
            } else { val out=abs(value(debit)); val inc=abs(value(credit)); require(out==0L || inc==0L) { "Both debit and credit are filled" }; inc-out }
            val balance=if(bal>=0 && cell(bal).isNotBlank()) value(bal) else null
            if(cell(desc).contains("opening",true)) { if(opening==null)opening=balance; continue }
            if(cell(desc).contains("closing balance",true))continue
            if(signed==0L)continue
            val time=leadingTime(cell(di).substring(found.range.last+1).trim())?.first
            // A bank's REFERENCE column is not necessarily the SMS TrxID namespace.
            val bankReference=account==Account.EBL && ref>=0 && headers[ref] in setOf("reference","referenceid")
            val description=fullDescription(cell(desc),if(bankReference)cell(ref) else "")
            val reference=if(bankReference) TRX.find(description)?.groupValues?.get(1) else cell(ref).ifBlank{TRX.find(description)?.groupValues?.get(1)}?.uppercase()
            rows+=StmtRow(found.date,signed,balance,description,time,reference,abs(value(fee)))
        }
        if(rows.size>1&&rows.first().date>rows.last().date)rows.reverse()
        if(opening==null)rows.firstOrNull()?.let{r->r.balance?.let{opening=it-r.amount+r.fee}}
        return Statement(account,rows,opening,rows.lastOrNull{it.balance!=null}?.balance,coverage(text) ?: rows.maxOfOrNull{it.date})
    }

}

/** A recorded transaction, reduced to what matching needs. [amount] signed like [StmtRow]. */
data class AppTx(val id: Long, val date: LocalDate, val amount: Long, val fee: Long, val trxId: String? = null, val balance:Long? = null, val description:String? = null)

data class RowMatch(val row:StmtRow,val transactionId:Long,val feeOnly:Boolean=false)

data class Recon(
    val matched: Int,
    /** Rows not in the app that need a look (after automatic adds, these are the ambiguous ones). */
    val missing: List<StmtRow>,
    val extra: List<AppTx>,
    /** Rows added automatically from the statement. */
    val added: Int = 0,
    val conflicts: List<Discrepancy> = emptyList(),
    val matches: List<RowMatch> = emptyList(),
    val skipped: Int = 0,
    val descriptionOnly: Boolean = false,
)
data class Discrepancy(val row: StmtRow, val recorded: AppTx, val reason: String)

/**
 * Matches statement rows to recorded entries: by TrxID when both have one (bKash), otherwise the
 * same signed amount within ±3 days. A recorded entry with a fee may appear in the statement as
 * one combined row or as two (amount + fee).
 */
object Reconciler {
    fun reconcile(rows: List<StmtRow>, txns: List<AppTx>): Recon {
        val usedMain=hashSetOf<Long>(); val usedFee=hashSetOf<Long>()
        val missing=mutableListOf<StmtRow>(); val conflicts=mutableListOf<Discrepancy>(); val matches=mutableListOf<RowMatch>(); var matched=0
        fun sameValue(t: AppTx,r: StmtRow) = (t.amount==r.amount && (t.fee==r.fee || r.fee==0L && t.fee>0 && rows.count { it.amount == -t.fee && abs(it.date.toEpochDay()-r.date.toEpochDay())<=3 }==1)) ||
            (t.amount<0 && t.amount-t.fee==r.amount && r.fee==0L)
        for(r in rows.sortedWith(compareBy({it.date},{it.time}))) {
            if(r.uncertain) { missing+=r; continue }
            val references=txns.filter { it.id !in usedMain && r.trxId!=null && it.trxId?.equals(r.trxId,true)==true }
            if(references.isNotEmpty()) {
                val t=references.singleOrNull()
                if(t==null) { missing+=r; continue }
                usedMain+=t.id
                if(sameValue(t,r)) { matched++; matches+=RowMatch(r,t.id); if(t.fee>0 && (r.fee>0 || t.amount!=r.amount)) usedFee+=t.id }
                else conflicts+=Discrepancy(r,t,"Principal, direction or fee differs")
                continue
            }
            fun near(t:AppTx)=abs(t.date.toEpochDay()-r.date.toEpochDay())<=3
            val candidates=txns.filter { it.id !in usedMain && near(it) && (it.trxId==null || r.trxId==null) && sameValue(it,r) }
            val sameBalance=candidates.filter{it.balance!=null&&r.balance!=null&&it.balance==r.balance}
            val eligible=if(sameBalance.isNotEmpty())sameBalance else candidates.filter{it.balance==null||r.balance==null}
            val imported=eligible.filter{it.description==r.desc&&it.date==r.date}
            val t=if(imported.isNotEmpty())imported.minByOrNull{it.id} else eligible.singleOrNull()
            if(t!=null) { matches+=RowMatch(r,t.id); usedMain+=t.id; if(t.amount!=r.amount) usedFee+=t.id; matched++; continue }
            val fee=txns.filter { it.id !in usedFee && it.fee>0 && near(it) && -it.fee==r.amount && r.fee==0L && (it.trxId==null||r.trxId==null||it.trxId.equals(r.trxId,true)) }.singleOrNull()
            if(fee!=null) { usedFee+=fee.id; matched++; matches+=RowMatch(r,fee.id,true); continue }
            missing+=r
        }
        val from=rows.minOfOrNull{it.date};val to=rows.maxOfOrNull{it.date}
        val extra=if(from==null||to==null) emptyList() else txns.filter { it.id !in usedMain && !it.date.isBefore(from) && !it.date.isAfter(to) }
        return Recon(matched,missing,extra,conflicts=conflicts,matches=matches)
    }
}
