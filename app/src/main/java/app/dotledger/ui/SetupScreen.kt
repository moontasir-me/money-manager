package app.dotledger.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.dotledger.model.Account
import app.dotledger.ui.theme.N
import java.time.LocalDate

/** Settings in the Nothing OS style: grouped rounded lists; each row shows its current value and expands in place. */
@Composable
fun SetupScreen(
    vm: MainVm,
    onAskSms: () -> Unit,
    onAskPhone: () -> Unit,
    onCheckPhone: () -> Unit,
    onAppInfo: () -> Unit,
    onAskNotif: () -> Unit,
) {
    val limits by vm.lowLimits.collectAsStateWithLifecycle()
    val unmatched by vm.unmatched.collectAsStateWithLifecycle()
    val theme by vm.prefs.theme.collectAsState()
    val name by vm.prefs.userName.collectAsStateWithLifecycle()
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmErase by remember { mutableStateOf(false) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) vm.exportCsv(uri)
    }
    fun toggle(key: String) {
        open = if (open == key) null else key
    }

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 140.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { Header("SETTINGS") }

        if (!vm.smsGranted || !vm.notifGranted) {
            item { GroupLabel("Needs attention") }
            item {
                Group {
                    if (!vm.smsGranted) {
                        ActionRow(DotIcons.CHAT, "SMS access", "Blocked? App info → ⋮ → Allow restricted settings", alert = true) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Pill("App info", false, onAppInfo)
                                Pill("Allow", true, onAskSms)
                            }
                        }
                    }
                    if (!vm.smsGranted && !vm.notifGranted) Hairline()
                    if (!vm.notifGranted) {
                        ActionRow(DotIcons.BELL, "Reminders", "Notifications are off", alert = true) {
                            Pill("Allow", true, onAskNotif)
                        }
                    }
                }
            }
        }

        item {
            Group {
                Expandable(
                    DotIcons.USER, name.ifBlank { "Your name" }, "Used for the greeting · stays on this phone",
                    open == "profile", { toggle("profile") },
                ) { NameEditor(vm, name) }
            }
        }

        item { GroupLabel("Money") }
        item {
            Group {
                Expandable(
                    DotIcons.ALERT, "Low balance",
                    listOf(Account.BKASH, Account.EBL, Account.DBBL, Account.PHONE)
                        .joinToString(" · ") { "${it.label} ${Fmt.whole(limits[it] ?: 0)}" },
                    open == "limits", { toggle("limits") },
                ) { LimitsEditor(vm, limits) }
                Hairline()
                Expandable(
                    DotIcons.IN, "Import & sync",
                    if (vm.lastSync > 0) "Synced ${Fmt.ago(vm.lastSync).lowercase()}" else "Read past SMS",
                    open == "import", { toggle("import") },
                ) { ImportEditor(vm) }
                Hairline()
                Expandable(
                    DotIcons.PHONE, "Phone balance",
                    vm.prefs.ussdCode.ifBlank { "Set the USSD code" },
                    open == "phone", { toggle("phone") },
                ) { PhoneEditor(vm, onAskPhone, onCheckPhone) }
            }
        }

        item { GroupLabel("Messages") }
        item {
            Group {
                Expandable(
                    DotIcons.MAIL, "Senders", "Who counts as bKash, EBL, DBBL, phone",
                    open == "senders", { toggle("senders") },
                ) { SendersEditor(vm) }
                Hairline()
                Expandable(
                    DotIcons.CHAT, "Not understood",
                    if (unmatched.isEmpty()) "All messages read" else "${unmatched.size} messages",
                    open == "unread", { toggle("unread") },
                    badge = unmatched.size.takeIf { it > 0 },
                ) { UnreadEditor(vm) }
            }
        }

        item { GroupLabel("App") }
        item {
            Group {
                ActionRow(DotIcons.THEME, "Theme", theme.replaceFirstChar { it.uppercase() }) {
                    Segmented(listOf("system", "dark", "light"), theme) { vm.setTheme(it) }
                }
                Hairline()
                Expandable(DotIcons.DATA, "Data", "On this phone only · no internet", open == "data", { toggle("data") }) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        NButton("Export CSV", { export.launch("ledger-${LocalDate.now()}.csv") }, Modifier.weight(1f), filled = false)
                        NButton("Erase all", { confirmErase = true }, Modifier.weight(1f), filled = false, danger = true)
                    }
                }
            }
        }

        item {
            Column(Modifier.fillMaxWidth().padding(top = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                DotText("LEDGER", pitch = 2.dp, color = N.c.dim)
                Spacer(Modifier.height(6.dp))
                Caption("Version 1.9 · offline", size = 12.sp)
            }
        }
    }

    if (confirmErase) {
        AlertDialog(
            onDismissRequest = { confirmErase = false },
            containerColor = N.c.surface,
            title = { Text("Erase everything?", color = N.c.text, fontSize = 18.sp, fontWeight = FontWeight.Medium) },
            text = { Caption("This can't be undone. Your SMS inbox is untouched.", maxLines = 3, size = 14.sp) },
            confirmButton = {
                TextButton({
                    confirmErase = false
                    vm.eraseAll()
                }) { Text("Erase", color = N.c.red, fontWeight = FontWeight.Medium) }
            },
            dismissButton = { TextButton({ confirmErase = false }) { Text("Cancel", color = N.c.text) } },
        )
    }
}

