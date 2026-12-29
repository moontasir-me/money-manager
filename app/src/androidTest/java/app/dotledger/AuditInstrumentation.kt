package app.dotledger

import android.app.*
import android.content.*
import android.database.sqlite.SQLiteDatabase
import android.os.Bundle
import app.dotledger.data.*
import app.dotledger.model.*
import app.dotledger.statement.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import java.time.LocalDate
import java.time.YearMonth

/** Runs against a disposable emulator, never against a user's installed release database. */
class AuditInstrumentation:Instrumentation() {
    private var checks=0
    private fun verify(condition:Boolean,message:String){checks++;check(condition){message}}
    override fun onCreate(arguments:Bundle?){super.onCreate(arguments);start()}
    /** Draws each widget with sample figures. The pictures are left in the cache as the source of the widget picker previews. */
    private fun widgets() {
        val c=app.dotledger.widget.WidgetColors.DARK;val today=LocalDate.of(2026,12,20)
        fun due(kind:String,title:String,days:Long,amount:Long,paid:Long,principal:Long?=null,every:Int=0)=DueEntity(kind=kind,title=title,amount=amount,firstDue=0,nextDue=today.toEpochDay()+days,principal=principal,paid=paid,everyDays=every,createdAt=0,dedupeKey=title)
        val accounts=mapOf(Account.BKASH to 320000L,Account.EBL to 1450000L,Account.DBBL to 680000L).mapValues{app.dotledger.ui.AccBal(it.value,0)}
        val daily=LongArray(31){if(it<20)longArrayOf(12000,45000,0,80000,23000,150000,9000)[it%7] else 0}
        val faces=mapOf(
            "balance" to Triple(170f,170f,app.dotledger.widget.balanceWidget(170f,170f,accounts,emptyMap(),c)),
            "dues" to Triple(340f,170f,app.dotledger.widget.duesWidget(340f,170f,listOf(due("LOAN","Bank loan",3,200000,200000,600000),due("DPS","Weekly DPS",6,100000,500000,every=7)),today.toEpochDay(),c)),
            "month" to Triple(340f,340f,app.dotledger.widget.monthWidget(340f,340f,YearMonth.from(today),daily,app.dotledger.ui.Summary(3000000,daily.sum()),19,c)))
        for((name,f) in faces) {
            val (w,h,face)=f;val b=app.dotledger.widget.WidgetRenderer.render(face,w,h,2f,c)
            verify(b.width==(w*2).toInt()&&b.getPixel(0,0)==0,"$name widget has clear corners")
            val pixels=IntArray(b.width*b.height).also{b.getPixels(it,0,b.width,0,0,b.width,b.height)}
            verify(pixels.count{it==android.graphics.Color.WHITE}>200&&pixels.toSet().size>20,"$name widget is drawn")
            java.io.File(targetContext.cacheDir,"widget_$name.png").outputStream().use{b.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)}
        }
    }
    override fun onStart() {
        val status=Bundle().apply{putString("class",this@AuditInstrumentation.javaClass.name);putString("test","migrationAndPersistenceSuite");putInt("numtests",1);putInt("current",1)}
        sendStatus(1,status)
        try {
            runBlocking { widgets();migrations();persistence();missedDps();lateMessages();statementReimports();if(android.os.Build.VERSION.SDK_INT>=35)statementButtons() }
            sendStatus(0,status)
            finish(Activity.RESULT_OK,Bundle().apply{putString("stream","PASS: $checks Android migration/persistence assertions\n")})
        } catch(e:Throwable) {
            val diagnostic=StringBuilder()
            fun dump(n:android.view.accessibility.AccessibilityNodeInfo) { diagnostic.appendLine("${n.text} | ${n.contentDescription} | click=${n.isClickable}");for(i in 0 until n.childCount)n.getChild(i)?.let(::dump) }
            uiAutomation.rootInActiveWindow?.let(::dump)
            java.io.File(targetContext.cacheDir,"audit-ui-failure.txt").writeText(diagnostic.toString())
            status.putString("stack",android.util.Log.getStackTraceString(e));sendStatus(-2,status)
            finish(Activity.RESULT_CANCELED,Bundle().apply{putString("stream","FAIL: ${android.util.Log.getStackTraceString(e)}")})
        }
    }
    private suspend fun <T> AppDatabase.scoped(block:suspend(AppDatabase)->T):T = try{block(this)}finally{close()}
    private suspend fun migrations() {
        for(v in 1..6) {
            val name="migration-audit-$v.db";targetContext.deleteDatabase(name)
            val file=targetContext.getDatabasePath(name);file.parentFile?.mkdirs()
            SQLiteDatabase.openOrCreateDatabase(file,null).use { old ->
                val sql=context.assets.open("migrations/$v.sql").bufferedReader().use{it.readText()}
                sql.split(';').filter{it.isNotBlank()}.forEach{old.execSQL(it)}
                old.execSQL("INSERT INTO txns(account,direction,amount,fee,category,timestamp,source,dedupeKey,deleted) VALUES('BKASH','OUT',12345,0,'Food',1000,'MANUAL','legacy',0)")
                if(v==5)old.execSQL("INSERT INTO balances(account,amount,timestamp,dedupeKey) VALUES('BKASH',50000,100000,'stmt:BKASH:2026-11')")
                if(v==6)old.execSQL("INSERT INTO statements(account,month,rows,matched,missing,extra,closing,importedAt) VALUES('BKASH','2026-11',1,1,0,0,50000,100000)")
                old.version=v
            }
            AppDatabase.create(targetContext,name).scoped { upgraded ->
                val row=upgraded.dao().allTxns().single()
                verify(row.amount==12345L && row.category=="Food","v$v migration preserved transaction")
                verify(upgraded.openHelper.writableDatabase.version==7,"v$v migrated to schema 7")
                if(v==6)verify(upgraded.dao().allStatements().single().let{!it.descriptionOnly&&it.closing==50000L},"schema 6 statements migrate without losing their closing balance")
                if(v==5)verify(upgraded.dao().allBalances().single().let{it.kind=="STATEMENT"&&it.timestamp==86499999L},"legacy statement timestamp repaired")
            }
            targetContext.deleteDatabase(name)
        }
    }
    private fun shell(command:String) { uiAutomation.executeShellCommand(command).use { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).use { stream->stream.readBytes() } } }
    private fun eblPdfFixture():java.io.File {
        val file=java.io.File(targetContext.cacheDir,"ebl-layout-audit.pdf")
        val doc=android.graphics.pdf.PdfDocument()
        try {
            val page=doc.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(600,800,1).create())
            val canvas=page.canvas
            val paint=android.graphics.Paint().apply{color=android.graphics.Color.BLACK;textSize=8f}
            fun text(value:String,x:Float,y:Float){paint.textAlign=android.graphics.Paint.Align.LEFT;canvas.drawText(value,x,y,paint)}
            fun amount(value:String,right:Float,y:Float){if(value.isNotEmpty()){paint.textAlign=android.graphics.Paint.Align.RIGHT;canvas.drawText(value,right,y,paint)}}
            text("Eastern Bank PLC.",350f,24f);text("Product Name : EBL SALARY",350f,70f)
            text("Period From : 03-JUN-2026 - 30-NOV-2026",350f,90f)
            listOf("TRN. DATE" to 12f,"DESCRIPTION" to 75f,"REFERENCE" to 255f,"DEBITS" to 385f,"CREDITS" to 455f,"BALANCE" to 540f)
                .forEach{(v,x)->text(v,x,130f)}
            fun row(date:String,y:Float,description:List<String>,debit:String,credit:String,balance:String) {
                text(date,12f,y);description.forEachIndexed{i,line->text(line,75f,y+i*12)}
                amount(debit,413f,y);amount(credit,485f,y);amount(balance,590f,y)
            }
            row("03-Jun-2026",160f,listOf("Opening Balance"),"","60.25","60.25")
            row("04-Jun-2026",200f,listOf("NPSB FUND TRANSFER","400000****000*||MASKED|DUTCH-BANGLA","BANK LTD. DHAKA BD|| -","//999VMT000000001A"),"","40,000.00","40,060.25")
            row("07-Jun-2026",260f,listOf("NPSB FUND TRANSFER","400000****000*||MASKED|DUTCH-BANGLA","BANK LTD. DHAKA BD|| -","//999VMT000000002A"),"","9,500.00","49,560.25")
            row("07-Jun-2026",320f,listOf("EBL ATM Cash Withdrawal","400000****000*||MASKED|EBL SAMPLE RD D","BLOCK C Bangladesh BD|| - //133ATMS000000001"),"30,000.00","","19,560.25")
            row("07-Jun-2026",380f,listOf("VISA POS TXN -","400000****000*||MASKED|bKash_AddMoney","DHAKA BD|| value date:05-JUN-26","//006SETL00000001W"),"3,500.00","","16,060.25")
            row("08-Jun-2026",440f,listOf("EBL ATM Cash Withdrawal","400000****000*||MASKED|EBL SAMPLE RD D","BLOCK C Bangladesh BD|| -","//133ATMS000000002"),"4,000.00","","12,060.25")
            row("11-Jun-2026",500f,listOf("PURCHASE TRANSACTION","400000****000*||MASKED|SAMPLE TECHNOLOGY","SAMPLE>DHAKA BD||","//999POSO000000001"),"2,750.00","","9,310.25")
            row("15-Jun-2026",580f,listOf("NPSB FUND TRANSFER","400000****000*||MASKED|SAMPLE BANK dhaka","//999VMT000000003A"),"","3,000.00","12,310.25")
            row("16-Jun-2026",640f,listOf("EBL ATM Cash Withdrawal","400000****000*||MASKED|EBL SAMPLE RD D","//133ATMS000000003"),"1,500.00","","10,810.25")
            row("16-Jun-2026",700f,listOf("VISA POS TXN -","400000****000*||MASKED|bKash_AddMoney"),"250.00","","10,560.25")
            text("Page : 1",280f,770f)
            doc.finishPage(page);file.outputStream().use{doc.writeTo(it)}
        } finally {doc.close()}
        return file
    }
    private fun bkashPdfFixture():java.io.File {
        val file=java.io.File(targetContext.cacheDir,"bkash-layout-audit.pdf")
        val doc=android.graphics.pdf.PdfDocument()
        try {
            val paint=android.graphics.Paint().apply{color=android.graphics.Color.BLACK;textSize=6f;typeface=android.graphics.Typeface.MONOSPACE}
            for(number in 1..2) {
                val page=doc.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(600,800,number).create());val canvas=page.canvas
                fun text(v:String,x:Float,y:Float){paint.textAlign=android.graphics.Paint.Align.LEFT;canvas.drawText(v,x,y,paint)}
                fun amount(v:String,right:Float,y:Float){if(v.isNotBlank()){paint.textAlign=android.graphics.Paint.Align.RIGHT;canvas.drawText(v,right,y,paint)}}
                text("bKash Statement",240f,20f)
                text("Statement Period: 01 Nov 2026 to 30 Nov 2026",12f,45f)
                text("Issue Date: 03 Dec 2026 10:00 AM",12f,58f)
                listOf("Date & Time" to 12f,"Transaction Type" to 65f,"Transaction Details" to 180f,"Out" to 385f,"In" to 445f,"Charge/Fee" to 486f,"Balance" to 548f)
                    .forEach{(v,x)->text(v,x,110f)}
                fun row(date:String,time:String,y:Float,type:List<String>,details:List<String>,out:String,inc:String,fee:String,balance:String) {
                    text(date,12f,y);text(time,12f,y+9)
                    type.forEachIndexed{i,v->text(v,65f,y+i*9)};details.forEachIndexed{i,v->text(v,180f,y+i*9)}
                    amount(out,410f,y);amount(inc,460f,y);amount(fee,515f,y);amount(balance,590f,y)
                }
                if(number==1) {
                    row("01-Nov-26","10:45:05 PM",150f,listOf("Send Money"),listOf("01600000000 / TRX ID: BKFIRST01"),"100.00","","","80.50")
                    row("02-Nov-26","02:10:06 PM",220f,listOf("Payment"),listOf("Example Shop / TRX ID: BKPAY002"),"30.00","","","50.50")
                    row("02-Nov-26","05:06:14 PM",300f,listOf("Loan"),listOf("City Bank / TRX ID: BKLOAN03"),"","1,200.00","-6.90","1,243.60")
                    row("03-Nov-26","10:04:05 PM",380f,listOf("Mobile Recharge","(Pay Later)"),listOf("01500000000 / TRX ID:","BKRCHG04"),"100.00","","","1,143.60")
                    row("04-Nov-26","10:55:57 PM",450f,listOf("Bank to bKash"),listOf("TRX ID: BKADD005"),"","200.00","","1,343.60")
                } else {
                    row("09-Nov-26","11:46:40 PM",150f,listOf("Payment"),listOf("Example Services Limited / TRX ID:","BKFINAL06 / Detailed purchase description","Final description text retained for expense details"),"25.00","","","1,318.60")
                }
                text("bKash Statement - MASKED CUSTOMER",12f,770f);text("Page $number of 2",540f,770f)
                doc.finishPage(page)
            }
            file.outputStream().use{doc.writeTo(it)}
        } finally{doc.close()}
        return file
    }
    /** Notifications post asynchronously; waits until one with [id] is showing. */
    private suspend fun posted(manager:NotificationManager,id:Int):android.service.notification.StatusBarNotification {
        awaitUi("notification $id did not post"){manager.activeNotifications.any{it.id==id}}
        return manager.activeNotifications.first{it.id==id}
    }
    private suspend fun awaitUi(message:String,condition:suspend()->Boolean) {
        val until=android.os.SystemClock.uptimeMillis()+20000
        while(android.os.SystemClock.uptimeMillis()<until){if(condition())return;delay(50)}
        error(message)
    }
    private fun hasUiText(part:String):Boolean {
        fun find(node:android.view.accessibility.AccessibilityNodeInfo):Boolean {
            if(node.text?.toString()?.contains(part)==true)return true
            for(i in 0 until node.childCount)node.getChild(i)?.let{if(find(it))return true}
            return false
        }
        return uiAutomation.rootInActiveWindow?.let(::find)==true
    }
    /** Scrolls the first scrollable container (the open sheet) by one page. False when it is already at that end. */
    private fun scrollPage(forward:Boolean):Boolean {
        fun find(node:android.view.accessibility.AccessibilityNodeInfo):android.view.accessibility.AccessibilityNodeInfo? {
            if(node.isScrollable)return node
            for(i in 0 until node.childCount)node.getChild(i)?.let{find(it)?.let{return it}}
            return null
        }
        val action=if(forward)android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        return uiAutomation.rootInActiveWindow?.let(::find)?.performAction(action)==true
    }
    /** Looks for a button up and down the open sheet and taps it until [done]; a tap can miss while the sheet still moves. */
    private suspend fun scrollToAndClick(message:String,description:String,done:()->Boolean) {
        var forward=true
        awaitUi(message) {
            if(!done()&&!clickNode(description=description)&&!scrollPage(forward))forward=!forward
            delay(300);done()
        }
    }
    private fun clickNode(text:String?=null,description:String?=null):Boolean {
        val root=uiAutomation.rootInActiveWindow?:return false
        fun find(node:android.view.accessibility.AccessibilityNodeInfo):android.view.accessibility.AccessibilityNodeInfo? {
            if(node.isVisibleToUser && (text!=null&&node.text?.toString()==text || description!=null&&node.contentDescription?.toString()==description))return node
            for(i in 0 until node.childCount)node.getChild(i)?.let{find(it)?.let{return it}}
            return null
        }
        var node=find(root)?:return false
        while(!node.isClickable)node=node.parent?:return false
        if(!node.isEnabled)return false
        val bounds=android.graphics.Rect();node.getBoundsInScreen(bounds)
        val time=android.os.SystemClock.uptimeMillis()
        val down=android.view.MotionEvent.obtain(time,time,android.view.MotionEvent.ACTION_DOWN,bounds.exactCenterX(),bounds.exactCenterY(),0)
        val up=android.view.MotionEvent.obtain(time,time+50,android.view.MotionEvent.ACTION_UP,bounds.exactCenterX(),bounds.exactCenterY(),0)
        return try { uiAutomation.injectInputEvent(down,true)&&uiAutomation.injectInputEvent(up,true) } finally { down.recycle();up.recycle() }
    }
    @androidx.annotation.RequiresApi(35)
    private suspend fun statementButtons() {
        if(android.os.Build.VERSION.SDK_INT<35)return
        val main=targetContext.container
        main.ledger.eraseAll();main.prefs.rebuiltFor=app.dotledger.ui.MainVm.DATA_VERSION
        shell("appops set --uid ${targetContext.packageName} POST_NOTIFICATION ignore")
        // CI emulators may start with the screen off or locked; UI checks need it awake.
        shell("input keyevent KEYCODE_WAKEUP");shell("wm dismiss-keyguard");shell("svc power stayon true")
        val fixture=bkashPdfFixture()
        // A look-alike entry (৳99 against the statement's ৳100 on 1 Nov) keeps that one row for review.
        main.dao.insertTxn(TxnEntity(account="BKASH",direction="OUT",amount=9900,category="Food",
            timestamp=Util.startOf(LocalDate.of(2026,11,1))+12*60*60*1000L,source="MANUAL",dedupeKey="audit-lookalike"))
        val activity=startActivitySync(Intent(targetContext,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        var vm:app.dotledger.ui.MainVm?=null
        runOnMainSync { vm=androidx.lifecycle.ViewModelProvider(activity)[app.dotledger.ui.MainVm::class.java];vm!!.openStatement(android.net.Uri.fromFile(fixture)) }
        val model=vm!!
        awaitUi("bKash statement did not finish reading") { model.stmt is app.dotledger.ui.MainVm.Stmt.Result || model.stmt is app.dotledger.ui.MainVm.Stmt.Error }
        val result=model.stmt
        verify(result is app.dotledger.ui.MainVm.Stmt.Result,"native two-page bKash PDF opens in review: $result")
        val statement=(result as app.dotledger.ui.MainVm.Stmt.Result).statement
        java.io.File(targetContext.cacheDir,"bkash-parsed.txt").writeText(statement.toString())
        verify(statement.rows.size==6&&statement.closing==131860L,"bKash rows span both pages without page furniture becoming entries")
        verify(statement.coverageEnd==LocalDate.of(2026,11,30),"bKash issue date does not replace statement coverage")
        val recharge=statement.rows.single{it.trxId=="BKRCHG04"}
        verify(recharge.time==java.time.LocalTime.of(22,4,5)&&!recharge.desc.contains("10:55:57"),"bKash time comes only from Date & Time, not a neighboring row")
        verify(statement.rows.single{it.trxId=="BKLOAN03"}.fee==690L,"bKash loan fee is not mistaken for its principal")
        verify(result.recon.added==5 && result.recon.missing.size==1,"clear rows are added on upload; the look-alike row waits: ${result.recon}")
        scrollToAndClick("per-row add did not update review","Add 100.00 on 2026-11-01") {
            (model.stmt as? app.dotledger.ui.MainVm.Stmt.Result)?.recon?.let{it.added==6&&it.missing.isEmpty()}==true&&!model.statementBusy
        }
        verify(main.dao.allTxns().count{it.account=="BKASH"}==7,"per-row add inserts the reviewed row alongside the five automatic ones")
        val final=main.dao.txnByTrxId("BKASH","BKFINAL06")!!
        verify(final.body!!.contains("Final description text retained for expense details")&&final.body.length>80,"imported expense retains the full statement description")
        awaitUi("Done button unavailable"){clickNode(text="Done")}
        awaitUi("review sheet did not close"){model.stmt==null}
        // Taps can land on the closing sheet, so retry until the tab or month has really changed.
        awaitUi("Activity navigation unavailable"){clickNode(description="Activity");delay(300);hasUiText("Search notes, categories or references")}
        awaitUi("November activity has not loaded") {
            hasUiText("Nov 2026")||run{clickNode(description="Previous month");delay(400);hasUiText("Nov 2026")}
        }
        val title=final.counterparty!!
        delay(400)
        awaitUi("expense statement details did not appear") {
            if(hasUiText("Statement description"))true else {
                clickNode(text=title);delay(300);hasUiText("Statement description")
            }
        }
        verify(hasUiText("Final description text retained for expense details"),"tapping an expense shows the full statement description")
        uiAutomation.takeScreenshot()?.let{bitmap->java.io.File(targetContext.cacheDir,"expense-details.png").outputStream().use{bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)};bitmap.recycle()}
        runOnMainSync{activity.finish()}
    }
    private suspend fun statementReimports() {
        val name="reimport-audit.db";targetContext.deleteDatabase(name)
        val ctx=object:ContextWrapper(targetContext){override fun getSharedPreferences(name:String,mode:Int)=baseContext.getSharedPreferences("reimport-$name",mode)}
        ctx.getSharedPreferences("ledger",Context.MODE_PRIVATE).edit().clear().commit()
        AppDatabase.create(targetContext,name).scoped { db ->
            val dao=db.dao();val prefs=Prefs(ctx);val gate=Mutations(db);val dues=DuesRepository(ctx,dao,gate)
            val ledger=LedgerRepository(ctx,dao,prefs,dues,gate);val statements=StatementRepository(ctx,dao,prefs,ledger,gate)
            val backups=BackupRepository(db,prefs,gate)
            ledger.onLedgerChanged={statements.refreshStored()}
            val day=LocalDate.of(2026,5,10)
            val original=StmtRow(day,-10000,89950,"Payment",trxId="REIMPORT118",fee=50)
            val first=Statement(Account.BKASH,listOf(original),100000,89950,day)
            verify(statements.reconcile(Account.BKASH,first).added==1,"first upload still fills a clear missing row")
            val entry=dao.txnByTrxId("BKASH","REIMPORT118")!!
            dao.updateTxn(entry.copy(category="My category",categoryLocked=true,note="Keep my note"))
            val sms=TxnEntity(account="BKASH",direction="OUT",amount=20000,balanceAfter=69950,
                timestamp=Util.startOf(day.plusDays(1)),category="Unchanged automatic category",categoryLocked=false,
                note="SMS note",source="SMS",body="Original SMS must remain untouched",trxId="SMSIMPORT118",dedupeKey="reimport-sms")
            val smsId=dao.insertTxn(sms)
            val smsRow=StmtRow(day.plusDays(1),-20000,69950,"Payment to a merchant from statement",trxId="SMSIMPORT118")
            val before=dao.includingDeleted();val balances=dao.allBalances()
            val projected=Account.entries.associateWith{Accounting.balance(it,dao.allTxns(),dao.allBalances())}
            val rich="Payment to Example Services Limited\nInvoice 118 — full statement description, retained beyond eighty characters"
            val richer=first.copy(rows=listOf(original.copy(desc=rich,balance=88888),smsRow),closing=12345,coverageEnd=day.plusDays(5))
            val repeated=statements.reconcile(Account.BKASH,richer)
            verify(repeated.descriptionOnly&&repeated.added==0&&repeated.matched==2,"repeat upload refreshes descriptions without inserting matched entries")
            val expected=before
            verify(statements.descriptions(dao.txnById(entry.id)!!).single().row.desc==rich,"repeat upload exposes the full corrected description through the retained statement link")
            verify(dao.includingDeleted()==expected,"re-import preserves IDs, categories, locks, notes, amounts, fees, times, balances, identities and original SMS")
            verify(dao.allBalances()==balances&&Account.entries.all{Accounting.balance(it,dao.allTxns(),dao.allBalances())==projected[it]},"changed statement closing, coverage and row balance cannot change ledger balances on re-import")
            verify(statements.descriptions(dao.txnById(smsId)!!).single().row.desc==smsRow.desc,"an existing SMS receives linked statement details without changing its body")
            val pending=StmtRow(day.plusDays(2),-5555,64445,"Previously missing payment",trxId="MISSING118")
            val withMissing=richer.copy(rows=richer.rows+pending,closing=64445)
            val missing=statements.reconcile(Account.BKASH,withMissing)
            verify(missing.added==0&&missing.missing.single().trxId=="MISSING118"&&dao.includingDeleted()==expected,"new rows in a repeat month wait for explicit review")
            val conflicting=withMissing.copy(rows=listOf(original.copy(amount=-11000,desc="Changed financial values"),smsRow,pending))
            verify(statements.reconcile(Account.BKASH,conflicting).conflicts.size==1&&dao.includingDeleted()==expected,"conflicting financial values never replace an entry during re-import")
            statements.refreshStored()
            verify(dao.allBalances()==balances,"background reconciliation cannot apply or remove a protected re-import closing balance")
            // The guard survives both a process/database reopen and encrypted backup/restore.
            val secret="reimport-backup-password".toCharArray()
            val saved=backups.exportBytes(secret)
            backups.restoreBytes(saved,secret);statements.refreshStored()
            verify(dao.allStatements().single().descriptionOnly&&dao.allBalances()==balances&&dao.includingDeleted()==expected,"encrypted restore preserves re-import protection and every existing ledger field")
            val legacyPlain=BackupCrypto.decrypt(saved,secret)
            val legacy=JSONObject(legacyPlain.toString(Charsets.UTF_8)).put("schema",6)
            val reviews=legacy.getJSONObject("tables").getJSONArray("statements")
            for(i in 0 until reviews.length())reviews.getJSONObject(i).remove("descriptionOnly")
            backups.restoreBytes(BackupCrypto.encrypt(legacy.toString().toByteArray(),secret),secret);statements.refreshStored()
            verify(dao.allBalances()==balances&&dao.allStatements().single().descriptionOnly,"schema 6 backups remain restorable without silently applying a pending statement")
            val invalid=JSONObject(BackupCrypto.decrypt(saved,secret).toString(Charsets.UTF_8))
            invalid.getJSONObject("tables").getJSONArray("statements").getJSONObject(0).put("descriptionOnly",2)
            var rejected=false
            try{backups.restoreBytes(BackupCrypto.encrypt(invalid.toString().toByteArray(),secret),secret)}catch(e:Exception){rejected=true}
            verify(rejected&&dao.allBalances()==balances&&dao.includingDeleted()==expected,"invalid backup protection flags are rejected before replacing ledger data")
            legacyPlain.fill(0);secret.fill('\u0000')
            statements.reconcile(Account.BKASH,withMissing)
            val explicit=statements.addMissing(Account.BKASH,listOf(pending))
            verify(explicit.added==1&&dao.txnByTrxId("BKASH","MISSING118")!=null,"explicit add still imports a reviewed missing row")
            verify(dao.txnById(entry.id)!!.let{it.category=="My category"&&it.note=="Keep my note"&&it.categoryLocked}&&dao.txnById(smsId)==sms.copy(id=smsId),"explicit additions preserve existing user edits and SMS metadata")
            // A duplicate-looking reference-free pair stays distinct after description corrections.
            val bankDay=day.minusMonths(1)
            val a=StmtRow(bankDay,-1000,9000,"Short one")
            val b=StmtRow(bankDay,-1000,8000,"Short two")
            val bank=Statement(Account.EBL,listOf(a,b),10000,8000,bankDay)
            verify(statements.reconcile(Account.EBL,bank).added==2,"first reference-free import retains separate equal-amount payments")
            val bankBefore=dao.includingDeleted().filter{it.account=="EBL"}
            val bankBalances=dao.allBalances()
            val revised=bank.copy(rows=listOf(a.copy(desc="Full description one"),b.copy(desc="Full description two")))
            val corrected=statements.reconcile(Account.EBL,revised)
            verify(corrected.added==0&&corrected.matched==2&&dao.includingDeleted().filter{it.account=="EBL"}.map{it.id}==bankBefore.map{it.id},"reference-free re-import uses post-balances without duplicating equal amounts")
            verify(bankBefore.map{statements.descriptions(it).single().row.desc}==listOf("Full description one","Full description two")&&dao.includingDeleted().filter{it.account=="EBL"}==bankBefore&&dao.allBalances()==bankBalances,"reference-free descriptions update through links while original entries and balances remain byte-for-byte unchanged")
            val stale=statements.addMissing(Account.EBL,revised.rows)
            verify(stale.added==0&&stale.skipped==2,"a stale add request cannot duplicate rows after their description identities change")
            dao.softDelete(bankBefore.last().id)
            val tombstones=dao.includingDeleted()
            statements.reconcile(Account.EBL,revised);statements.refreshStored()
            verify(dao.includingDeleted()==tombstones,"re-import never resurrects a deleted statement transaction")
            // An existing import without an old summary (legacy versions) is also treated as a repeat.
            val oldDay=day.minusMonths(2)
            val legacyId=dao.insertTxn(TxnEntity(account="DBBL",direction="OUT",amount=1000,balanceAfter=9000,
                timestamp=Util.startOf(oldDay)+12*60*60*1000L,category="Legacy category",note="Legacy note",source="STATEMENT",body="Old short title",dedupeKey="old-statement-key"))
            val legacyBank=Statement(Account.DBBL,listOf(StmtRow(oldDay,-1000,9000,"Long corrected legacy description")),10000,9000,oldDay)
            val legacyBalances=dao.allBalances()
            val legacyResult=statements.reconcile(Account.DBBL,legacyBank)
            verify(legacyResult.descriptionOnly&&legacyResult.added==0&&dao.txnById(legacyId)!!.body=="Old short title"&&statements.descriptions(dao.txnById(legacyId)!!).single().row.desc=="Long corrected legacy description"&&dao.allBalances()==legacyBalances,"legacy imported entries refresh safely even without a saved month summary")
        }
        AppDatabase.create(targetContext,name).scoped { db ->
            val dao=db.dao();val prefs=Prefs(ctx);val gate=Mutations(db);val dues=DuesRepository(ctx,dao,gate)
            val ledger=LedgerRepository(ctx,dao,prefs,dues,gate);val statements=StatementRepository(ctx,dao,prefs,ledger,gate)
            val before=dao.allBalances();statements.refreshStored()
            verify(dao.allStatements().filter{it.account in listOf("EBL","DBBL")}.all{it.descriptionOnly}&&dao.allBalances()==before,"re-import protection remains active after reopening the database")
        }
        targetContext.deleteDatabase(name)
    }
    /** A bKash DPS SMS the live receiver missed: the inbox check must record it and clear the posted reminder. */
    private suspend fun missedDps() {
        if(android.os.Build.VERSION.SDK_INT<29) return
        val name="missed-dps.db";targetContext.deleteDatabase(name)
        val ctx=object:ContextWrapper(targetContext){override fun getSharedPreferences(name:String,mode:Int)=baseContext.getSharedPreferences("missed-$name",mode)}
        ctx.getSharedPreferences("ledger",Context.MODE_PRIVATE).edit().clear().commit()
        AppDatabase.create(targetContext,name).scoped { db ->
            val dao=db.dao();val prefs=Prefs(ctx);val gate=Mutations(db);val dues=DuesRepository(ctx,dao,gate)
            val ledger=LedgerRepository(ctx,dao,prefs,dues,gate)
            val manager=targetContext.getSystemService(NotificationManager::class.java);manager.cancelAll()
            val now=System.currentTimeMillis();val day=86400000L
            fun idlc(tail:String,balance:String)="BDT 1,000 has been successfully deposited as installment in your IDLC Weekly DPS A/C 000000000000$tail. Current Balance is BDT $balance."
            ledger.ingest("IDLC",idlc("1111","26,000"),now-49*day)
            ledger.ingest("IDLC","Dear Client, maturity amount of BDT 26,400.50 against your IDLC Weekly DPS has been transferred.",now-42*day)
            ledger.ingest("IDLC",idlc("2222","1,000"),now-14*day)
            ledger.ingest("IDLC",idlc("2222","2,000"),now-7*day)
            ledger.rebuild();dues.sendDueReminders()
            val before=dao.activeDues().single()
            verify(before.title.contains("2222")&&before.nextDue==LocalDate.now().toEpochDay(),"only the running DPS account is due today")
            posted(manager,(10000+before.id).toInt())
            val paidAt=java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(java.time.ZoneId.systemDefault()).format(java.time.Instant.ofEpochMilli(now))
            val messages=listOf("Congratulations! DPS Payment of Tk 1,000.00 to IDLC Finance PLC is successful.  Balance Tk 320.00. TrxID DPSMISSED1 at $paidAt",
                "Your DPS instalment was received. Reference pending review 8812".replace("pending ","for "))
            val inbox=ContentResolver.wrap(object:ContentProvider() {
                override fun onCreate()=true
                override fun getType(uri:android.net.Uri):String?=null
                override fun insert(uri:android.net.Uri,values:ContentValues?):android.net.Uri?=null
                override fun delete(uri:android.net.Uri,selection:String?,selectionArgs:Array<out String>?)=0
                override fun update(uri:android.net.Uri,values:ContentValues?,selection:String?,selectionArgs:Array<out String>?)=0
                override fun query(uri:android.net.Uri,projection:Array<out String>?,selection:String?,selectionArgs:Array<out String>?,sortOrder:String?):android.database.Cursor =
                    android.database.MatrixCursor(arrayOf("address","body","date")).apply { messages.forEach { addRow(arrayOf<Any>("bKash",it,now)) } }
            })
            prefs.lastSyncAt=now-day
            val stats=ledger.syncRecent(inbox,announce=true)
            verify(stats.caught==1&&stats.unread==1,"inbox check reports one missed and one unreadable payment SMS")
            val after=dao.activeDues().single()
            verify(after.id==before.id&&after.nextDue==before.nextDue+7,"missed bKash DPS payment moves the running plan one week ahead")
            awaitUi("paid DPS reminder is cleared"){manager.activeNotifications.none{it.id==(10000+before.id).toInt()}}
            posted(manager,300002);posted(manager,300003)
            dues.sendDueReminders()
            verify(manager.activeNotifications.none{it.id==(10000+before.id).toInt()},"paid DPS reminder does not come back")
            manager.cancelAll()
            val again=ledger.syncRecent(inbox,announce=true)
            verify(again.caught==0&&again.unread==0,"known messages are not announced twice")
            dao.insertTxn(TxnEntity(account="BKASH",direction="OUT",amount=100000,category=Categories.DPS,counterparty="DPS Payment · IDLC Finance PLC",
                body="DPS Payment · IDLC Finance PLC",timestamp=now-21*day,source="STATEMENT",dedupeKey="statement-dps"))
            dao.updateDue(after.copy(everyDays=0,nextDue=after.nextDue+24))
            ledger.rebuild()
            val healed=dao.activeDues().single()
            verify(healed.everyDays==7&&healed.nextDue==after.nextDue,"statement DPS rows join the weekly plan and a stale monthly date is replaced")
        }
        targetContext.deleteDatabase(name)
    }
    /** Data exactly as 1.20 left it after SMS arrived hours late, then the 1.21 inbox re-read and repair. */
    private suspend fun lateMessages() {
        if(android.os.Build.VERSION.SDK_INT<29) return
        val name="late-sms.db";targetContext.deleteDatabase(name)
        val ctx=object:ContextWrapper(targetContext){override fun getSharedPreferences(name:String,mode:Int)=baseContext.getSharedPreferences("late-$name",mode)}
        ctx.getSharedPreferences("ledger",Context.MODE_PRIVATE).edit().clear().commit()
        AppDatabase.create(targetContext,name).scoped { db ->
            val dao=db.dao();val prefs=Prefs(ctx);val gate=Mutations(db);val dues=DuesRepository(ctx,dao,gate)
            val ledger=LedgerRepository(ctx,dao,prefs,dues,gate)
            val zone=java.time.ZoneId.systemDefault();val day=86400000L;val now=System.currentTimeMillis()
            // The day of the late messages, so the check also holds shortly after midnight.
            val today=java.time.Instant.ofEpochMilli(now-6*3600000L).atZone(zone).toLocalDate()
            val opened=today.minusDays(36);val due=today.plusDays(3)
            fun at(d:LocalDate,h:Int)=d.atTime(h,0).atZone(zone).toInstant().toEpochMilli()
            fun dmy(d:LocalDate)=java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy").format(d)
            data class Sms(val from:String,val body:String,val sent:Long,val arrived:Long=sent)
            val sent=now-5*3600000L;val arrived=now-600000L
            fun idlc(balance:String)="BDT 1,000 has been successfully deposited as installment in your IDLC Weekly DPS A/C 000000000000005678. Current Balance is BDT $balance."
            fun bkash(id:String,d:LocalDate)="Congratulations! DPS Payment of Tk 1,000.00 to IDLC Finance PLC is successful.  Balance Tk 210.40. TrxID $id at ${dmy(d)} 09:26"
            val notice="Tk 2073.50  will be deducted from your bKash Account as Loan instalment on ${dmy(due)}. To repay your Loan now, please log in to bKash App: https://bka.sh/x"
            val call="সময় 00:00:32,কাটা হয়েছে 0.50 Taka,বর্তমান ব্যালেন্স 62.50 Taka"
            val lastPaid=at(today,0)
            val matured=opened.minusDays(12)
            val inbox=listOf(
                Sms("IDLC",idlc("26,000").replace("5678","1234"),at(matured.minusDays(7),14)),
                Sms("IDLC","Dear Client, maturity amount of BDT 26,400.50 against your IDLC Weekly DPS A/C 000000000000001234 has been sent to your bKash account. For enquiries: 16409\nFeedback: https://apps.idlc.com/x\nAccount Statement: https://apps.idlc.com/bkash",at(matured,12)),
                Sms("IDLC","Dear Client, your Weekly DPS A/C 000000000000005678 with IDLC has been opened on 23 Nov 2026 with installment of BDT 1,000. For enquires: 16409",at(opened,20)),
                Sms("IDLC",idlc("3,000"),at(opened.plusDays(14),18)),Sms("IDLC",idlc("4,000"),at(opened.plusDays(21),17)),
                Sms("bKash","You have received Loan of Tk 6,000.00 from City Bank in your bKash Account. Your first repayment of TK 2073.50 is due on ${dmy(due)}.",now-4*day),
                Sms("bKash",bkash("LATEDPS28",opened.plusDays(28)),at(opened.plusDays(28),9)),
                Sms("bKash",bkash("LATEDPS36",today),lastPaid,arrived),Sms("IDLC",idlc("6,000"),sent,arrived),
                Sms("bKash",notice,sent,arrived),Sms("Teletalk",call,sent,arrived))
            // 1.20 stored late messages by sent time (live) and again by arrival time (inbox).
            for(m in inbox.filter{it.body!=notice&&it.body!=call})ledger.ingest(m.from,m.body,m.sent)
            for((i,t) in listOf(sent,arrived).withIndex()) {
                dao.insertTxn(TxnEntity(account="BKASH",direction="OUT",amount=207350,category=Categories.LOAN_REPAY,timestamp=t,receivedAt=t,source="SMS",sender="bKash",body=notice,dedupeKey="false-payment-$i"))
                val key=Util.sha1("PHONE|"+call.trim())
                dao.insertTxn(TxnEntity(account="PHONE",direction="OUT",amount=50,balanceAfter=6250,category="Call",timestamp=t,receivedAt=t,source="SMS",sender="Teletalk",body=call,dedupeKey="$key:$t"))
            }
            dao.insertDpsEvent(DpsEventEntity(provider="IDLC",type="INSTALLMENT",amount=100000,balance=600000,weekly=true,accountTail="5678",timestamp=arrived,dedupeKey="late-copy"))
            dues.rebuild(dao.allTxns());dues.stop(dao.dpsDues().single{it.title.contains("5678")})
            val broken=Accounting.balance(Account.BKASH,dao.allTxns(),dao.allBalances()).amount
            verify(broken==21040L-2*207350L&&dao.activeDues().none{it.kind=="DPS"},"1.20 state matches the report: bKash -3,936.60 and no DPS due ($broken)")

            val resolver=ContentResolver.wrap(object:ContentProvider() {
                override fun onCreate()=true
                override fun getType(uri:android.net.Uri):String?=null
                override fun insert(uri:android.net.Uri,values:ContentValues?):android.net.Uri?=null
                override fun delete(uri:android.net.Uri,selection:String?,selectionArgs:Array<out String>?)=0
                override fun update(uri:android.net.Uri,values:ContentValues?,selection:String?,selectionArgs:Array<out String>?)=0
                override fun query(uri:android.net.Uri,projection:Array<out String>?,selection:String?,selectionArgs:Array<out String>?,sortOrder:String?):android.database.Cursor =
                    android.database.MatrixCursor(arrayOf("address","body","date","date_sent")).apply { inbox.forEach { addRow(arrayOf<Any>(it.from,it.body,it.arrived,it.sent)) } }
            })
            ledger.importInbox(resolver,0){};ledger.rebuild()
            verify(Accounting.balance(Account.BKASH,dao.allTxns(),dao.allBalances()).amount==21040L,"repair restores the bKash balance to 210.40")
            val loan=dao.openLoans().single()
            verify(LoanMath.remaining(loan)==600000L&&loan.nextDue==due.toEpochDay(),"announced deduction is not a repayment; the loan is due on the announced day")
            val dps=dao.activeDues().single{it.kind=="DPS"}
            verify(dps.everyDays==7&&dps.paid==600000L&&dps.nextDue==opened.plusDays(42).toEpochDay(),"running DPS is back, weekly, on its own weekday: $dps")
            verify(dao.allTxns().count{it.account=="PHONE"}==1,"a late SMS stored twice is reduced to one entry")
            val before=dao.includingDeleted();ledger.importInbox(resolver,0){};ledger.rebuild()
            verify(dao.includingDeleted()==before&&dao.activeDues().size==2,"reading the inbox again changes nothing")

            val old=dao.observeFinishedDps().first().single()
            verify(old.title.contains("1234")&&old.principal==2640050L&&old.paid==2600000L&&old.nextDue==matured.toEpochDay(),"matured DPS is listed as finished with its payout: $old")
            // Everything below arrives live, with no action from the user.
            ledger.ingest("bKash","Your Digital Loan Repayment of Tk 2,073.50 is successful. Balance Tk 50.00. TrxID LATELOAN1 at ${dmy(LocalDate.now())} 23:59",now+1000,live=true,arrivedAt=now+1000)
            verify(dao.openLoans().single().let{it.nextDue==due.plusMonths(1).toEpochDay()&&LoanMath.remaining(it)==600000L-207350L},"repayment SMS alone moves the loan on")
            ledger.ingest("IDLC","Dear Client, maturity amount of BDT 6,100.00 against your IDLC Weekly DPS A/C 000000000000005678 has been sent to your bKash account.",now+2000,live=true,arrivedAt=now+2000)
            verify(dao.activeDues().none{it.kind=="DPS"}&&dao.observeFinishedDps().first().size==2,"maturity SMS alone finishes the running DPS")
        }
        targetContext.getSystemService(NotificationManager::class.java).cancelAll()
        targetContext.deleteDatabase(name)
    }
    private suspend fun persistence() {
        val name="persistence-audit.db";targetContext.deleteDatabase(name)
        val ctx=object:ContextWrapper(targetContext){override fun getSharedPreferences(name:String,mode:Int)=baseContext.getSharedPreferences("audit-$name",mode)}
        ctx.getSharedPreferences("ledger",Context.MODE_PRIVATE).edit().clear().commit()
        AppDatabase.create(targetContext,name).scoped { db ->
            val dao=db.dao();val prefs=Prefs(ctx);val gate=Mutations(db);val dues=DuesRepository(ctx,dao,gate)
            val ledger=LedgerRepository(ctx,dao,prefs,dues,gate);val statements=StatementRepository(ctx,dao,prefs,ledger,gate);val backups=BackupRepository(db,prefs,gate)
            val now=System.currentTimeMillis()
            ledger.addBalance(Account.BKASH,100000,now-10000,"opening","MANUAL")
            ledger.addManual(Account.BKASH,Direction.OUT,5000,"Food","Dinner")
            verify(Accounting.balance(Account.BKASH,dao.allTxns(),dao.allBalances()).amount==95000L,"manual expense changes bank balance")
            ledger.addBalance(Account.BKASH,120000,now-10000,"opening","MANUAL")
            verify(dao.allBalances().size==1 && Accounting.balance(Account.BKASH,dao.allTxns(),dao.allBalances()).amount==115000L,"corrected snapshot upserts")
            val body="সময় 00:00:32,কাটা হয়েছে 0.50 Taka,বর্তমান ব্যালেন্স 62.50 Taka"
            verify(ledger.ingest("Teletalk",body,now)==Outcome.ADDED,"operator SMS accepted")
            verify(ledger.ingest("Teletalk",body,now+1000)==Outcome.DUPLICATE,"receiver/inbox duplicates suppressed")
            verify(ledger.ingest("Teletalk",body,now+86400000)==Outcome.ADDED,"identical next-day message is a new transaction")

            val date=LocalDate.of(2026,11,20)
            val row=StmtRow(date,-10000,90000,"Payment",trxId="AUDITREF01",fee=50)
            val statement=Statement(Account.EBL,listOf(row),100050,90000,date)
            val pending=statements.reconcile(Account.EBL,statement)
            verify(pending.added==1 && pending.missing.isEmpty() && dao.allTxns().count{it.account=="EBL"}==1,"a clear missing statement row is added on upload")
            verify(dao.allStatements().single().let{it.missing==0&&it.matched==1},"review counters persist")
            val closing=dao.allBalances().single{it.account=="EBL"}
            verify(closing.kind=="STATEMENT" && closing.timestamp==date.plusDays(1).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()-1,"closing covers end of day")
            ledger.addBalance(Account.EBL,999999,date.atTime(8,0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(),"morning")
            verify(Accounting.balance(Account.EBL,dao.allTxns(),dao.allBalances()).amount==90000L,"morning SMS cannot beat later closing")
            val corrected=statement.copy(rows=listOf(row.copy(amount=-11000,balance=89000)),closing=89000)
            val conflict=statements.reconcile(Account.EBL,corrected)
            verify(conflict.conflicts.size==1,"TrxID value mismatch is a conflict")
            statements.resolve(Account.EBL,conflict.conflicts.single())
            verify(dao.allBalances().single{it.kind=="STATEMENT"}.amount==89000L,"corrected statement replaces closing")
            verify(dao.allStatements().single().missing==0,"conflict resolution updates saved summary")

            val sms="Your A/C credited BDT 500.00. Balance BDT 5000.00. TrxID UPGRADE1234"
            dao.insertTxn(TxnEntity(account="EBL",direction="IN",amount=50000,category="Received",timestamp=now,source="STATEMENT",trxId="UPGRADE1234",dedupeKey="statement-upgrade"))
            ledger.ingest("EBL",sms,now)
            val upgraded=dao.txnByTrxId("EBL","UPGRADE1234")!!
            verify(upgraded.source=="SMS","statement row upgraded in place")
            ledger.ingest("EBL",sms,now+500)
            verify(dao.includingDeleted().count{it.trxId=="UPGRADE1234"}==1,"upgraded SMS stays deduplicated")
            ledger.delete(upgraded);ledger.ingest("EBL",sms,now+1000)
            verify(dao.txnByTrxId("EBL","UPGRADE1234")!!.deleted,"deleted transaction stays deleted on import")

            dao.insertTxn(TxnEntity(account="DBBL",direction="OUT",amount=50000,category="Food",timestamp=now,source="STATEMENT",trxId="FEEUPGRADE1",dedupeKey="principal-fee-test"))
            val feeId=dao.insertTxn(TxnEntity(account="DBBL",direction="OUT",amount=500,category="Fees",timestamp=now,source="STATEMENT",body="Transaction fee",dedupeKey="separate-fee-test"))
            ledger.ingest("16216","Payment Tk 500.00 successful. Fee Tk 5.00. Balance Tk 1000.00. TrxID FEEUPGRADE1",now)
            verify(dao.txnById(feeId)!!.deleted,"separate statement fee merges when SMS embeds that fee")
            verify(Accounting.projected(dao.allTxns().filter{it.account=="DBBL"}).sumOf{it.amount+it.fee}==50500L,"fee is counted exactly once")
            dao.insertTxn(TxnEntity(account="EBL",direction="IN",amount=10000,category="Received",timestamp=now,source="STATEMENT",trxId="CONFLICT123",dedupeKey="conflict-test"))
            ledger.ingest("EBL","BDT 200.00 credited. Balance BDT 2000.00. TrxID CONFLICT123",now)
            verify(dao.txnByTrxId("EBL","CONFLICT123")!!.amount==10000L && dao.allUnmatched().any{it.reason!=null},"conflicting SMS does not overwrite statement silently")
            ledger.acceptSmsConflict(dao.allUnmatched().first{it.reason!=null})
            verify(dao.txnByTrxId("EBL","CONFLICT123")!!.amount==20000L,"explicit SMS review changes the selected source")

            prefs.setTheme("dark");prefs.setUserName("Backup Test");prefs.setLowLimit(Account.BKASH,12300);prefs.addCustomCat(Direction.OUT,"Books")
            dao.upsertRule(RuleEntity("coffee","Food"));dues.save(DueEntity(kind="CUSTOM",title="Rent",amount=100000,firstDue=date.toEpochDay(),nextDue=date.toEpochDay(),createdAt=now,dedupeKey="custom-backup"))
            dao.insertDpsEvent(DpsEventEntity(provider="IDLC",type="INSTALLMENT",amount=100000,balance=2300000,weekly=true,accountTail="1111",timestamp=now,dedupeKey="backup-dps-event"))
            dues.rebuild(dao.allTxns());dues.stop(dao.dpsDues().single())
            dao.insertUnmatched(UnmatchedEntity(account="BKASH",sender="bKash",body="Synthetic unrecognized financial notice",timestamp=now,dedupeKey="backup-unmatched"))
            val count=dao.includingDeleted().size;val secret="backup-audit-password".toCharArray()
            val file=backups.exportBytes(secret)
            ledger.eraseAll()
            verify(dao.includingDeleted().isEmpty() && !prefs.trackingEnabled,"erase is complete and pauses tracking")
            verify(ledger.ingest("EBL",sms,now+2000)==Outcome.IGNORED,"paused tracking cannot repopulate erased data")
            backups.restoreBytes(file,secret)
            verify(dao.includingDeleted().size==count,"backup round trip preserves transactions and tombstones")
            verify(dao.rules().size==1 && dao.allDues().any{it.title=="Rent"} && dao.allLines().isNotEmpty(),"backup includes rules, dues and statement rows")
            verify(dao.dpsEvents().single().let{it.weekly==true&&it.balance==2300000L} && dao.dpsDues().single().let{it.userStopped&&!it.active},"backup restores DPS events and stopped plan state")
            verify(dao.allUnmatched().any{it.dedupeKey=="backup-unmatched"},"backup restores unmatched messages")
            verify(prefs.theme.value=="dark" && prefs.userName.value=="Backup Test" && prefs.lowLimit(Account.BKASH)==12300L && "Books" in prefs.customCats(Direction.OUT),"preferences round trip")
            val journal=JSONObject(BackupCrypto.decrypt(file,secret).toString(Charsets.UTF_8)).getJSONObject("preferences")
            journal.getJSONObject("user_name").put("value","Recovered settings")
            gate.run { db.openHelper.writableDatabase.execSQL("INSERT OR REPLACE INTO restore_journal(id,preferences) VALUES(1,?)",arrayOf(journal.toString())) }
            prefs.setUserName("Before crash recovery");backups.completePendingRestore()
            verify(prefs.userName.value=="Recovered settings","committed restore settings recover after interruption")
            backups.restoreBytes(file,secret)
            var rejected=false;try{backups.restoreBytes(file,"wrong-password".toCharArray())}catch(e:Exception){rejected=true}
            verify(rejected&&dao.includingDeleted().size==count,"wrong password leaves data unchanged")
            val plain=BackupCrypto.decrypt(file,secret);val invalid=JSONObject(plain.toString(Charsets.UTF_8))
            val txns=invalid.getJSONObject("tables").getJSONArray("txns");txns.put(txns.getJSONObject(0))
            rejected=false;try{backups.restoreBytes(BackupCrypto.encrypt(invalid.toString().toByteArray(),secret),secret)}catch(e:Exception){rejected=true}
            verify(rejected&&dao.includingDeleted().size==count&&prefs.userName.value=="Backup Test","constraint failure rolls back the entire restore")
            if(android.os.Build.VERSION.SDK_INT>=33) {
                shell("pm grant ${targetContext.packageName} android.permission.POST_NOTIFICATIONS")
                shell("appops set --uid ${targetContext.packageName} POST_NOTIFICATION ignore")
                prefs.setLowLimit(Account.BKASH,5000000)
                ledger.checkAlerts();verify(!prefs.lowNotified(Account.BKASH),"blocked notifications do not consume low alert")
                shell("appops set --uid ${targetContext.packageName} POST_NOTIFICATION allow")
                ledger.checkAlerts();verify(prefs.lowNotified(Account.BKASH),"low alert delivered after notifications enabled")
                val manager=targetContext.getSystemService(NotificationManager::class.java)
                verify(posted(manager,500000).notification.color==0xFFD71921.toInt(),"low-balance notification uses urgent red")
                val before=posted(manager,500000).postTime
                ledger.checkAlerts();verify(manager.activeNotifications.firstOrNull{it.id==500000}?.postTime==before,"same low balance does not spam")
                ledger.setBalance(Account.BKASH,10000000);ledger.checkAlerts()
                verify(!prefs.lowNotified(Account.BKASH),"balance recovery re-arms the limit alert")
            }
            // A repayment SMS must remove only its own loan reminder, without user action.
            shell("pm grant ${targetContext.packageName} android.permission.POST_NOTIFICATIONS")
            shell("appops set --uid ${targetContext.packageName} POST_NOTIFICATION allow")
            app.dotledger.notify.Notifier.createChannels(ctx)
            val manager=targetContext.getSystemService(NotificationManager::class.java)
            val today=LocalDate.now().toEpochDay()
            val loanId=dao.insertDue(DueEntity(kind=DueKind.LOAN,title="City Bank loan",amount=17250,
                firstDue=today,nextDue=today,principal=50000,createdAt=now-100000,dedupeKey="cancel-loan"))
            val otherId=dao.insertDue(DueEntity(kind=DueKind.LOAN,title="Other loan",amount=103540,
                firstDue=today,nextDue=today,principal=300000,createdAt=now-90000,dedupeKey="keep-loan"))
            fun visible(id:Long)=manager.activeNotifications.any{it.id==(10000+id).toInt()}
            dues.sendDueReminders()
            awaitUi("loan notifications did not post"){visible(loanId)&&visible(otherId)}
            verify(visible(loanId)&&visible(otherId),"both loan reminders are posted")
            verify(posted(manager,(10000+loanId).toInt()).notification.color==0xFFD71921.toInt(),"due-today notification uses urgent red")
            val repayment="Your Digital Loan Repayment of Tk 500.40 is successful. Balance Tk 95.20. TrxID CANCELLOAN1"
            verify(ledger.ingest("bKash",repayment,now+3000,live=true)==Outcome.ADDED,"repayment SMS is recorded automatically")
            verify(!dao.allLoans().first{it.id==loanId}.active,"repayment closes the loan")
            awaitUi("repaid loan notification automatically removed"){!visible(loanId)}
            verify(visible(otherId),"unrelated loan reminder is preserved")
            // Existing installations may already contain an inactive loan with a visible alert.
            app.dotledger.notify.Notifier.reminder(ctx,loanId,"Stale loan reminder","Already paid")
            // Posting is asynchronous: wait until the stale alert is showing before reconciling.
            awaitUi("stale loan reminder did not post"){visible(loanId)}
            dues.sendDueReminders()
            awaitUi("scheduled/resume reconciliation clears legacy paid-loan alerts"){!visible(loanId)&&visible(otherId)}
            dao.insertTxn(TxnEntity(account="BKASH",direction="OUT",amount=103540,category=Categories.LOAN_REPAY,
                timestamp=now+4000,source="STATEMENT",dedupeKey="historical-loan-installment"))
            dues.rebuild(dao.allTxns())
            verify(dao.allLoans().first{it.id==otherId}.active && !visible(otherId),"historical installment clears obsolete due-date alert")
            dao.insertTxn(TxnEntity(account="BKASH",direction="OUT",amount=196460,category=Categories.LOAN_REPAY,
                timestamp=now+5000,source="STATEMENT",dedupeKey="historical-loan-payoff"))
            app.dotledger.notify.Notifier.reminder(ctx,otherId,"Loan reminder","Payment due")
            awaitUi("loan reminder did not post"){visible(otherId)}
            dues.rebuild(dao.allTxns())
            verify(!dao.allLoans().first{it.id==otherId}.active,"historical full repayment closes the loan")
            awaitUi("historical full repayment clears its reminder"){!visible(otherId)}
            dues.sendDueReminders()
            verify(!visible(loanId)&&!visible(otherId),"paid loan reminders stay cleared on later worker runs")
            val soonId=dao.insertDue(DueEntity(kind="CUSTOM",title="Upcoming color check",amount=10000,
                firstDue=today+1,nextDue=today+1,createdAt=now,dedupeKey="notice-color-upcoming"))
            dues.sendDueReminders()
            verify(posted(manager,(10000+soonId).toInt()).notification.color==0xFFB77C20.toInt(),"approaching due uses amber notification")
            app.dotledger.notify.Notifier.dps(ctx,"COLORCHECK","Installment recorded","Payment confirmed")
            verify(posted(manager,400000+("COLORCHECK".hashCode() and 0xFFFF)).notification.color==0xFF28705C.toInt(),"confirmed installment uses green notification")
            if(android.os.Build.VERSION.SDK_INT>=29) {
                // A refresh must not report success or advance its checkpoint if the inbox cannot be read.
                fun inbox(available:Boolean):ContentResolver = ContentResolver.wrap(object:ContentProvider() {
                    override fun onCreate()=true
                    override fun getType(uri:android.net.Uri):String?=null
                    override fun insert(uri:android.net.Uri,values:ContentValues?):android.net.Uri?=null
                    override fun delete(uri:android.net.Uri,selection:String?,selectionArgs:Array<out String>?)=0
                    override fun update(uri:android.net.Uri,values:ContentValues?,selection:String?,selectionArgs:Array<out String>?)=0
                    override fun query(uri:android.net.Uri,projection:Array<out String>?,selection:String?,selectionArgs:Array<out String>?,sortOrder:String?):android.database.Cursor? {
                        if(!available)return null
                        return android.database.MatrixCursor(arrayOf("address","body","date")).apply {
                            addRow(arrayOf("EBL","BDT 250.00 credited. Balance BDT 2250.00. TrxID REFRESH114",System.currentTimeMillis()))
                        }
                    }
                })
                val checkpoint=prefs.lastSyncAt
                var failed=false
                try{ledger.syncRecent(inbox(false))}catch(e:IllegalStateException){failed=true}
                verify(failed && prefs.lastSyncAt==checkpoint,"unavailable inbox fails refresh without advancing checkpoint")
                val refreshed=ledger.syncRecent(inbox(true))
                verify(refreshed.added==1 && dao.txnByTrxId("EBL","REFRESH114")!=null,"refresh fetches and records inbox transaction")
                verify(prefs.lastSyncAt>0,"successful refresh saves its checkpoint")
                verify(ledger.syncRecent(inbox(true)).added==0,"repeated refresh does not duplicate a financial SMS")
            }
            val historicDay=LocalDate.of(2026,9,1)
            val globalId=dao.insertTxn(TxnEntity(account="BKASH",direction="OUT",amount=9876,balanceAfter=123456,
                category="Food",timestamp=Util.startOf(historicDay.plusMonths(1).plusDays(10)),source="SMS",body="Synthetic reference record",trxId="GLOBALREF116",dedupeKey="global-ref-test"))
            val globalRow=StmtRow(historicDay,-9876,123456,"Send Money",trxId="GLOBALREF116")
            val globalReview=statements.reconcile(Account.BKASH,Statement(Account.BKASH,listOf(globalRow),null,123456,historicDay))
            verify(globalReview.matched==1&&globalReview.missing.isEmpty(),"exact TrxID matches outside the amount-only date window")
            verify(statements.descriptions(dao.txnById(globalId)!!).single().row.desc=="Send Money","exact reference retains statement details across different SMS and statement months")
            val already=statements.addMissing(Account.BKASH,listOf(globalRow))
            verify(already.added==0&&already.skipped==1&&dao.txnById(globalId)!=null,"already-recorded add reports a skip without duplicating")
            dao.insertTxn(TxnEntity(account="DBBL",direction="OUT",amount=111,balanceAfter=555,category="Other",timestamp=Util.startOf(historicDay),source="STATEMENT",body="Old positional entry",dedupeKey="s:DBBL:2026-09:0"))
            val correctedRow=StmtRow(historicDay.plusDays(1),-222,777,"New row after corrected upload")
            val correctedReview=statements.reconcile(Account.DBBL,Statement(Account.DBBL,listOf(correctedRow),null,777,historicDay.plusDays(1)))
            verify(correctedReview.descriptionOnly&&correctedReview.added==0&&correctedReview.missing.size==1,"legacy imported months require review before inserting a corrected row")
            val correctedAdd=statements.addMissing(Account.DBBL,correctedReview.missing)
            verify(correctedAdd.added==1&&correctedAdd.missing.isEmpty(),"old positional import key cannot block an explicitly reviewed corrected row")
            val duplicateRow=StmtRow(LocalDate.of(2026,8,1),-333,888,"Two confirmed indistinguishable statement entries")
            val duplicates=statements.reconcile(Account.DBBL,Statement(Account.DBBL,listOf(duplicateRow,duplicateRow),null,888,duplicateRow.date))
            verify(duplicates.added==2&&duplicates.missing.isEmpty(),"duplicate-looking rows retain separate import identities")
            if(android.os.Build.VERSION.SDK_INT>=35) {
                val fixture=eblPdfFixture()
                val provider=object:ContentProvider() {
                    override fun onCreate()=true
                    override fun getType(uri:android.net.Uri)="application/pdf"
                    override fun query(uri:android.net.Uri,projection:Array<out String>?,selection:String?,selectionArgs:Array<out String>?,sortOrder:String?):android.database.Cursor?=null
                    override fun insert(uri:android.net.Uri,values:ContentValues?):android.net.Uri?=null
                    override fun delete(uri:android.net.Uri,selection:String?,selectionArgs:Array<out String>?)=0
                    override fun update(uri:android.net.Uri,values:ContentValues?,selection:String?,selectionArgs:Array<out String>?)=0
                    override fun openFile(uri:android.net.Uri,mode:String)=android.os.ParcelFileDescriptor.open(fixture,android.os.ParcelFileDescriptor.MODE_READ_ONLY)
                }
                val read=statements.read(ContentResolver.wrap(provider),android.net.Uri.parse("content://audit/ebl.pdf"),null)
                verify(read is StatementRepository.ReadResult.Ok,"native EBL PDF layout is readable: $read")
                java.io.File(targetContext.cacheDir,"ebl-extracted.txt").writeText((read as StatementRepository.ReadResult.Ok).text)
                val parsed=StatementParser.parse(read.text)
                verify(parsed.account==Account.EBL && parsed.rows.size==9,"EBL columns produce nine transactions excluding opening balance: ${parsed.account} ${parsed.rows.size} ${parsed.rows.map{it.desc}}")
                verify(parsed.opening==6025L && parsed.closing==1056025L,"EBL opening and final balance parsed from separate columns")
                verify(parsed.rows.map{it.amount}==listOf(4000000L,950000L,-3000000L,-350000L,-400000L,-275000L,300000L,-150000L,-25000L),"native EBL debit/credit placement determines direction")
                val purchase=parsed.rows.first{it.amount==-350000L}
                verify(purchase.date==LocalDate.of(2026,6,7) && purchase.desc.contains("value date:05-JUN-26") && purchase.desc.contains("//006SETL00000001W"),"booking date and complete multiline description stay separate")
                verify(parsed.coverageEnd==LocalDate.of(2026,11,30),"PDF period coverage survives header extraction")
                val eblSms="AC 000***000 is debited with BDT 3500 as VISA POS TXN on 07-JUN-26 12:00:00 PM Balance is BDT 16060.25 Thanks. EBL Helpline 16230"
                ledger.ingest("EBL",eblSms,Util.startOf(LocalDate.of(2026,6,7))+12*60*60*1000L)
                val smsTxn=dao.allTxns().first{it.body==eblSms}
                dao.updateTxn(smsTxn.copy(note="Personal note",category="Shopping",categoryLocked=true))
                val checked=statements.reconcile(Account.EBL,parsed)
                verify(checked.matched==9 && checked.added==8 && checked.missing.isEmpty() && checked.extra.isEmpty(),"statement enriches an existing SMS and adds the rest without a duplicate")
                val descriptions=statements.descriptions(smsTxn)
                verify(descriptions.single().row.desc==purchase.desc && purchase.desc.length>80,"transaction details retrieve the full stored statement description")
                verify(dao.txnById(smsTxn.id)!!.let{it.body==eblSms&&it.note=="Personal note"&&it.categoryLocked},"statement description lookup preserves original SMS and user edits")
                val start=Util.startOf(LocalDate.of(2026,6,1));val end=Util.startOf(LocalDate.of(2026,7,1))-1
                verify(dao.txnsBetween("EBL",start,end).size==9,"missing rows import once")
                val lateSms="AC 000***000 is debited with BDT 4000 as EBL ATM Cash Withdrawal on 08-JUN-26 12:00:00 PM Balance is BDT 12060.25 Thanks. EBL Helpline 16230"
                ledger.ingest("EBL",lateSms,Util.startOf(LocalDate.of(2026,6,8))+12*60*60*1000L)
                val upgraded=dao.allTxns().first{it.body==lateSms}
                verify(dao.txnsBetween("EBL",start,end).size==9 && upgraded.source=="SMS","unreferenced EBL statement row upgrades by unique amount and post-balance")
                verify(statements.descriptions(upgraded).single().row.desc.contains("//133ATMS000000002"),"statement description remains available after a later SMS upgrade")
                val richBackup=backups.exportBytes(secret)
                ledger.eraseAll();backups.restoreBytes(richBackup,secret)
                verify(statements.descriptions(dao.txnById(smsTxn.id)!!).single().row.desc==purchase.desc,"full statement descriptions survive encrypted backup/restore")
                fixture.delete()
            }
            val generation=prefs.generation;ledger.eraseAll();ledger.resumeTracking()
            verify(ledger.ingest("EBL",sms,now,expectedGeneration=generation)==Outcome.IGNORED,"old import generation cannot write after erase")
            plain.fill(0);secret.fill('\u0000')
        }
        targetContext.deleteDatabase(name)
    }
}
