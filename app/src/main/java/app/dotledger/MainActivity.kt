package app.dotledger

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import app.dotledger.ui.Caption
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import app.dotledger.ui.LedgerTopBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import app.dotledger.data.DueEntity
import app.dotledger.data.TxnEntity
import app.dotledger.model.Account
import app.dotledger.ui.AddScreen
import app.dotledger.ui.BlinkClock
import app.dotledger.ui.DotIcon
import app.dotledger.ui.DotIcons
import app.dotledger.ui.DueSheet
import app.dotledger.ui.HomeScreen
import app.dotledger.ui.LogScreen
import app.dotledger.ui.MainVm
import app.dotledger.ui.MonthDetailScreen
import java.time.YearMonth
import kotlin.math.abs
import app.dotledger.ui.SetupScreen
import app.dotledger.ui.StatementSheet
import app.dotledger.ui.StatsScreen
import app.dotledger.ui.TxnSheet
import app.dotledger.ui.tap
import app.dotledger.ui.theme.LedgerTheme
import app.dotledger.widget.Widgets
import app.dotledger.ui.theme.N
import android.graphics.Color as AndroidColor

class MainActivity : ComponentActivity() {

    /** Tab requested by a notification tap; consumed by the UI. */
    private val requestedTab = mutableStateOf<Int?>(null)

    /** Month whose summary a notification asked to open ("2026-11"). */
    private val requestedMonth = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIntent(intent)
        enableEdgeToEdge()
        val prefs = container.prefs
        setContent {
            val mode by prefs.theme.collectAsState()
            val dark = when (mode) {
                "dark" -> true
                "light" -> false
                else -> isSystemInDarkTheme()
            }
            LaunchedEffect(dark) {
                val bars = if (dark) SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                else SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
            }
            LedgerTheme(dark) {
                BlinkClock {
                AppRoot(
                    requestedTab = requestedTab.value,
                    onTabHandled = { requestedTab.value = null },
                    requestedMonth = requestedMonth.value,
                    onMonthHandled = { requestedMonth.value = null },
                    onAppInfo = ::openAppInfo,
                )
                }
            }
        }
    }

    /** Entries added or edited in the app reach the home screen as soon as it is back in view. */
    override fun onStop() {
        super.onStop()
        Widgets.refreshLater(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        intent?.getIntExtra(EXTRA_TAB, -1)?.takeIf { it >= 0 }?.let { requestedTab.value = it }
        intent?.getStringExtra(EXTRA_MONTH)?.let { requestedMonth.value = it }
    }

    private fun openAppInfo() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }

    companion object {
        const val EXTRA_TAB = "tab"
        const val EXTRA_MONTH = "month"
        const val TAB_HOME = 0
        const val TAB_STATS = 2
        const val TAB_SETUP = 3
    }
}

/** Which bottom sheet for dues is open. [due] null = new reminder. */
private data class DueEditor(val due: DueEntity?)

private val TABS = listOf(DotIcons.HOME, DotIcons.LOG, DotIcons.STATS, DotIcons.SETUP)

