package app.dotledger.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.dotledger.model.Account
import app.dotledger.ui.theme.N
import kotlinx.coroutines.launch
import java.time.LocalDate

/** One swipeable settings card. */
private class SetupPage(val title: String, val icon: Array<String>, val content: @Composable ColumnScope.() -> Unit)

@Composable
fun SetupScreen(
    vm: MainVm,
    onAskSms: () -> Unit,
    onAskPhone: () -> Unit,
    onCheckPhone: () -> Unit,
    onAppInfo: () -> Unit,
    onAskNotif: () -> Unit,
) {
    var confirmErase by remember { mutableStateOf(false) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) vm.exportCsv(uri)
    }

    val pages = listOf(
        SetupPage("LIMITS", DotIcons.ALERT) { LimitsPage(vm) },
        SetupPage("IMPORT", DotIcons.IN) { ImportPage(vm) },
        SetupPage("PHONE", DotIcons.PHONE) { PhonePage(vm, onAskPhone, onCheckPhone) },
        SetupPage("SENDERS", DotIcons.MAIL) { SendersPage(vm) },
        SetupPage("UNREAD", DotIcons.CHAT) { UnreadPage(vm) },
        SetupPage("THEME", DotIcons.THEME) { ThemePage(vm) },
        SetupPage("DATA", DotIcons.DATA) {
            DataPage(onExport = { export.launch("ledger-${LocalDate.now()}.csv") }, onErase = { confirmErase = true })
        },
    )
    val pager = rememberPagerState { pages.size }
    val tabs = rememberLazyListState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(pager.currentPage) { tabs.animateScrollToItem(maxOf(0, pager.currentPage - 1)) }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.padding(horizontal = 16.dp)) { Header("SETUP", "${pager.currentPage + 1}/${pages.size}") }

        // Permission prompts only while something is actually missing.
        if (!vm.smsGranted) {
            PermissionBanner("SMS OFF", "Allow", onAskSms, secondary = "App info" to onAppInfo,
                hint = "Blocked? App info → ⋮ → Allow restricted settings")
        }
        if (!vm.notifGranted) PermissionBanner("REMINDERS OFF", "Allow", onAskNotif)

        LazyRow(
            state = tabs,
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(vertical = 8.dp),
        ) {
            itemsIndexed(pages) { i, page ->
                Pill(page.title, pager.currentPage == i, { scope.launch { pager.animateScrollToPage(i) } })
            }
        }

        HorizontalPager(
            state = pager,
            contentPadding = PaddingValues(horizontal = 20.dp),
            pageSpacing = 12.dp,
            modifier = Modifier.weight(1f).padding(top = 6.dp),
        ) { i ->
            val page = pages[i]
            Column(
                Modifier.fillMaxSize().clip(RoundedCornerShape(28.dp)).background(N.c.surface)
                    .dotGrid(N.c.faint, spacing = 18.dp, radius = 0.9.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(22.dp),
            ) {
                DotIcon(page.icon, 28.dp, N.c.red)
                Spacer(Modifier.height(18.dp))
                DotText(page.title, pitch = 2.8.dp)
                Spacer(Modifier.height(26.dp))
                page.content(this)
            }
        }

        PageDots(pages.size, pager.currentPage, Modifier.align(Alignment.CenterHorizontally).padding(vertical = 14.dp))
    }

    if (confirmErase) {
        AlertDialog(
            onDismissRequest = { confirmErase = false },
            containerColor = N.c.surface,
            title = { Label("ERASE EVERYTHING?", color = N.c.text, size = 13.sp) },
            text = { Body("Can't be undone. Your SMS inbox is untouched.", color = N.c.dim, size = 14.sp) },
            confirmButton = {
                TextButton({
                    confirmErase = false
                    vm.eraseAll()
                }) { Label("ERASE", color = N.c.red) }
            },
            dismissButton = { TextButton({ confirmErase = false }) { Label("CANCEL", color = N.c.text) } },
        )
    }
}

@Composable
private fun PermissionBanner(
    title: String,
    action: String,
    onAction: () -> Unit,
    secondary: Pair<String, () -> Unit>? = null,
    hint: String? = null,
) {
    val c = N.c
    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth()
            .clip(RoundedCornerShape(22.dp)).background(c.redSoft).padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RedDot()
            Spacer(Modifier.width(10.dp))
            Label(title, Modifier.weight(1f), color = c.red)
            secondary?.let { (label, onClick) ->
                Label(label, Modifier.tap(onClick).padding(end = 14.dp), color = c.text)
            }
            Label(action, Modifier.tap(onAction), color = c.red)
        }
        hint?.let {
            Spacer(Modifier.height(8.dp))
            Label(it, size = 9.sp)
        }
    }
}

@Composable
private fun PageDots(count: Int, current: Int, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(count) { i ->
            Box(Modifier.size(if (i == current) 8.dp else 5.dp).clip(CircleShape).background(if (i == current) N.c.red else N.c.line))
        }
    }
}

// ---------------- pages ----------------

