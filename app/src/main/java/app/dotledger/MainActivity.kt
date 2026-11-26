package app.dotledger

import android.Manifest
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import app.dotledger.data.DueEntity
import app.dotledger.data.TxnEntity
import app.dotledger.ui.DueSheet
import android.os.Build
import app.dotledger.model.Account
import app.dotledger.ui.AddSheet
import app.dotledger.ui.DotText
import app.dotledger.ui.DotIcon
import app.dotledger.ui.DotIcons
import app.dotledger.ui.HomeScreen
import app.dotledger.ui.LogScreen
import app.dotledger.ui.MainVm
import app.dotledger.ui.Mono
import app.dotledger.ui.SetupScreen
import app.dotledger.ui.StatsScreen
import app.dotledger.ui.TxnSheet
import app.dotledger.ui.tap
import app.dotledger.ui.theme.LedgerTheme
import app.dotledger.ui.theme.N

class MainActivity : ComponentActivity() {
    companion object { const val EXTRA_TAB = "tab" }

    /** Tab requested by a notification tap. */
    private val requestedTab = androidx.compose.runtime.mutableStateOf<Int?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getIntExtra(EXTRA_TAB, -1).takeIf { it >= 0 }?.let { requestedTab.value = it }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent?.getIntExtra(EXTRA_TAB, -1)?.takeIf { it >= 0 }?.let { requestedTab.value = it }
        enableEdgeToEdge()
        val prefs = (application as LedgerApp).repo.prefs
        setContent {
            val mode by prefs.theme.collectAsState()
            val dark = when (mode) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
            LaunchedEffect(dark) {
                val bars = if (dark) SystemBarStyle.dark(Color.TRANSPARENT)
                else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
            }
            LedgerTheme(dark) {
                AppRoot(onAppInfo = ::openAppInfo, requestedTab = requestedTab.value, onTabHandled = { requestedTab.value = null })
            }
        }
    }

    private fun openAppInfo() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }
}

private val TABS = listOf(DotIcons.HOME, DotIcons.LOG, DotIcons.STATS, DotIcons.SETUP)

@Composable
private fun AppRoot(onAppInfo: () -> Unit, requestedTab: Int?, onTabHandled: () -> Unit, vm: MainVm = viewModel()) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(requestedTab) { if (requestedTab != null) { tab = requestedTab; onTabHandled() } }
    var logFilter by remember { mutableStateOf<Account?>(null) }
    var selected by remember { mutableStateOf<TxnEntity?>(null) }
    var adding by remember { mutableStateOf(false) }
    // null = closed; Pair(null) = new reminder
    var dueOpen by remember { mutableStateOf<Pair<DueEntity?, Unit>?>(null) }
    var importAfterGrant by remember { mutableStateOf(false) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refreshPermissions() }

    val smsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.refreshPermissions()
        // First grant: pull the last 90 days so the app isn't empty.
        if (vm.smsGranted && importAfterGrant) vm.import(90)
        importAfterGrant = false
    }
    val askSms = {
        importAfterGrant = !vm.smsGranted && vm.txns.value.isEmpty()
        val perms = mutableListOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS)
        if (Build.VERSION.SDK_INT >= 33) perms += Manifest.permission.POST_NOTIFICATIONS
        smsLauncher.launch(perms.toTypedArray())
    }
    var checkAfterGrant by remember { mutableStateOf(false) }
    val phoneLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.refreshPermissions()
        if (vm.phoneGranted && checkAfterGrant) vm.checkPhoneBalance()
        checkAfterGrant = false
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { vm.refreshPermissions() }
    val askNotif = { if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
    val askPhone = { phoneLauncher.launch(arrayOf(Manifest.permission.CALL_PHONE, Manifest.permission.READ_PHONE_STATE)) }
    val checkPhone = {
        if (vm.phoneGranted) vm.checkPhoneBalance() else { checkAfterGrant = true; askPhone() }
    }

    BackHandler(enabled = tab != 0) { tab = 0 }

    Box(Modifier.fillMaxSize().background(N.c.bg)) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).statusBarsPadding()) {
                when (tab) {
                    0 -> HomeScreen(
                        vm, onAskSms = askSms, onCheckPhone = checkPhone,
                        onOpenAccount = { logFilter = it; tab = 1 },
                        onOpenTxn = { selected = it },
                        onViewAll = { logFilter = null; tab = 1 },
                        onOpenDue = { dueOpen = it to Unit },
                    )
                    1 -> LogScreen(vm, logFilter, { logFilter = it }, { selected = it })
                    2 -> StatsScreen(vm)
                    else -> SetupScreen(vm, askSms, askPhone, checkPhone, onAppInfo, askNotif)
                }
            }
            BottomNav(tab) { tab = it }
        }
        if (tab <= 1) {
            Box(
                Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 20.dp, bottom = 84.dp)
                    .shadow(10.dp, CircleShape, spotColor = N.c.red).size(60.dp).clip(CircleShape).background(N.c.red).tap { adding = true },
                contentAlignment = Alignment.Center,
            ) { DotIcon(DotIcons.PLUS, 22.dp, androidx.compose.ui.graphics.Color.White) }
        }
    }

    selected?.let { t -> TxnSheet(vm, t) { selected = null } }
    if (adding) AddSheet(vm) { adding = false }
    dueOpen?.let { (d, _) -> DueSheet(vm, d) { dueOpen = null } }
    if (vm.stmt != null) app.dotledger.ui.StatementSheet(vm)
}

@Composable
private fun BottomNav(tab: Int, onTab: (Int) -> Unit) {
    val c = N.c
    Column(Modifier.fillMaxWidth().background(c.bg)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
        Row(Modifier.fillMaxWidth().navigationBarsPadding().height(64.dp)) {
            TABS.forEachIndexed { i, name ->
                Column(
                    Modifier.weight(1f).fillMaxHeight().tap { onTab(i) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    DotIcon(name, 22.dp, if (i == tab) c.red else c.dim)
                    Spacer(Modifier.height(7.dp))
                    Box(Modifier.size(4.dp).clip(CircleShape).background(if (i == tab) c.red else androidx.compose.ui.graphics.Color.Transparent))
                }
            }
        }
    }
}