// ---------------- building blocks ----------------

@Composable
private fun GroupLabel(text: String) {
    Caption(text, Modifier.padding(start = 8.dp, top = 12.dp), size = 13.sp)
}

@Composable
private fun Group(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(N.c.surface), content = content)
}

@Composable
private fun RowIcon(icon: Array<String>, alert: Boolean) {
    Box(
        Modifier.size(40.dp).clip(CircleShape).background(if (alert) N.c.red else N.c.surface2),
        contentAlignment = Alignment.Center,
    ) { DotIcon(icon, 16.dp, if (alert) Color.White else N.c.text) }
}

@Composable
private fun RowText(title: String, subtitle: String, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, color = N.c.text, fontSize = 16.sp)
        Caption(subtitle, size = 13.sp)
    }
}

/** A row whose controls sit right under it, always visible. */
@Composable
private fun ActionRow(icon: Array<String>, title: String, subtitle: String, alert: Boolean = false, controls: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RowIcon(icon, alert)
            Spacer(Modifier.width(14.dp))
            RowText(title, subtitle, Modifier.weight(1f))
        }
        Spacer(Modifier.height(12.dp))
        Box(Modifier.padding(start = 54.dp)) { controls() }
    }
}

/** A row that opens in place to edit its setting. */
@Composable
private fun Expandable(
    icon: Array<String>,
    title: String,
    subtitle: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    badge: Int? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val turn by animateFloatAsState(if (expanded) 90f else 0f, label = "chevron")
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().tap(onToggle).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            RowIcon(icon, alert = false)
            Spacer(Modifier.width(14.dp))
            RowText(title, subtitle, Modifier.weight(1f))
            if (badge != null) {
                Box(Modifier.clip(CircleShape).background(N.c.red).padding(horizontal = 8.dp, vertical = 2.dp)) {
                    Text("$badge", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
                Spacer(Modifier.width(10.dp))
            }
            DotIcon(DotIcons.ARROW, 12.dp, N.c.dim, Modifier.rotate(turn))
        }
        AnimatedVisibility(expanded, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 18.dp), content = content)
        }
    }
}

/** Nothing-style segmented control: a track with the selected option as a filled pill. */
@Composable
private fun Segmented(options: List<String>, selected: String, onSelect: (String) -> Unit) {
    val c = N.c
    Row(Modifier.clip(CircleShape).background(c.surface2).padding(4.dp)) {
        options.forEach { o ->
            val on = o == selected
            Box(
                Modifier.clip(CircleShape).background(if (on) c.text else Color.Transparent).tap { onSelect(o) }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) { Text(o.replaceFirstChar { it.uppercase() }, color = if (on) c.bg else c.text, fontSize = 14.sp, fontWeight = FontWeight.Medium) }
        }
    }
}

// ---------------- editors ----------------

@Composable
private fun NameEditor(vm: MainVm, saved: String) {
    var value by remember { mutableStateOf(saved) }
    NField(
        value,
        { s ->
            value = s.take(24)
            vm.prefs.setUserName(value)
        },
        "First name", Modifier.fillMaxWidth(), size = 15.sp,
    )
}

@Composable
private fun LimitsEditor(vm: MainVm, limits: Map<Account, Long>) {
    Caption("A card turns red below this amount", size = 13.sp)
    Spacer(Modifier.height(12.dp))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(Account.BKASH, Account.EBL, Account.DBBL, Account.PHONE).forEach { a ->
            var value by remember(a) { mutableStateOf(((limits[a] ?: 0L) / 100).toString()) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(a.label, Modifier.width(76.dp), color = N.c.text, fontSize = 15.sp)
                NField(
                    value,
                    { s ->
                        value = s.filter { it.isDigit() }.take(9)
                        vm.setLowLimit(a, (value.toLongOrNull() ?: 0L) * 100)
                    },
                    "0", Modifier.weight(1f),
                    keyboard = KeyboardOptions(keyboardType = KeyboardType.Number), size = 15.sp,
                )
            }
        }
    }
}

