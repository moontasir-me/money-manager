package app.dotledger.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dotledger.data.DueEntity
import app.dotledger.data.DueKind
import app.dotledger.data.TxnEntity
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.rememberDatePickerState
import java.time.LocalDate
import app.dotledger.model.Account
import app.dotledger.model.Categories
import app.dotledger.model.Direction
import app.dotledger.ui.theme.N
import kotlinx.coroutines.launch

fun categoriesFor(d: Direction, custom: List<String>): List<String> =
    (if (d == Direction.OUT) Categories.expense else Categories.income) + custom + Categories.neutral

@Composable
private fun DragHandle() {
    Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.width(36.dp).height(4.dp).clip(CircleShape).background(N.c.line))
    }
}

@Composable
private fun InfoRow(label: String, value: String?) {
    if (value.isNullOrBlank()) return
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Caption(label.lowercase().replaceFirstChar { it.uppercase() }.replace("Trx id", "TrxID"), Modifier.width(132.dp))
        Body(value, Modifier.weight(1f), size = 14.sp)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategoryPicker(
    dir: Direction,
    selected: String,
    custom: List<String>,
    onSelect: (String) -> Unit,
    onAdd: (String) -> Unit,
) {
    var adding by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val list = categoriesFor(dir, custom).let { if (selected in it) it else it + selected }
        list.forEach { c -> Pill(c, c == selected, { onSelect(c) }) }
        Pill("+ New", false, { adding = !adding })
    }
    if (adding) {
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            NField(newName, { newName = it.take(24) }, "Category name", Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            NButton("Add", {
                val n = newName.trim()
                if (n.isNotEmpty()) { onAdd(n); onSelect(n); newName = ""; adding = false }
            })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TxnSheet(vm: MainVm, t: TxnEntity, onDismiss: () -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val dir = if (t.isOut()) Direction.OUT else Direction.IN
    var custom by remember { mutableStateOf(vm.prefs.customCats(dir)) }
    var cat by remember(t.id) { mutableStateOf(t.category) }
    var note by remember(t.id) { mutableStateOf(t.note.orEmpty()) }
    var rememberRule by remember(t.id) { mutableStateOf(false) }
    var showSms by remember { mutableStateOf(false) }
    var statementRows by remember(t.id) { mutableStateOf<List<app.dotledger.statement.RowMatch>>(emptyList()) }
    var descriptionFailed by remember(t.id) { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(t.id) {
        try { statementRows=vm.statementDescriptions(t) }
        catch(e:kotlinx.coroutines.CancellationException){throw e}
        catch(e:Exception){descriptionFailed=true}
    }
    var confirmDelete by remember { mutableStateOf(false) }
    fun close() = scope.launch { state.hide() }.invokeOnCompletion { onDismiss() }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, containerColor = N.c.surface,
        dragHandle = { DragHandle() }) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().imePadding(),
        ) {
            Caption(if (t.isOut()) "Money out · ${t.acc().label}" else "Money in · ${t.acc().label}")
            Spacer(Modifier.height(14.dp))
            AmountDots(
                if (t.isOut()) -t.amount else t.amount, pitch = 6.dp,
                color = if (t.isOut()) N.c.text else N.c.red, fracColor = N.c.red, prefixColor = N.c.red,
            )
            Spacer(Modifier.height(18.dp))
            InfoRow("WHEN", Fmt.full(t.timestamp))
            // Shown when the SMS arrived noticeably later than the transaction happened.
            if (t.receivedAt > 0 && kotlin.math.abs(t.receivedAt - t.timestamp) > 60_000) {
                InfoRow("RECEIVED", Fmt.full(t.receivedAt))
            }
            InfoRow(if (t.isOut()) "TO" else "FROM", t.counterparty)
            InfoRow("FEE", if (t.fee > 0) Fmt.money(t.fee) else null)
            InfoRow("BALANCE AFTER", t.balanceAfter?.let { Fmt.money(it) })
            InfoRow("TRX ID", t.trxId)
            InfoRow("SOURCE", when (t.source) { "SMS" -> "SMS · ${t.sender}"; "STATEMENT" -> "Statement"; else -> "Manual" })

            val descriptions=statementRows.map{it.row.desc}.filter{it.isNotBlank()}.distinct()
                .ifEmpty { if(t.source=="STATEMENT")listOfNotNull(t.body?.takeIf{it.isNotBlank()}) else emptyList() }
            if(descriptions.isNotEmpty()) {
                Spacer(Modifier.height(18.dp))
                Caption("Statement description")
                Spacer(Modifier.height(8.dp))
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Column(Modifier.fillMaxWidth().background(N.c.surface2,RoundedCornerShape(18.dp)).padding(14.dp),
                        verticalArrangement=Arrangement.spacedBy(12.dp)) {
                        descriptions.forEach { Body(it,size=14.sp) }
                    }
                }
            }
            if(descriptionFailed) { Spacer(Modifier.height(10.dp));Caption("Couldn't load statement details",color=N.c.red) }

            Spacer(Modifier.height(18.dp))
            Caption("Category")
            Spacer(Modifier.height(10.dp))
            CategoryPicker(dir, cat, custom, { cat = it }) { vm.prefs.addCustomCat(dir, it); custom = vm.prefs.customCats(dir) }

            if (!t.counterparty.isNullOrBlank()) {
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth().tap { rememberRule = !rememberRule }, verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(20.dp).clip(RoundedCornerShape(6.dp))
                            .background(if (rememberRule) app.dotledger.ui.theme.NothingRed else N.c.surface2),
                        contentAlignment = Alignment.Center,
                    ) { if (rememberRule) Text("✓", color = N.c.bg, fontSize = 13.sp) }
                    Spacer(Modifier.width(10.dp))
                    Body("Always use this for “${t.counterparty}”", size = 14.sp, color = N.c.dim, maxLines = 1)
                }
            }

            Spacer(Modifier.height(18.dp))
            Caption("Note")
            Spacer(Modifier.height(10.dp))
            NField(note, { note = it.take(200) }, "Add a note", singleLine = false)

            if (t.source=="SMS" && !t.body.isNullOrBlank()) {
                Spacer(Modifier.height(14.dp))
                Caption(if (showSms) "Hide SMS" else "View original SMS", Modifier.tap { showSms = !showSms }, color = N.c.text)
                if (showSms) {
                    Spacer(Modifier.height(8.dp))
                    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(N.c.surface2).padding(14.dp)) {
                        Text(t.body, color = N.c.dim, fontFamily = Mono, fontSize = 12.sp, lineHeight = 17.sp)
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NButton("Delete", { confirmDelete = true }, Modifier.weight(1f), filled = false, danger = true)
                NButton("Save", {
                    scope.launch { if(vm.saveEntry(t.copy(category = cat, note = note.trim().ifBlank { null }), rememberRule)){state.hide();onDismiss()} }
                }, Modifier.weight(1f))
            }
            Spacer(Modifier.height(20.dp))
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            containerColor = N.c.surface,
            title = { Caption("Delete entry?", color = N.c.text, size = 13.sp) },
            text = { Body("It will be hidden and won't come back on re-import.", color = N.c.dim, size = 14.sp) },
            confirmButton = {
                TextButton({ confirmDelete = false;scope.launch {if(vm.deleteEntry(t)){state.hide();onDismiss()}} }) { Caption("Delete", color = N.c.red) }
            },
            dismissButton = { TextButton({ confirmDelete = false }) { Caption("Cancel", color = N.c.text) } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AddSheet(vm: MainVm, onDismiss: () -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var dir by remember { mutableStateOf(Direction.OUT) }
    var account by remember { mutableStateOf(Account.CASH) }
    var amount by remember { mutableStateOf("") }
    var cat by remember { mutableStateOf("Food") }
    var note by remember { mutableStateOf("") }
    var custom by remember(dir) { mutableStateOf(vm.prefs.customCats(dir)) }
    val parsed = Fmt.parseInput(amount)

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, containerColor = N.c.surface,
        dragHandle = { DragHandle() }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().imePadding()) {
            Caption("New entry")
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("Money out", dir == Direction.OUT, { dir = Direction.OUT; cat = "Food" })
                Pill("Money in", dir == Direction.IN, { dir = Direction.IN; cat = "Received" })
            }
            Spacer(Modifier.height(16.dp))
            NField(amount, { s -> amount = s.filter { it.isDigit() || it == '.' || it == ',' }.take(12) }, "0.00",
                keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal), mono = true, size = 28.sp)
            if (amount.isNotBlank() && parsed == null) {
                Spacer(Modifier.height(8.dp))
                Caption("Enter a positive amount with up to two decimal places", color = N.c.red, maxLines = 2, size = 12.sp)
            }
            Spacer(Modifier.height(18.dp))
            Caption("Account")
            Spacer(Modifier.height(10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(Account.CASH, Account.BKASH, Account.EBL, Account.DBBL).forEach { a ->
                    Pill(a.label, a == account, { account = a })
                }
            }
            if (account != Account.CASH) {
                Spacer(Modifier.height(8.dp))
                Caption("Included in the balance until the next reported snapshot covers it", size = 12.sp)
            }
            Spacer(Modifier.height(18.dp))
            Caption("Category")
            Spacer(Modifier.height(10.dp))
            CategoryPicker(dir, cat, custom, { cat = it }) { vm.prefs.addCustomCat(dir, it); custom = vm.prefs.customCats(dir) }
            Spacer(Modifier.height(18.dp))
            NField(note, { note = it.take(80) }, "What was it? (optional)")
            Spacer(Modifier.height(24.dp))
            NButton("Save", {
                if (parsed != null) {
                    scope.launch { if(vm.createEntry(account,dir,parsed,cat,note.trim())) {state.hide();onDismiss()} }
                }
            }, Modifier.fillMaxWidth(), enabled = parsed != null)
            Spacer(Modifier.height(20.dp))
        }
    }
}

