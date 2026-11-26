package app.dotledger.ui

import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.dotledger.model.Account
import app.dotledger.ui.theme.N
import java.time.LocalDate

@Composable
fun SetupScreen(
    vm: MainVm,
    onAskSms: () -> Unit,
    onAskPhone: () -> Unit,
    onCheckPhone: () -> Unit,
    onAppInfo: () -> Unit,
    onAskNotif: () -> Unit,
) {
    val unmatched by vm.unmatched.collectAsStateWithLifecycle()
    val limits by vm.lowLimits.collectAsStateWithLifecycle()
    val theme by vm.prefs.theme.collectAsState()
    val clipboard = LocalClipboardManager.current
    var range by remember { mutableIntStateOf(90) }
    var ussd by remember { mutableStateOf(vm.prefs.ussdCode) }
    var simSel by remember { mutableIntStateOf(vm.prefs.simSubId) }
    var showUnmatched by remember { mutableStateOf(false) }
    var confirmErase by remember { mutableStateOf(false) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) vm.exportCsv(uri)
    }

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Header("SETUP") }

        item {
            Section("SMS") {
                StatusLine(vm.smsGranted, if (vm.smsGranted) "ON" else "OFF")
                if (!vm.smsGranted) {
                    Spacer(Modifier.height(12.dp))
                    Body("Blocked? App info → ⋮ → Allow restricted settings.",
                        color = N.c.dim, size = 13.sp)
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        NButton("Allow", onAskSms, Modifier.weight(1f))
                        NButton("App info", onAppInfo, Modifier.weight(1f), filled = false)
                    }
                }
            }
        }

        item {
            Section("REMINDERS") {
                StatusLine(vm.notifGranted, if (vm.notifGranted) "ON" else "OFF")
                Spacer(Modifier.height(10.dp))
                Label("3D · 1D · DUE DAY", size = 10.sp)
                if (!vm.notifGranted) {
                    Spacer(Modifier.height(12.dp))
                    NButton("Allow", onAskNotif, Modifier.fillMaxWidth())
                }
            }
        }

        item {
            Section("LOW BALANCE") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf(Account.BKASH, Account.EBL, Account.DBBL, Account.PHONE).forEach { a ->
                        var v by remember(a) { mutableStateOf(((limits[a] ?: 0L) / 100).toString()) }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Label(a.label, Modifier.width(80.dp), color = N.c.text)
                            NField(v, { s ->
                                v = s.filter { it.isDigit() }.take(9)
                                vm.setLowLimit(a, (v.toLongOrNull() ?: 0L) * 100)
                            }, "0", Modifier.weight(1f), keyboard = KeyboardOptions(
                                keyboardType = KeyboardType.Number), mono = true, size = 14.sp)
                        }
                    }
                }
            }
        }

        item {
            Section("IMPORT") {
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(30 to "30D", 90 to "90D", 365 to "1Y", 0 to "ALL").forEach { (d, l) -> Pill(l, range == d, { range = d }) }
                }
                Spacer(Modifier.height(12.dp))
                NButton(if (vm.importing) "…" else "Import", { vm.import(range) }, Modifier.fillMaxWidth(),
                    enabled = vm.smsGranted && !vm.importing)
                vm.importMsg?.let { Spacer(Modifier.height(10.dp)); Label(it, color = N.c.text, size = 10.sp) }
            }
        }

        item {
            Section("PHONE") {
                Spacer(Modifier.height(12.dp))
                if (!vm.phoneGranted) {
                    NButton("Allow", onAskPhone, Modifier.fillMaxWidth(), filled = false)
                } else {
                    if (vm.sims.size > 1) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            vm.sims.forEach { s ->
                                Pill("SIM ${s.slot} ${s.carrier}".trim(), simSel == s.subId, {
                                    vm.selectSim(s); simSel = s.subId; ussd = vm.prefs.ussdCode
                                })
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        NField(ussd, { ussd = it.take(20); vm.prefs.ussdCode = ussd.trim() }, "*566#", Modifier.weight(1f), mono = true)
                        Spacer(Modifier.width(10.dp))
                        NButton("Check", onCheckPhone)
                    }
                    Spacer(Modifier.height(8.dp))
                    Label("GP *566#  ROBI *222#  AIRTEL *778#  BL *124#  TT *152#", size = 10.sp)
                    vm.phoneMsg?.let { Spacer(Modifier.height(8.dp)); Label(it, color = N.c.text, size = 10.sp) }
                }
            }
        }

        item {
            Section("SENDERS") {
                Account.smsAccounts.forEach { a ->
                    var v by remember(a) { mutableStateOf(vm.prefs.senders(a)) }
                    Spacer(Modifier.height(12.dp))
                    Label(a.label)
                    Spacer(Modifier.height(6.dp))
                    NField(v, { v = it; vm.prefs.setSenders(a, it) }, "Sender ID", mono = true, size = 14.sp)
                }
            }
        }

        item {
            Section("UNREAD SMS · ${unmatched.size}") {
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill(if (showUnmatched) "Hide" else "Show", showUnmatched, { showUnmatched = !showUnmatched })
                    Pill("Copy all", false, {
                        clipboard.setText(AnnotatedString(unmatched.joinToString("\n\n") { "[${it.sender}] ${it.body}" }))
                    })
                    Pill("Retry", false, { vm.reprocess() })
                    Pill("Clear", false, { vm.clearUnmatched() })
                }
                if (showUnmatched) {
                    unmatched.take(50).forEach { u ->
                        Spacer(Modifier.height(10.dp))
                        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(N.c.surface2).padding(12.dp)) {
                            Column {
                                Label("${u.sender} · ${Fmt.shortDate(u.timestamp)}", size = 10.sp)
                                Spacer(Modifier.height(4.dp))
                                Text(u.body, color = N.c.text, fontFamily = Mono, fontSize = 12.sp, lineHeight = 17.sp)
                            }
                        }
                    }
                }
            }
        }

        item {
            Section("THEME") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("system", "dark", "light").forEach { m -> Pill(m, theme == m, { vm.setTheme(m) }) }
                }
            }
        }

        item {
            Section("DATA") {
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    NButton("Export CSV", { export.launch("ledger-${LocalDate.now()}.csv") }, Modifier.weight(1f), filled = false)
                    NButton("Erase all", { confirmErase = true }, Modifier.weight(1f), filled = false, danger = true)
                }
            }
        }

        item { Label("LEDGER 1.4 · OFFLINE", Modifier.fillMaxWidth().padding(top = 8.dp), size = 10.sp) }
    }

    if (confirmErase) {
        AlertDialog(
            onDismissRequest = { confirmErase = false },
            containerColor = N.c.surface,
            title = { Label("ERASE EVERYTHING?", color = N.c.text, size = 13.sp) },
            text = { Body("Can't be undone. Your SMS inbox is untouched.", color = N.c.dim, size = 14.sp) },
            confirmButton = { TextButton({ confirmErase = false; vm.eraseAll() }) { Label("ERASE", color = N.c.red) } },
            dismissButton = { TextButton({ confirmErase = false }) { Label("CANCEL", color = N.c.text) } },
        )
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    NCard(Modifier.fillMaxWidth()) {
        CardTitle(title)
        Spacer(Modifier.height(14.dp))
        content()
    }
}

@Composable
private fun StatusLine(on: Boolean, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (on) Box(Modifier.width(6.dp).height(6.dp).clip(RoundedCornerShape(3.dp)).background(N.c.text)) else RedDot()
        Spacer(Modifier.width(8.dp))
        Label(text, color = N.c.text)
    }
}
