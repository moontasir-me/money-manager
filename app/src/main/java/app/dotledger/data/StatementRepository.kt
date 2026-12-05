package app.dotledger.data

import android.content.ContentResolver
import android.content.Context
import android.graphics.pdf.LoadParams
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import androidx.annotation.RequiresApi
import app.dotledger.model.Account
import app.dotledger.model.Direction
import app.dotledger.notify.Notifier
import app.dotledger.sms.Categorizer
import app.dotledger.sms.SmsParser
import app.dotledger.statement.AppTx
import app.dotledger.statement.Recon
import app.dotledger.statement.Reconciler
import app.dotledger.statement.Statement
import app.dotledger.statement.StatementParser
import app.dotledger.statement.StmtRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs

/** Bank / bKash statement upload: reading the file, matching it with recorded entries, monthly reminder. */
class StatementRepository(
    private val context: Context,
    private val dao: LedgerDao,
    private val prefs: Prefs,
    private val ledger: LedgerRepository,
    private val mutations: Mutations,
) {
    sealed interface ReadResult {
        data class Ok(val text: String) : ReadResult
        data object NeedsPassword : ReadResult
        data class Failed(val reason: String) : ReadResult
    }

    /**
     * PDF (optionally password-protected) or CSV/text → plain text, fully offline.
     * PDF text uses the platform reader added in Android 15, so no PDF library is bundled.
     */
    suspend fun read(resolver: ContentResolver, uri: Uri, password: String?): ReadResult = withContext(Dispatchers.IO) {
        try {
            val type = resolver.getType(uri).orEmpty()
            val head = ByteArray(4)
            val read = resolver.openInputStream(uri)?.use { it.read(head) }
                ?: return@withContext ReadResult.Failed("Can't open the file")
            val isPdf = "pdf" in type || (read == 4 && String(head) == "%PDF")
            when {
                isPdf && Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM -> readPdf(resolver, uri, password)
                isPdf -> ReadResult.Failed("PDF needs Android 15 or newer. Export the statement as CSV instead.")
                else -> {
                    val text = resolver.openInputStream(uri)?.use { stream ->
                        val bytes = stream.readBytesBounded(MAX_TEXT_BYTES)
                        bytes.toString(Charsets.UTF_8)
                    } ?: return@withContext ReadResult.Failed("Can't open the file")
                    val looksCsv = "csv" in type || text.lineSequence().take(10).any { it.contains("date",true) && ',' in it }
                    ReadResult.Ok(if (looksCsv) StatementParser.csvToText(text) else text)
                }
            }
        } catch (e: Exception) {
            ReadResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    private fun readPdf(resolver: ContentResolver, uri: Uri, password: String?): ReadResult {
        val pfd = resolver.openFileDescriptor(uri, "r") ?: return ReadResult.Failed("Can't open the file")
        val params = LoadParams.Builder().apply { if (password != null) setPassword(password) }.build()
        return try {
            val renderer = try { PdfRenderer(pfd, params) } catch (e: Exception) { pfd.close(); throw e }
            renderer.use { pdf ->
                require(pdf.pageCount <= MAX_PDF_PAGES) { "Use a statement with at most $MAX_PDF_PAGES pages" }
                val pages=mutableListOf<String>()
                val tables=mutableListOf<BankPdfExtractor.Table?>()
                var account:Account?=null
                var length=0
                for(i in 0 until pdf.pageCount)pdf.openPage(i).use { page ->
                    val raw=page.textContents.joinToString("\n"){it.text}
                    length+=raw.length;require(length<MAX_TEXT_BYTES){"Statement text is too large"}
                    pages+=raw
                    if(account==null)account=StatementParser.detectAccount(raw)
                    tables+=if(account==Account.EBL||account==Account.BKASH)BankPdfExtractor.extract(page,raw,account!!) else null
                }
                if(pages.all{it.isBlank()})return ReadResult.Failed("No selectable PDF text. Export the statement as CSV instead.")
                if(account==Account.EBL||account==Account.BKASH) {
                    require(tables.all{it!=null}) { "Could not locate statement table columns on every page. Use a text PDF or CSV with named debit/credit columns." }
                    val records=tables.filterNotNull().flatMap{it.records}
                    val metadata=pages.first().substringBefore(Regex("(?i)TRN\\.?\\s*DATE|Date\\s*&\\s*Time").find(pages.first())?.value ?: "TRN. DATE")
                    val title=if(account==Account.EBL)"Eastern Bank PLC." else "bKash Statement"
                    val text=title+"\n"+metadata+"\n"+tables.filterNotNull().first().header.joinToString("\t")+"\n"+
                        records.joinToString("\n"){r->r.joinToString("\t"){it.replace('\t',' ').replace('\n',' ')}}
                    require(text.length<MAX_TEXT_BYTES){"Statement text is too large"}
                    ReadResult.Ok(text)
                } else ReadResult.Ok(pages.joinToString("\n"))
            }
        } catch (e: SecurityException) {
            // Thrown for a missing or wrong password.
            ReadResult.NeedsPassword
        }
    }

    /**
     * Matches a statement with recorded entries month by month (a bKash statement can span half a
     * year). Repeat months refresh descriptions and review rows without changing the ledger.
     */
    suspend fun reconcile(account: Account, statement: Statement): Recon = mutations.run {
        val existingEntries=dao.includingDeleted()
        val existingMonths=(dao.allStatements().filter{it.account==account.name}.map{it.month}+
            existingEntries.filter{it.account==account.name&&it.source==TxnSource.STATEMENT}.map{YearMonth.from(Util.dateOf(it.timestamp)).toString()}).toSet()
        val existingIds=existingEntries.map{it.id}.toSet()
        for (month in statement.months) {
            val rows=statement.rows.filter { java.time.YearMonth.from(it.date)==month }
            val end=minOf(month.atEndOfMonth(), statement.coverageEnd ?: rows.maxOf{it.date})
            val close=if(month==statement.months.last()) statement.closing else rows.lastOrNull{it.balance!=null}?.balance
            dao.deleteLines(account.name,month.toString())
            dao.insertLines(rows.mapIndexed { i,r -> StatementLineEntity(lineKey="${account.name}:$month:$i", account=account.name,
                month=month.toString(), day=r.date.toEpochDay(), amount=r.amount, fee=r.fee, balance=r.balance,
                description=(if(r.uncertain) "[AMBIGUOUS] " else "")+r.desc, seconds=r.time?.toSecondOfDay(), trxId=r.trxId, coverageEnd=end.toEpochDay()) })
            dao.upsertStatement(StatementEntity(account=account.name,month=month.toString(),rows=rows.size,matched=0,missing=rows.size,extra=0,closing=close,importedAt=System.currentTimeMillis(),descriptionOnly=month.toString() in existingMonths))
        }
        val first=combine(statement.months.map { refresh(account,it.toString()) })
        // First imports can fill clear gaps. Repeat months never insert entries or change snapshots.
        // Look-alikes (same side, ±1 day, within 5% or ৳10) still need an explicit review decision.
        val clear=first.missing.filter { r -> YearMonth.from(r.date).toString() !in existingMonths && !r.uncertain && first.extra.none { looksLike(it,r) } }
        if(clear.isEmpty()) return@run first
        val (added,skipped)=insertRows(account,clear,restoreDeleted=false)
        ledger.rebuild(preserveExisting=existingIds)
        combine(statement.months.map { refresh(account,it.toString()) }).copy(added=added,skipped=skipped)
    }

    private fun looksLike(t:AppTx,r:StmtRow):Boolean {
        if((t.amount<0)!=(r.amount<0)) return false
        if(kotlin.math.abs(t.date.toEpochDay()-r.date.toEpochDay())>1) return false
        val a=kotlin.math.abs(t.amount);val b=kotlin.math.abs(r.amount)
        return kotlin.math.abs(a-b)<=maxOf(1000L,maxOf(a,b)/20)
    }

    private fun row(e:StatementLineEntity)=StmtRow(LocalDate.ofEpochDay(e.day),e.amount,e.balance,
        e.description.removePrefix("[AMBIGUOUS] "),e.seconds?.let { java.time.LocalTime.ofSecondOfDay(it.toLong()) },e.trxId,e.fee,e.description.startsWith("[AMBIGUOUS]"),e.lineKey)

    private suspend fun refresh(account:Account,month:String):Recon {
        val lines=dao.lines(account.name,month); if(lines.isEmpty()) return Recon(0,emptyList(),emptyList())
        val rows=lines.map(::row)
        val recorded=recorded(account.name,rows)
        val result=Reconciler.reconcile(rows,recorded)
        val old=dao.allStatements().first{it.account==account.name && it.month==month}
        dao.upsertStatement(old.copy(matched=result.matched,missing=result.missing.size+result.conflicts.size,extra=result.extra.size))
        val key="stmt:${account.name}:$month"
        if(!old.descriptionOnly) {
            if(result.missing.isEmpty() && result.conflicts.isEmpty() && old.closing!=null) {
                val end=LocalDate.ofEpochDay(lines.maxOf{it.coverageEnd})
                ledger.addBalance(account,old.closing,Util.startOf(end.plusDays(1))-1,key,"STATEMENT")
            } else dao.deleteBalance(key)
        }
        return result.copy(descriptionOnly=old.descriptionOnly)
    }
    private suspend fun recorded(account:String,rows:List<StmtRow>):List<AppTx> {
        if(rows.isEmpty())return emptyList()
        val nearby=dao.txnsBetween(account,Util.startOf(rows.minOf{it.date}.minusDays(3)),Util.startOf(rows.maxOf{it.date}.plusDays(4))-1)
        val references=rows.mapNotNull{it.trxId}.distinct().chunked(500).flatMap{dao.txnsByReferences(account,it)}
        return (nearby+references).distinctBy{it.id}.map{AppTx(it.id,Util.dateOf(it.timestamp),if(it.direction=="OUT")-it.amount else it.amount,it.fee,it.trxId,it.balanceAfter,if(it.source==TxnSource.STATEMENT)it.body else null)}
    }
    suspend fun review(account:Account,months:List<YearMonth>):Recon=mutations.run { combine(months.map{refresh(account,it.toString())}) }

    /** A derived link to retained rows; SMS text and editable notes are never overwritten. */
    suspend fun descriptions(transaction:TxnEntity):List<app.dotledger.statement.RowMatch> = withContext(Dispatchers.IO) {
        mutations.run {
            val day=Util.dateOf(transaction.timestamp)
            val months=listOf(YearMonth.from(day.minusDays(3)),YearMonth.from(day),YearMonth.from(day.plusDays(3))).distinct()
            val nearby=months.flatMap{dao.lines(transaction.account,it.toString())}
            val byReference=transaction.trxId?.let{dao.linesByReference(transaction.account,it)}.orEmpty()
            val rows=(nearby+byReference).distinctBy{it.id}.map(::row)
            if(rows.isEmpty())return@run emptyList()
            val txns=recorded(transaction.account,rows)
            val result=Reconciler.reconcile(rows,txns)
            // A unique reference can link the description even while its financial values need review.
            val referencedConflicts=result.conflicts.filter {
                it.row.trxId!=null&&it.recorded.trxId?.equals(it.row.trxId,true)==true
            }.map{app.dotledger.statement.RowMatch(it.row,it.recorded.id)}
            (result.matches+referencedConflicts).filter{it.transactionId==transaction.id}
        }
    }

    suspend fun refreshStored() = mutations.run {
        for(s in dao.allStatements()) if(dao.lines(s.account,s.month).isNotEmpty())refresh(Account.of(s.account),s.month)
    }
    private fun combine(results:List<Recon>)=Recon(results.sumOf{it.matched},results.flatMap{it.missing},results.flatMap{it.extra}.distinctBy{it.id},conflicts=results.flatMap{it.conflicts},matches=results.flatMap{it.matches},descriptionOnly=results.isNotEmpty()&&results.all{it.descriptionOnly})

    suspend fun addMissing(account: Account, rows: List<StmtRow>): Recon = mutations.run {
        require(rows.none{it.uncertain}) { "Ambiguous columns: import a CSV with named debit/credit/fee columns" }
        val existingIds=dao.allTxns().map{it.id}.toSet()
        val checked=Reconciler.reconcile(rows,recorded(account.name,rows))
        val (added,skipped)=insertRows(account,checked.missing,restoreDeleted=true)
        if(added>0) {
            for(month in checked.missing.map{YearMonth.from(it.date).toString()}.distinct())approveFinancialChanges(account,month)
            ledger.rebuild(preserveExisting=existingIds)
        }
        combine(rows.map{YearMonth.from(it.date)}.distinct().map { refresh(account,it.toString()) })
            .copy(added=added,skipped=skipped+checked.matched+checked.conflicts.size)
    }

    /** Inserts statement rows as entries; one already recorded (same TrxID or row identity) is skipped. */
    private suspend fun insertRows(account: Account, rows: List<StmtRow>, restoreDeleted:Boolean): Pair<Int,Int> {
        val rules=dao.rules().associate{it.keyword to it.category}
        var added=0;var skipped=0
        val occurrences=hashMapOf<String,Int>()
        fun identity(r:StmtRow)="${account.name}|${r.date}|${r.time}|${r.amount}|${r.fee}|${r.balance}|${r.desc.trim()}"
        for(r in rows) {
            val direction=if(r.amount<0) Direction.OUT else Direction.IN
            val signature=identity(r)
            val stored=r.lineKey?.let { key -> dao.lines(account.name,YearMonth.from(r.date).toString()).map(::row).let { all ->
                val position=all.indexOfFirst{it.lineKey==key};if(position<0)null else all.take(position).count{identity(it)==signature}
            } }
            val occurrence=stored ?: occurrences.getOrDefault(signature,0)
            occurrences[signature]=occurrence+1
            val key=r.trxId?.let{"trx:${account.name}:$it:${direction.name}"} ?: "s:${Util.sha1(signature)}:$occurrence"
            val existing=r.trxId?.let{dao.txnByTrxId(account.name,it)} ?: dao.txnByKey(key)
            if(existing!=null && (!existing.deleted || !restoreDeleted)) {skipped++;continue}
            val name=r.desc.lineSequence().first().replace(TRX_TEXT," ").trim().trimEnd('/','·',' ').take(80)
            val time=r.time?.let{Util.startOf(r.date)+it.toSecondOfDay()*1000L} ?: Util.startOf(r.date)+NOON_MS
            val t=TxnEntity(id=existing?.id ?: 0,account=account.name,direction=direction.name,amount=kotlin.math.abs(r.amount),fee=r.fee,balanceAfter=r.balance,
                trxId=r.trxId,category=existing?.category ?: Categorizer.categorize(account,direction,r.desc,name,rules,SmsParser.tagFor(direction,r.desc)),
                categoryLocked=existing?.categoryLocked ?: false,note=existing?.note,counterparty=name,timestamp=time,source=TxnSource.STATEMENT,body=r.desc,dedupeKey=key)
            if(existing!=null) {dao.updateTxn(t);added++} else if(dao.insertTxn(t)!=-1L)added++ else skipped++
        }
        return added to skipped
    }
    private suspend fun approveFinancialChanges(account:Account,month:String) {
        dao.allStatements().firstOrNull{it.account==account.name&&it.month==month}?.let{
            dao.upsertStatement(it.copy(descriptionOnly=false))
        }
    }
    suspend fun resolve(account:Account,conflict:app.dotledger.statement.Discrepancy):Recon = mutations.run {
        val t=dao.txnById(conflict.recorded.id) ?: error("Entry no longer exists")
        val r=conflict.row;require(!r.uncertain)
        approveFinancialChanges(account,YearMonth.from(r.date).toString())
        dao.deleteBalance("t:${t.dedupeKey}");dao.deleteTxnBalances(t.id)
        dao.updateTxn(t.copy(amount=kotlin.math.abs(r.amount),direction=if(r.amount<0) "OUT" else "IN",fee=r.fee,balanceAfter=r.balance,
            timestamp=Util.startOf(r.date)+(r.time?.toSecondOfDay()?.toLong()?.times(1000) ?: NOON_MS), source=TxnSource.STATEMENT,body=r.desc,sender=null))
        ledger.rebuild(preserveExisting=dao.allTxns().map{it.id}.toSet())
        combine(dao.allStatements().filter{it.account==account.name}.map{refresh(account,it.month)})
    }

    /**
     * Once a month ends: notify with last month's summary (spent, top category, net). Tapping it
     * opens that month's detail.
     */
    suspend fun sendMonthlySummary(today: LocalDate = LocalDate.now()) = mutations.run {
        val last = YearMonth.from(today).minusMonths(1)
        if (prefs.lastSummaryFor == last.toString()) return@run
        val report = MonthReports.build(dao.allTxns(), last)
        if (report.entries == 0) return@run
        val name = last.month.name.lowercase().replaceFirstChar { it.uppercase() }
        val top = report.slices.firstOrNull()?.let {
            " · top ${it.category} ${(it.amount * 100 / report.spent.coerceAtLeast(1))}%"
        }.orEmpty()
        val net = (if (report.net >= 0) "saved ৳" else "over by ৳") + Util.money(kotlin.math.abs(report.net))
        if (Notifier.summary(context, last, "$name summary · spent ৳${Util.money(report.spent)}", "${report.entries} entries$top · $net")) prefs.lastSummaryFor = last.toString()
    }

    /** From the 3rd, once a month: remind to upload last month's statements. */
    suspend fun sendMonthlyReminder(today: LocalDate = LocalDate.now()) = mutations.run {
        val thisMonth = YearMonth.from(today).toString()
        if (today.dayOfMonth < REMINDER_DAY || prefs.lastStatementReminder == thisMonth) return@run
        val last = YearMonth.from(today).minusMonths(1)
        val name = last.month.name.lowercase().replaceFirstChar { it.uppercase() }
        val posted = Notifier.statement(
            context, "Upload your $name statements",
            "Add the bKash, EBL and DBBL statements for $name in Stats. Ledger fills in anything the SMS missed.",
        )
        if (posted) prefs.lastStatementReminder = thisMonth
    }

    private fun java.io.InputStream.readBytesBounded(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val size = read(buffer)
            if (size < 0) break
            require(out.size() + size <= limit) { "Statement text exceeds 8 MB" }
            out.write(buffer, 0, size)
        }
        return out.toByteArray()
    }

    private companion object {
        const val MAX_TEXT_BYTES = 8 * 1024 * 1024
        const val MAX_PDF_PAGES = 300
        const val REMINDER_DAY = 3
        const val NOON_MS = 12 * 60 * 60 * 1000L
        val TRX_TEXT = Regex("(?i)trx\\s*id\\s*[:#]?.*$")
    }
}
