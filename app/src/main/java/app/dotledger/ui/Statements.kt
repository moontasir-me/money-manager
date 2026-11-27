package app.dotledger.ui

import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.Color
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
            Caption("Statement · ${Fmt.monthLabel(month)}", color = c.text)
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(c.red).tap(onUpload),
                contentAlignment = Alignment.Center,
            ) { DotIcon(DotIcons.PLUS, 14.dp, Color.White) }
        }
        Spacer(Modifier.height(16.dp))
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(Account.BKASH, Account.EBL, Account.DBBL).forEach { a ->
                val s = saved.firstOrNull { it.account == a.name && it.month == month.toString() }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Caption(a.label, Modifier.width(80.dp), color = c.text)
                    Spacer(Modifier.weight(1f))
                    when {
                        s == null -> Caption("—")
                        s.missing == 0 && s.extra == 0 -> { DotText("OK", pitch = 2.dp, color = c.text) }
                        else -> Caption("${s.missing} MISSING · ${s.extra} EXTRA", color = c.red, size = 12.sp)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatementSheet(vm: MainVm) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val c = N.c
    val s = vm.stmt ?: return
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
        Stat("ADDED", r.added.toString(), c.text, Modifier.weight(1f))
        Stat("REVIEW", r.missing.size.toString(), if (r.missing.isEmpty()) c.text else c.red, Modifier.weight(1f))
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
        Caption("Balance updated from statement", size = 12.sp)
    }

    if (r.added > 0) {
        Spacer(Modifier.height(14.dp))
        Caption("Added ${r.added} missing ${if (r.added == 1) "entry" else "entries"} from the statement", size = 13.sp)
    }
    if (r.missing.isNotEmpty()) {
        Spacer(Modifier.height(22.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Caption("Check before adding · ${r.missing.size}", color = c.red)
            Spacer(Modifier.weight(1f))
            Pill("Add all", true, { vm.addMissing(s.account, r.missing) })
        }
        Spacer(Modifier.height(8.dp))
        r.missing.take(40).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Body(row.desc.ifBlank { "—" }, size = 14.sp, maxLines = 1)
                    Caption(Fmt.epochDay(row.date.toEpochDay()) + (row.time?.let { " · %02d:%02d".format(it.hour, it.minute) } ?: ""), size = 12.sp)
                }
                Body((if (row.amount < 0) "−" else "+") + Fmt.money(abs(row.amount)), size = 14.sp,
                    color = if (row.amount < 0) c.text else c.red)
                Spacer(Modifier.width(10.dp))
                Box(
                    Modifier.size(30.dp).clip(CircleShape).background(c.surface2).tap { vm.addMissing(s.account, listOf(row)) },
                    contentAlignment = Alignment.Center,
                ) { DotIcon(DotIcons.PLUS, 12.dp, c.text) }
            }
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
                Body((if (t.amount < 0) "−" else "+") + Fmt.money(abs(t.amount)), size = 14.sp)
            }
        }
        Spacer(Modifier.height(6.dp))
        Caption("Check these in log — delete if wrong", size = 12.sp)
    }
    if (r.missing.isEmpty() && r.extra.isEmpty()) {
        Spacer(Modifier.height(20.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { DotText("ALL OK", pitch = 4.dp, color = c.red) }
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