@Composable
private fun ImportEditor(vm: MainVm) {
    var range by remember { mutableIntStateOf(90) }
    val labels = mapOf(30 to "30 days", 90 to "90 days", 365 to "1 year", 0 to "All")
    Caption("New SMS are recorded live, and the inbox is re-checked whenever you open the app.", maxLines = 3)
    Spacer(Modifier.height(14.dp))
    Segmented(labels.values.toList(), labels.getValue(range)) { label -> range = labels.entries.first { it.value == label }.key }
    Spacer(Modifier.height(14.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        NButton(if (vm.importing) "Reading…" else "Import", { vm.import(range) }, Modifier.weight(1f), enabled = vm.smsGranted && !vm.importing)
        NButton("Re-check", { vm.rebuild() }, Modifier.weight(1f), filled = false, enabled = !vm.importing)
    }
    vm.importMsg?.let {
        Spacer(Modifier.height(12.dp))
        Caption(it.lowercase().replaceFirstChar { c -> c.uppercase() }, maxLines = 2, size = 12.sp)
    }
}

@Composable
private fun PhoneEditor(vm: MainVm, onAskPhone: () -> Unit, onCheckPhone: () -> Unit) {
    var ussd by remember { mutableStateOf(vm.prefs.ussdCode) }
    var simSel by remember { mutableIntStateOf(vm.prefs.simSubId) }
    if (!vm.phoneGranted) {
        Caption("Phone access is needed to ask the operator for your balance", maxLines = 2)
        Spacer(Modifier.height(12.dp))
        NButton("Allow", onAskPhone, Modifier.fillMaxWidth())
        return
    }
    if (vm.sims.size > 1) {
        val selected = vm.sims.firstOrNull { it.subId == simSel }?.let { "SIM ${it.slot}" }.orEmpty()
        Segmented(vm.sims.map { "SIM ${it.slot}" }, selected) { label ->
            vm.sims.firstOrNull { "SIM ${it.slot}" == label }?.let { s ->
                vm.selectSim(s)
                simSel = s.subId
                ussd = vm.prefs.ussdCode
            }
        }
        Spacer(Modifier.height(12.dp))
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        NField(ussd, {
            ussd = it.take(20)
            vm.prefs.ussdCode = ussd.trim()
        }, "*566#", Modifier.weight(1f), mono = true)
        Spacer(Modifier.width(10.dp))
        NButton("Check", onCheckPhone)
    }
    Spacer(Modifier.height(10.dp))
    Caption("GP *566# · Robi *222# · Airtel *778# · Banglalink *124# · Teletalk *152#", maxLines = 2, size = 12.sp)
    vm.phoneMsg?.let {
        Spacer(Modifier.height(8.dp))
        Caption(it.lowercase().replaceFirstChar { c -> c.uppercase() }, color = N.c.text, size = 13.sp)
    }
}

@Composable
private fun SendersEditor(vm: MainVm) {
    Caption("Sender names as they appear in Messages, comma separated", maxLines = 2)
    Account.smsAccounts.forEach { a ->
        var value by remember(a) { mutableStateOf(vm.prefs.senders(a)) }
        Spacer(Modifier.height(12.dp))
        Text(a.label, color = N.c.text, fontSize = 14.sp)
        Spacer(Modifier.height(6.dp))
        NField(value, {
            value = it
            vm.prefs.setSenders(a, it)
        }, "Sender ID", mono = true, size = 14.sp)
    }
}

@Composable
private fun UnreadEditor(vm: MainVm) {
    val unmatched by vm.unmatched.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    Caption("From your senders but not understood. OTPs are never kept. Copy them to improve the patterns.", maxLines = 3)
    Spacer(Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Pill("Copy all", false, {
            clipboard.setText(AnnotatedString(unmatched.joinToString("\n\n") { "[${it.sender}] ${it.body}" }))
        })
        Pill("Retry", false, { vm.reprocess() })
        Pill("Clear", false, { vm.clearUnmatched() })
    }
    unmatched.take(20).forEach { u ->
        Spacer(Modifier.height(8.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(N.c.surface2).padding(12.dp)) {
            Caption("${u.sender} · ${Fmt.shortDate(u.timestamp)}", size = 11.sp)
            Spacer(Modifier.height(4.dp))
            Text(u.body, color = N.c.text, fontSize = 13.sp, lineHeight = 18.sp)
        }
    }
}