/**
 * [due] == null creates the user's own monthly reminder, which can be edited, paid and stopped.
 * Loans and DPS are read-only: they follow their SMS and statements.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DueSheet(vm: MainVm, due: DueEntity?, onDismiss: () -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf(due?.title ?: "") }
    var amount by remember { mutableStateOf(due?.amount?.let { Fmt.money(it).replace(",", "") } ?: "") }
    var next by remember { mutableLongStateOf(due?.nextDue ?: LocalDate.now().plusMonths(1).toEpochDay()) }
    var pickDate by remember { mutableStateOf(false) }
    val parsed = Fmt.parseInput(amount)
    fun close() = scope.launch { state.hide() }.invokeOnCompletion { onDismiss() }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, containerColor = N.c.surface,
        dragHandle = { DragHandle() }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().imePadding()) {
            Caption(if (due == null) "New monthly reminder" else "${if (due.kind == DueKind.DPS) "DPS" else due.kind.lowercase().replaceFirstChar { it.uppercase() }} · ${if (due.isFinished()) "finished" else Fmt.dueIn(due.nextDue).lowercase()}")
            Spacer(Modifier.height(14.dp))
            if (due != null) {
                AmountDots(due.amount, pitch = 6.dp, fracColor = N.c.red, prefixColor = N.c.red)
                Spacer(Modifier.height(14.dp))
                if (due.kind == DueKind.LOAN && due.principal != null) {
                    InfoRow("BORROWED", Fmt.money(due.principal))
                    InfoRow("REPAID", Fmt.money(due.paid))
                    InfoRow("LEFT", Fmt.money((due.principal - due.paid).coerceAtLeast(0)))
                    Spacer(Modifier.height(10.dp))
                }
                if (due.kind == DueKind.DPS) DpsPlanView(due)
            }
            if (due != null && due.kind != DueKind.CUSTOM) {
                if (due.kind == DueKind.LOAN) InfoRow("NEXT DUE", Fmt.epochDay(due.nextDue) + " " + LocalDate.ofEpochDay(due.nextDue).year)
                Spacer(Modifier.height(8.dp))
                Caption(if (due.isFinished()) "Closed by the maturity SMS" else "Updates by itself from SMS and statements", size = 12.sp)
            } else {
            Caption("Name")
            Spacer(Modifier.height(8.dp))
            NField(title, { title = it.take(40) }, "e.g. Rent, Card bill")
            Spacer(Modifier.height(14.dp))
            Caption("AMOUNT")
            Spacer(Modifier.height(8.dp))
            NField(amount, { s -> amount = s.filter { it.isDigit() || it == '.' }.take(12) }, "0.00",
                keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal), mono = true)
            Spacer(Modifier.height(14.dp))
            Caption("Next due")
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Body(Fmt.epochDay(next) + " " + LocalDate.ofEpochDay(next).year, Modifier.weight(1f), size = 16.sp)
                Pill("Change", false, { pickDate = true })
            }
            Spacer(Modifier.height(8.dp))
            Caption("Reminders 3 days before, 1 day before and on the day", size = 12.sp)

            Spacer(Modifier.height(24.dp))
            if (due != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    NButton("Stop", { scope.launch{if(vm.stopDueEntry(due)){state.hide();onDismiss()}} }, Modifier.weight(1f), filled = false, danger = true)
                    NButton("Paid", { scope.launch{if(vm.payDue(due)){state.hide();onDismiss()}} }, Modifier.weight(1f), filled = false)
                }
                Spacer(Modifier.height(10.dp))
            }
            NButton("Save", {
                if (parsed != null && title.isNotBlank()) {
                    scope.launch { val saved=vm.saveDueEntry(
                        due?.copy(title = title.trim(), amount = parsed, nextDue = next)
                            ?: DueEntity(kind = DueKind.CUSTOM, title = title.trim(), amount = parsed, firstDue = next,
                                nextDue = next, createdAt = System.currentTimeMillis(), dedupeKey = "c:" + System.nanoTime()),
                    )
                    if(saved){state.hide();onDismiss()} }
                }
            }, Modifier.fillMaxWidth(), enabled = !vm.busy && parsed != null && title.isNotBlank())
            }
            Spacer(Modifier.height(20.dp))
        }
    }

    if (pickDate) {
        val picker = rememberDatePickerState(initialSelectedDateMillis = next * 86_400_000L)
        DatePickerDialog(
            onDismissRequest = { pickDate = false },
            confirmButton = {
                TextButton({
                    picker.selectedDateMillis?.let { next = it / 86_400_000L }
                    pickDate = false
                }) { Caption("Ok", color = N.c.text) }
            },
            dismissButton = { TextButton({ pickDate = false }) { Caption("Cancel", color = N.c.text) } },
            colors = DatePickerDefaults.colors(containerColor = N.c.surface),
        ) {
            DatePicker(
                picker,
                colors = DatePickerDefaults.colors(
                    containerColor = N.c.surface,
                    selectedDayContainerColor = N.c.red,
                    todayDateBorderColor = N.c.red,
                    todayContentColor = N.c.text,
                ),
            )
        }
    }
}

/** DPS plan: frequency, amount saved, start, and the next four installment dates. */
@Composable
private fun DpsPlanView(due: DueEntity) {
    val c = N.c
    val weekly = due.everyDays > 0
    InfoRow("PLAN", if (due.everyDays == 7) "Weekly" else if (weekly) "Every ${due.everyDays} days" else "Monthly")
    InfoRow("SAVED", Fmt.money(due.paid))
    InfoRow("SINCE", Fmt.epochDay(due.firstDue))
    if (due.isFinished()) {
        InfoRow("MATURED", Fmt.epochDay(due.nextDue) + " " + LocalDate.ofEpochDay(due.nextDue).year)
        InfoRow("RECEIVED", Fmt.money(due.principal ?: 0))
        return
    }
    Spacer(Modifier.height(12.dp))
    Caption("Next", size = 12.sp)
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        (0 until 4).forEach { i ->
            val date = LocalDate.ofEpochDay(due.nextDue).let { if (weekly) it.plusDays(due.everyDays.toLong() * i) else it.plusMonths(i.toLong()) }
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(if (i == 0) c.redSoft else c.surface2).padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                DotText(date.dayOfMonth.toString().padStart(2, '0'), pitch = 2.4.dp, color = if (i == 0) c.red else c.text)
                Spacer(Modifier.height(6.dp))
                Caption(date.month.name.take(3), size = 12.sp, color = if (i == 0) c.red else c.dim)
            }
        }
    }
    Spacer(Modifier.height(14.dp))
}