@Composable
private fun AppRoot(
    requestedTab: Int?,
    onTabHandled: () -> Unit,
    requestedMonth: String?,
    onMonthHandled: () -> Unit,
    onAppInfo: () -> Unit,
    vm: MainVm = viewModel(),
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var logFilter by remember { mutableStateOf<Account?>(null) }
    val scope=rememberCoroutineScope()
    var openTxn by remember { mutableStateOf<TxnEntity?>(null) }
    // Where the Add screen grows from; null while it is closed.
    var addFrom by remember { mutableStateOf<Offset?>(null) }
    var dueEditor by remember { mutableStateOf<DueEditor?>(null) }
    var detailMonth by remember { mutableStateOf<YearMonth?>(null) }
    LaunchedEffect(requestedMonth) {
        if (requestedMonth != null) {
            detailMonth = runCatching { YearMonth.parse(requestedMonth) }.getOrNull()
            onMonthHandled()
        }
    }

    LaunchedEffect(requestedTab) {
        if (requestedTab != null) {
            tab = requestedTab
            onTabHandled()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.onResume() }

    // --- permissions ---
    var importAfterGrant by remember { mutableStateOf(false) }
    val smsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.onResume()
        // First grant: pull the last 90 days so the app isn't empty.
        if (vm.smsGranted && importAfterGrant) vm.import(90)
        importAfterGrant = false
    }
    val askSms = {
        importAfterGrant = !vm.smsGranted && vm.txns.value.isEmpty()
        val perms = buildList {
            add(Manifest.permission.RECEIVE_SMS)
            add(Manifest.permission.READ_SMS)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        smsLauncher.launch(perms.toTypedArray())
    }

    var checkAfterGrant by remember { mutableStateOf(false) }
    val phoneLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.onResume()
        if (vm.phoneGranted && checkAfterGrant) vm.checkPhoneBalance()
        checkAfterGrant = false
    }
    val askPhone = { phoneLauncher.launch(arrayOf(Manifest.permission.CALL_PHONE, Manifest.permission.READ_PHONE_STATE)) }
    val checkPhone = {
        if (vm.phoneGranted) {
            vm.checkPhoneBalance()
        } else {
            checkAfterGrant = true
            askPhone()
        }
    }

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { vm.onResume() }
    val askNotif = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    BackHandler(enabled = tab != 0) { tab = 0 }

    val snackbar=remember { SnackbarHostState() }
    LaunchedEffect(vm.refreshMessage) {
        vm.refreshMessage?.let { snackbar.showSnackbar(it);vm.clearRefreshMessage() }
    }

    // --- layout ---
    Box(Modifier.fillMaxSize().background(N.c.bg).then(if (addFrom != null) Modifier.clearAndSetSemantics {} else Modifier)) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            LedgerTopBar(vm)
            Crossfade(targetState=tab,modifier=Modifier.weight(1f),animationSpec=tween(180),label="screen") { currentTab ->
            when (currentTab) {
                0 -> HomeScreen(
                    vm,
                    onAskSms = askSms,
                    onCheckPhone = checkPhone,
                    onOpenAccount = { logFilter = it; tab = 1 },
                    onOpenTxn = { t -> scope.launch{openTxn=vm.loadEntry(t.id)} },
                    onViewAll = { logFilter = null; tab = 1 },
                    onOpenDue = { dueEditor = DueEditor(it) },
                    onOpenMonth = { detailMonth = it },
                )
                1 -> LogScreen(vm, logFilter, { logFilter = it }, { t -> scope.launch{openTxn=vm.loadEntry(t.id)} })
                MainActivity.TAB_STATS -> StatsScreen(vm) { detailMonth = it }
                else -> SetupScreen(vm, askSms, askPhone, checkPhone, onAppInfo, askNotif)
            }
            }
        }
        // Fade behind the floating dock so scrolling content doesn't show through it.
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(120.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, N.c.bg))),
        )
        SnackbarHost(snackbar,Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start=20.dp,end=20.dp,bottom=94.dp)) { data ->
            val message=data.visuals.message
            val failed=message.contains("failed",true)
            val warning=listOf("review","paused","Allow").any{message.contains(it,true)}
            androidx.compose.material3.Snackbar(
                containerColor=if(failed)app.dotledger.ui.theme.NothingRed else if(warning)N.c.warningSoft else N.c.surface2,
                contentColor=if(failed)Color.White else N.c.text,
                shape=androidx.compose.foundation.shape.RoundedCornerShape(22.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(if(failed)Color.White else if(warning)N.c.warning else N.c.success))
                    Spacer(Modifier.size(12.dp));Caption(message,color=if(failed)Color.White else N.c.text,maxLines=2)
                }
            }
        }
        Dock(
            tab = tab,
            onTab = { tab = it },
            onAdd = { addFrom = it },
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }

    // Month summary opens over everything, dock included.
    detailMonth?.let { MonthDetailScreen(vm, it) { detailMonth = null } }

    // --- sheets ---
    openTxn?.let { TxnSheet(vm, it) { openTxn = null } }
    addFrom?.let { from -> AddScreen(vm, from) { addFrom = null } }
    dueEditor?.let { DueSheet(vm, it.due) { dueEditor = null } }
    if (vm.stmt != null) StatementSheet(vm)
    vm.actionError?.let { message -> androidx.compose.material3.AlertDialog(onDismissRequest={vm.clearError()},
        title={androidx.compose.material3.Text("Couldn't complete the action")},text={androidx.compose.material3.Text(message)},
        confirmButton={androidx.compose.material3.TextButton(onClick={vm.clearError()}){androidx.compose.material3.Text("OK")}}) }
}

private val TAB_NAMES = listOf("Home", "Activity", "Insights", "Settings")
private val SLOT = 62.dp

/** Two tabs on each side of the Add button. The highlight slides and stretches to the chosen tab. */
@Composable
private fun Dock(tab: Int, onTab: (Int) -> Unit, onAdd: (Offset) -> Unit, modifier: Modifier = Modifier) {
    val c = N.c
    var add by remember { mutableStateOf(Offset.Zero) }
    val slot by animateFloatAsState(if (tab < 2) tab.toFloat() else tab + 1f, spring(.72f, 380f), label = "tab highlight")
    val target = if (tab < 2) tab else tab + 1
    Box(modifier.navigationBarsPadding().padding(bottom = 14.dp).shadow(6.dp, CircleShape).clip(CircleShape).background(c.surface).padding(6.dp)) {
        Box(Modifier.size(SLOT, 56.dp).graphicsLayer {
            translationX = slot * SLOT.toPx()
            val stretch = abs(target - slot).coerceAtMost(1f)
            scaleX = 1 + stretch * .3f
            scaleY = 1 - stretch * .24f
        }.clip(CircleShape).background(c.text))
        Row(verticalAlignment = Alignment.CenterVertically) {
            for (place in 0..4) {
                if (place == 2) Box(Modifier.width(SLOT), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(56.dp).onGloballyPositioned { add = it.boundsInRoot().center }.clip(CircleShape).background(app.dotledger.ui.theme.NothingRed)
                        .semantics { contentDescription = "Add a transaction" }.clickable(role = Role.Button) { onAdd(add) },
                        contentAlignment = Alignment.Center) { DotIcon(DotIcons.PLUS, 22.dp, Color.White) }
                } else {
                    val i = if (place < 2) place else place - 1
                    val color by animateColorAsState(if (i == tab) c.bg else c.dim, tween(180), label = "tab icon")
                    Box(Modifier.size(SLOT, 56.dp).clip(CircleShape).semantics { contentDescription = TAB_NAMES[i] }
                        .selectable(i == tab, role = Role.Tab) { onTab(i) }, contentAlignment = Alignment.Center) { DotIcon(TABS[i], 19.dp, color) }
                }
            }
        }
    }
}