@Composable
private fun LimitsPage(vm: MainVm) {
    val limits by vm.lowLimits.collectAsStateWithLifecycle()
    Label("CARD TURNS RED BELOW", size = 10.sp)
    Spacer(Modifier.height(14.dp))
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf(Account.BKASH, Account.EBL, Account.DBBL, Account.PHONE).forEach { a ->
            var value by remember(a) { mutableStateOf(((limits[a] ?: 0L) / 100).toString()) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label(a.label, Modifier.width(80.dp), color = N.c.text)
                NField(
                    value,
                    { s ->
                        value = s.filter { it.isDigit() }.take(9)
                        vm.setLowLimit(a, (value.toLongOrNull() ?: 0L) * 100)
                    },
                    "0", Modifier.weight(1f),
                    keyboard = KeyboardOptions(keyboardType = KeyboardType.Number), mono = true, size = 14.sp,
                )
            }
        }
    }
}

@Composable
private fun ImportPage(vm: MainVm) {
    var range by remember { mutableIntStateOf(90) }
    Label("READ PAST SMS · SAFE TO REPEAT", size = 10.sp)
    Spacer(Modifier.height(14.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(30 to "30D", 90 to "90D", 365 to "1Y", 0 to "ALL").forEach { (d, l) -> Pill(l, range == d, { range = d }) }
    }
    Spacer(Modifier.height(16.dp))
    NButton(if (vm.importing) "…" else "Import", { vm.import(range) }, Modifier.fillMaxWidth(), enabled = vm.smsGranted && !vm.importing)
    Spacer(Modifier.height(10.dp))
    NButton("Re-check all entries", { vm.rebuild() }, Modifier.fillMaxWidth(), filled = false, enabled = !vm.importing)
    vm.importMsg?.let {
        Spacer(Modifier.height(14.dp))
        Label(it, color = N.c.text, size = 10.sp)
    }
    if (vm.lastSync > 0) {
        Spacer(Modifier.height(10.dp))
        Label("AUTO-SYNCED ${Fmt.ago(vm.lastSync)}", size = 10.sp)
    }
}

@Composable
private fun PhonePage(vm: MainVm, onAskPhone: () -> Unit, onCheckPhone: () -> Unit) {
    var ussd by remember { mutableStateOf(vm.prefs.ussdCode) }
    var simSel by remember { mutableIntStateOf(vm.prefs.simSubId) }
    if (!vm.phoneGranted) {
        Label("NEEDED TO ASK THE OPERATOR FOR BALANCE", size = 10.sp)
        Spacer(Modifier.height(14.dp))
        NButton("Allow", onAskPhone, Modifier.fillMaxWidth())
        return
    }
    if (vm.sims.size > 1) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            vm.sims.forEach { s ->
                Pill("SIM ${s.slot} ${s.carrier}".trim(), simSel == s.subId, {
                    vm.selectSim(s)
                    simSel = s.subId
                    ussd = vm.prefs.ussdCode
                })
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
    Spacer(Modifier.height(12.dp))
    Label("GP *566#  ROBI *222#  AIRTEL *778#", size = 10.sp)
    Label("BL *124#  TT *152#", size = 10.sp)
    vm.phoneMsg?.let {
        Spacer(Modifier.height(10.dp))
        Label(it, color = N.c.text, size = 10.sp)
    }
}

@Composable
private fun SendersPage(vm: MainVm) {
    Label("NAMES AS SHOWN IN MESSAGES · COMMA SEPARATED", size = 10.sp)
    Account.smsAccounts.forEach { a ->
        var value by remember(a) { mutableStateOf(vm.prefs.senders(a)) }
        Spacer(Modifier.height(14.dp))
        Label(a.label, color = N.c.text)
        Spacer(Modifier.height(6.dp))
        NField(value, {
            value = it
            vm.prefs.setSenders(a, it)
        }, "Sender ID", mono = true, size = 14.sp)
    }
}

@Composable
private fun UnreadPage(vm: MainVm) {
    val unmatched by vm.unmatched.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        DotText(unmatched.size.toString(), pitch = 3.dp, color = if (unmatched.isEmpty()) N.c.text else N.c.red)
        Spacer(Modifier.width(12.dp))
        Label("NOT UNDERSTOOD · OTP NEVER KEPT", size = 10.sp)
    }
    Spacer(Modifier.height(16.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Pill("Copy all", false, {
            clipboard.setText(AnnotatedString(unmatched.joinToString("\n\n") { "[${it.sender}] ${it.body}" }))
        })
        Pill("Retry", false, { vm.reprocess() })
        Pill("Clear", false, { vm.clearUnmatched() })
    }
    unmatched.take(30).forEach { u ->
        Spacer(Modifier.height(10.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(N.c.surface2).padding(12.dp)) {
            Label("${u.sender} · ${Fmt.shortDate(u.timestamp)}", size = 10.sp)
            Spacer(Modifier.height(4.dp))
            Text(u.body, color = N.c.text, fontFamily = Mono, fontSize = 12.sp, lineHeight = 17.sp)
        }
    }
}

@Composable
private fun ThemePage(vm: MainVm) {
    val theme by vm.prefs.theme.collectAsState()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("system", "dark", "light").forEach { m -> Pill(m, theme == m, { vm.setTheme(m) }) }
    }
}

@Composable
private fun DataPage(onExport: () -> Unit, onErase: () -> Unit) {
    Label("STORED ONLY ON THIS PHONE · NO INTERNET", size = 10.sp)
    Spacer(Modifier.height(16.dp))
    NButton("Export CSV", onExport, Modifier.fillMaxWidth(), filled = false)
    Spacer(Modifier.height(10.dp))
    NButton("Erase all", onErase, Modifier.fillMaxWidth(), filled = false, danger = true)
    Spacer(Modifier.height(26.dp))
    Label("LEDGER 1.6", size = 10.sp)
}
