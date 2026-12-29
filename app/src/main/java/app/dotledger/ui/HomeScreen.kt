package app.dotledger.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.dotledger.data.DueEntity
import app.dotledger.data.DueKind
import app.dotledger.data.TxnEntity
import app.dotledger.model.Account
import app.dotledger.ui.theme.N
import app.dotledger.ui.theme.Palette
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sqrt

private const val CARD = 318f
/** Two years of weekly payments; older ones are left out of the drawing only. */
private const val MAX_PAYMENTS = 104

private fun String.sentence() = lowercase().replaceFirstChar { it.uppercase() }

@Composable
fun HomeScreen(
    vm: MainVm,
    onAskSms: () -> Unit,
    onCheckPhone: () -> Unit,
    onOpenAccount: (Account) -> Unit,
    onOpenTxn: (TxnEntity) -> Unit,
    onViewAll: () -> Unit,
    onOpenDue: (DueEntity?) -> Unit,
    onOpenMonth: (YearMonth) -> Unit,
) {
    val unread by vm.unmatched.collectAsStateWithLifecycle()
    val dues by vm.dues.collectAsStateWithLifecycle()
    val limits by vm.lowLimits.collectAsStateWithLifecycle()
    val txns by vm.txns.collectAsStateWithLifecycle()
    val latest by vm.balances.collectAsStateWithLifecycle()
    val month = YearMonth.now()
    val summary = remember(txns) { summarize(txns.filter { it.month() == month }) }
    val accounts = remember(txns, latest) { accountBalances(txns, latest) }
    val recent = remember(txns) { txns.filter { !it.isMicro() }.take(6) }
    val date = LocalDate.now()
    val today = date.toEpochDay()
    val nextDue = dues.minByOrNull { it.nextDue }
    val history by vm.allBalances.collectAsStateWithLifecycle()
    val daily = remember(txns, month) { dailySpend(txns, month) }
    val scope = rememberCoroutineScope()
    val hero = rememberHero()
    var picked by remember(month) { mutableStateOf<Int?>(null) }
    var selected by remember { mutableStateOf<Account?>(null) }
    val faces = remember(accounts, limits, summary, daily, dues, date, picked, selected, vm.phoneMsg) {
        listOf(
            balanceFace(accounts, selected),
            monthFace(month, summary),
            daysFace(month, daily, date.dayOfMonth - 1, picked),
            dueFace(dues, today),
            phoneFace(accounts[Account.PHONE], limits[Account.PHONE] ?: 0L, vm.phoneMsg),
        )
    }
    val signals = remember { arrayOf(emptyMap<Account, Long>()) }
    val signal = remember(txns) { (signals[0] + vm.newSmsEntries(txns)).also { signals[0] = it } }

    PowerOn {
    LazyColumn(
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 140.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val conflicts=unread.count{it.reason!=null || app.dotledger.sms.SmsParser.looksLikePayment(it.body)}
        if(conflicts>0) item {
            Column(Modifier.fillMaxWidth().background(app.dotledger.ui.theme.NothingRed,RoundedCornerShape(24.dp)).padding(18.dp)) {
                Body("$conflicts payment SMS need${if(conflicts==1)"s" else ""} review",color=Color.White,size=15.sp)
                Spacer(Modifier.height(6.dp));Caption("Settings → Messages → Not understood",color=Color.White.copy(alpha=.8f),maxLines=2,size=12.sp)
            }
        }

        if (!vm.smsGranted) item {
            Row(
                Modifier.fillMaxWidth().clip(CircleShape).background(N.c.surface).padding(start = 20.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Caption("SMS access is off", Modifier.weight(1f), color = N.c.text, size = 15.sp)
                NButton("Allow", onAskSms)
            }
        }

        item {
            Hero(hero, faces, alert = nextDue != null && nextDue.nextDue - today <= HOT_DAYS) { page, at ->
                when (page) {
                    HeroPage.MONTH -> onOpenMonth(month)
                    HeroPage.DAYS -> picked = dayAt(month, at.x, at.y)?.takeIf { it != picked && it < date.dayOfMonth }
                    HeroPage.DUE -> if (nextDue != null) onOpenDue(nextDue)
                    HeroPage.PHONE -> onCheckPhone()
                }
            }
        }
        item {
            AccountGrid(accounts, limits, txns, history, signal, onEntries = onOpenAccount, onCheckPhone = onCheckPhone, onSelect = { a ->
                selected = a?.takeIf { it != Account.PHONE }
                if (a != null) scope.launch { hero.go(if (a == Account.PHONE) HeroPage.PHONE else HeroPage.BALANCE) }
            })
        }

        // Only what is still running; a loan or DPS leaves the list when it is completed.
        if (dues.isNotEmpty()) item { SectionTitle("Due", "Add") { onOpenDue(null) } }
        items(dues, key = { "due${it.id}" }) { d -> DueCard(d, today, Modifier.animateItem()) { onOpenDue(d) } }

        item { SectionTitle("Recent", if (txns.isNotEmpty()) "See all" else null, onViewAll) }
        if (txns.isEmpty()) item { Empty("No entries") }
        items(recent, key = { "txn${it.id}" }) { t -> RecentRow(t, Modifier.animateItem()) { onOpenTxn(t) } }
    }
    }
}

/** Installments as dots: paid ones are filled and the next one is a ring. */
private fun paymentDots(d: DueEntity, c: Palette, today: Long): Pair<List<Dot>, Float> {
    val paid = if (d.amount > 0) (d.paid.toDouble() / d.amount).roundToInt() else 0
    // A loan's remaining installments are known; a DPS SMS doesn't say how many are left.
    val left = if (d.kind == DueKind.LOAN && d.principal != null && d.amount > 0)
        ceil((d.principal - d.paid).toDouble() / d.amount - .02).toInt().coerceAtLeast(1) else 1
    val n = (paid + left).coerceAtMost(MAX_PAYMENTS)
    val pitch = if (n <= 9) 34f else if (n <= 26) 24.4f else 12.2f
    val row = (CARD / pitch).toInt()
    val rows = (n + row - 1) / row
    val height = maxOf(36f, rows * pitch)
    val top = (height - rows * pitch) / 2
    val next = minOf(paid, n - 1)
    return List(n) { i ->
        Dot(i % row * pitch + pitch / 2, top + i / row * pitch + pitch / 2, pitch * if (i <= next) .33f else .13f,
            if (i <= next) c.red else c.faint, ring = i == next, blink = i == next && d.nextDue - today <= HOT_DAYS)
    } to height
}

/** Tapping turns a loan's or DPS's payments into the days left; the date opens the details. */
@Composable
private fun DueCard(d: DueEntity, today: Long, modifier: Modifier, onDetails: () -> Unit) {
    val c = N.c
    val days = d.nextDue - today
    val own = d.kind == DueKind.CUSTOM
    var counting by rememberSaveable(d.id) { mutableStateOf(false) }
    val (payments, height) = remember(d, c, today) { paymentDots(d, c, today) }
    val text = when { days < 0 -> "${-days} LATE"; days == 0L -> "TODAY"; days == 1L -> "1 DAY"; else -> "$days DAYS" }
    val dots = remember(payments, counting, text, c) { if (counting) digits(text, 4.8f, 0f, (height - 33.6f) / 2, c.red) else payments }
    NCard(modifier.fillMaxWidth(), onClick = { if (own) onDetails() else counting = !counting }, padding = 0.dp) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Body(d.title, maxLines = 1)
                Caption(d.subtitle().sentence(), size = 12.sp)
            }
            Box(Modifier.heightIn(min = 48.dp).clip(CircleShape).semantics(mergeDescendants = true) { contentDescription = "${d.title} details, ${Fmt.dueIn(d.nextDue).lowercase()}" }
                .clickable(role = Role.Button, onClick = onDetails).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                DotText(LocalDate.ofEpochDay(d.nextDue).let { "%02d %s".format(Locale.US, it.dayOfMonth, it.month.name.take(3)) }, pitch = 2.7.dp,
                    color = if (days <= HOT_DAYS) c.red else c.text)
            }
        }
        if (own) Spacer(Modifier.height(8.dp))
        else MorphDots(dots, CARD, Modifier.padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 18.dp).fillMaxWidth().aspectRatio(CARD / height),
            description = if (counting) text.lowercase() else "${Fmt.whole(d.paid)} paid")
    }
}

/** The dot grows with the amount: filled red for money out, a ring for money in. */
@Composable
private fun RecentRow(t: TxnEntity, modifier: Modifier, onClick: () -> Unit) {
    val c = N.c
    val color = if (!t.counted()) c.dim else if (t.isOut()) c.red else c.text
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(32.dp)) {
            val r = (3 + sqrt(t.amount / 100f) * .35f).coerceAtMost(14f).dp.toPx()
            if (t.isOut()) drawCircle(c.red, r) else drawCircle(color, r - 1.dp.toPx(), style = Stroke(2.dp.toPx()))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Body(t.note?.takeIf { it.isNotBlank() } ?: t.counterparty ?: t.category, maxLines = 1)
            Caption("${t.category} · ${t.acc().label} · ${Fmt.shortDate(t.timestamp)}", size = 12.sp)
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(Fmt.signed(t), fontSize = 15.sp, style = Tabular, color = color, maxLines = 1)
            if (t.fee > 0) Caption("Fee " + Fmt.money(t.fee), size = 11.sp)
        }
    }
}
