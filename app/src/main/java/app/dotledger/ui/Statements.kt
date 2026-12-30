package app.dotledger.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dotledger.data.StatementEntity
import app.dotledger.model.Account
import app.dotledger.ui.theme.N
import java.time.YearMonth
import kotlin.math.abs

/** Per-account statement status for [month] + upload button. */
@Composable
fun StatementsCard(month: YearMonth, saved: List<StatementEntity>, onUpload: () -> Unit) {
    val c = N.c
    NCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            DotIcon(DotIcons.LOG, 14.dp, c.red)
            Spacer(Modifier.width(10.dp))
            Caption("Statements", color = c.text)
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(app.dotledger.ui.theme.NothingRed).tap(onUpload),
                contentAlignment = Alignment.Center,
            ) { DotIcon(DotIcons.PLUS, 14.dp, Color.White) }
        }
        Spacer(Modifier.height(16.dp))
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(Account.BKASH, Account.EBL, Account.DBBL).forEach { a ->
                // The selected month if a statement covers it, otherwise the latest one before it:
                // statements arrive after their month ends, so early in a month this is last month's.
                val s = saved.filter { it.account == a.name && it.month <= month.toString() }.maxByOrNull { it.month }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Caption(a.label, Modifier.width(80.dp), color = c.text)
                    Spacer(Modifier.weight(1f))
                    if (s != null && s.month != month.toString()) {
                        Caption(Fmt.monthLabel(YearMonth.parse(s.month)).substringBefore(' '), size = 12.sp)
                        Spacer(Modifier.width(10.dp))
                    }
                    when {
                        s == null -> Caption("—")
                        s.missing == 0 && s.extra == 0 -> { DotText("OK", pitch = 2.dp, color = c.text) }
                        else -> Caption(listOfNotNull(
                            s.missing.takeIf { it > 0 }?.let { "$it to review" },
                            s.extra.takeIf { it > 0 }?.let { "$it not in statement" },
                        ).joinToString(" · "), color = c.red, size = 12.sp)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatementSheet(vm: MainVm) {
    val s = vm.stmt ?: return
    // A sheet keeps the height it opened with ("Reading…"), so the result gets a sheet of its own.
    androidx.compose.runtime.key(s is MainVm.Stmt.Result) { StatementSheetContent(vm, s) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StatementSheetContent(vm: MainVm, s: MainVm.Stmt) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val c = N.c
    ModalBottomSheet(onDismissRequest = { vm.closeStatement() }, sheetState = state, containerColor = c.surface) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().imePadding(),
        ) {
            when (s) {
                MainVm.Stmt.Reading -> {
                    Caption("Reading…", color = c.text)
                    Spacer(Modifier.height(16.dp))
                    DotBar(0.5f)
                }
                is MainVm.Stmt.Error -> {
                    Caption("Couldn't read", color = c.red)
                    Spacer(Modifier.height(10.dp))
                    Body(s.message, color = c.dim, size = 14.sp)
                    Spacer(Modifier.height(10.dp))
                    Caption("PDF or CSV from your bank / bKash app", size = 12.sp)
                }
                is MainVm.Stmt.NeedPassword -> {
                    var pw by remember { mutableStateOf("") }
                    Caption(if (s.wrong) "WRONG PASSWORD" else "PASSWORD", color = if (s.wrong) c.red else c.text)
                    Spacer(Modifier.height(12.dp))
                    BasicTextField(
                        pw, { pw = it },
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surface2).padding(16.dp),
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        textStyle = TextStyle(color = c.text, fontSize = 16.sp, fontFamily = Mono),
                        cursorBrush = SolidColor(c.red),
                    )
                    Spacer(Modifier.height(16.dp))
                    NButton("Open", { vm.openStatement(s.uri, pw) }, Modifier.fillMaxWidth(), enabled = pw.isNotEmpty())
                }
                is MainVm.Stmt.PickAccount -> {
                    Caption("Which account?", color = c.text)
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(Account.BKASH, Account.EBL, Account.DBBL).forEach { a ->
                            Pill(a.label, false, { vm.chooseStatementAccount(a) })
                        }
                    }
                }
                is MainVm.Stmt.Result -> ResultView(vm, s)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun ResultView(vm: MainVm, s: MainVm.Stmt.Result) {
    val c = N.c
    val r = s.recon
    val st = s.statement
    Row(verticalAlignment = Alignment.CenterVertically) {
        DotIcon(DotIcons.LOG, 14.dp, c.red)
        Spacer(Modifier.width(10.dp))
        val months = st.months
        val period = when {
            months.isEmpty() -> ""
            months.size == 1 -> Fmt.monthLabel(months.first())
            else -> "${months.first().month.name.lowercase().replaceFirstChar { it.uppercase() }.take(3)} – ${Fmt.monthLabel(months.last())}"
        }
        Caption("${s.account.label} · $period · ${st.rows.size} rows", color = c.text)
    }
    Spacer(Modifier.height(18.dp))
    Row {
        Stat("MATCHED", r.matched.toString(), c.text, Modifier.weight(1f))
        Stat("ADDED", r.added.toString(), if(r.added>0)c.success else c.text, Modifier.weight(1f))
        Stat("REVIEW", (r.missing.size+r.conflicts.size).toString(), if (r.missing.isEmpty()&&r.conflicts.isEmpty()) c.text else c.red, Modifier.weight(1f))
        Stat("EXTRA", r.extra.size.toString(), if (r.extra.isEmpty()) c.text else c.red, Modifier.weight(1f))
    }
    Spacer(Modifier.height(18.dp))
    if (st.closing != null) {
        val diff = s.appBalance?.let { st.closing - it }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Caption("Closing")
            Spacer(Modifier.weight(1f))
            Body(Fmt.money(st.closing), size = 15.sp)
        }
        if (diff != null && diff != 0L) {
            Spacer(Modifier.height(6.dp))
            Row {
                Caption("App had")
                Spacer(Modifier.weight(1f))
                Caption(Fmt.money(s.appBalance), color = c.red)
            }
        }
        Spacer(Modifier.height(6.dp))
        Caption(when { r.descriptionOnly -> "Descriptions refreshed · balance unchanged"; r.missing.isEmpty() && r.conflicts.isEmpty() -> "Closing balance applied through the statement date"; else -> "Closing balance awaits review" }, maxLines=2, size = 12.sp)
    }

    vm.statementNotice?.let { notice ->
        Spacer(Modifier.height(12.dp));Body(notice,color=if(notice.startsWith("Added"))c.success else c.dim,size=13.sp,maxLines=3)
    }
    if (r.added > 0) {
        Spacer(Modifier.height(14.dp))
        Caption("Added ${r.added} missing ${if (r.added == 1) "entry" else "entries"} from the statement", size = 13.sp)
    }
    if(r.descriptionOnly) {
        Spacer(Modifier.height(12.dp))
        Caption("Categories and notes kept. Add or replace values only after review.",maxLines=2)
    }
    if (r.missing.isNotEmpty()) {
        Spacer(Modifier.height(22.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Caption("Check before adding · ${r.missing.size}", color = c.red)
            Spacer(Modifier.weight(1f))
            if(r.missing.any{!it.uncertain}) NButton(if(vm.statementBusy) "Adding…" else "Add valid rows",
                {vm.addMissing(s.account,r.missing.filterNot{it.uncertain})},enabled=!vm.busy&&!vm.statementBusy)
        }
        Spacer(Modifier.height(8.dp))
        r.missing.take(40).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Body((if(row.uncertain) "Ambiguous columns · import named-column CSV: " else "")+row.desc.ifBlank { "—" }, size = 14.sp, maxLines = 1)
                    Caption(Fmt.epochDay(row.date.toEpochDay()) + (row.time?.let { " · %02d:%02d".format(it.hour, it.minute) } ?: ""), size = 12.sp)
                }
                Body((if (row.amount < 0) "−" else "+") + Fmt.money(abs(row.amount)), size = 14.sp,
                    color = if (row.amount < 0) c.red else c.text)
                Spacer(Modifier.width(10.dp))
                if(row.uncertain) Caption("CSV needed",color=c.red,size=10.sp) else Box(
                    Modifier.size(48.dp).clip(CircleShape).background(c.surface2).alpha(if(vm.statementBusy).4f else 1f)
                        .semantics {contentDescription="Add ${Fmt.money(abs(row.amount))} on ${row.date}"}
                        .clickable(enabled=!vm.busy&&!vm.statementBusy,role=Role.Button){vm.addMissing(s.account,listOf(row))},
                    contentAlignment = Alignment.Center,
                ) { DotIcon(DotIcons.PLUS, 12.dp, c.text) }
            }
        }
    }
    if(r.conflicts.isNotEmpty()) {
        Spacer(Modifier.height(20.dp));Body("Amount or fee conflicts",color=c.red)
        for(conflict in r.conflicts) {
            Spacer(Modifier.height(12.dp));Body(conflict.row.desc,size=14.sp,maxLines=2)
            Caption("App: ${Fmt.money(conflict.recorded.amount)} · fee ${Fmt.money(conflict.recorded.fee)}",maxLines=2)
            Caption("Statement: ${Fmt.money(conflict.row.amount)} · fee ${Fmt.money(conflict.row.fee)}",color=c.red,maxLines=2)
            NButton("Use statement values",{vm.resolveConflict(s.account,conflict)},filled=false,enabled=!vm.busy&&!vm.statementBusy)
        }
    }
    if (r.extra.isNotEmpty()) {
        Spacer(Modifier.height(22.dp))
        Caption("In app, not in statement", color = c.red)
        Spacer(Modifier.height(8.dp))
        r.extra.take(40).forEach { t ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Caption(Fmt.epochDay(t.date.toEpochDay()))
                Spacer(Modifier.weight(1f))
                Body((if (t.amount < 0) "−" else "+") + Fmt.money(abs(t.amount)), size = 14.sp,
                    color = if (t.amount < 0) c.red else c.text)
            }
        }
        Spacer(Modifier.height(6.dp))
        Caption("Check these in log — delete if wrong", size = 12.sp)
    }
    if (r.missing.isEmpty() && r.extra.isEmpty() && r.conflicts.isEmpty()) {
        Spacer(Modifier.height(20.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { DotText("ALL OK", pitch = 4.dp, color = c.text) }
    }
    Spacer(Modifier.height(20.dp))
    NButton("Done", { vm.closeStatement() }, Modifier.fillMaxWidth())
}

@Composable
private fun Stat(label: String, value: String, color: Color, modifier: Modifier) {
    Column(modifier) {
        DotText(value, pitch = 4.dp, color = color)
        Spacer(Modifier.height(8.dp))
        Caption(label, size = 12.sp)
    }
}
