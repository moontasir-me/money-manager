package app.dotledger.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.dotledger.data.DueEntity
import app.dotledger.data.TxnEntity
import app.dotledger.model.Account
import app.dotledger.ui.theme.N
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.absoluteValue

private val WIDGET_SHAPE = RoundedCornerShape(32.dp)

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
    val name by vm.prefs.userName.collectAsStateWithLifecycle()
    val dues by vm.dues.collectAsStateWithLifecycle()
    val limits by vm.lowLimits.collectAsStateWithLifecycle()
    val txns by vm.txns.collectAsStateWithLifecycle()
    val latest by vm.balances.collectAsStateWithLifecycle()
    val month = YearMonth.now()
    val summary = remember(txns) { summarize(txns.filter { it.month() == month }) }
    val accounts = remember(txns, latest) { accountBalances(txns, latest) }
    val total = accounts.filterKeys { it != Account.PHONE }.values.sumOf { it.amount ?: 0L }
    val phoneUsed = remember(txns) { txns.filter { it.acc() == Account.PHONE && it.isOut() && it.month() == month }.sumOf { it.amount } }
    val recent = remember(txns) { txns.filter { !it.isMicro() }.take(6) }
    val today = LocalDate.now().toEpochDay()
    val nextDue = dues.minByOrNull { it.nextDue }
    val anyHot = dues.any { it.nextDue - today <= 3 }

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 140.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Greeting(name) }

        if (!vm.smsGranted) item {
            Row(
                Modifier.fillMaxWidth().clip(CircleShape).background(N.c.surface).padding(start = 20.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Caption("SMS access is off", Modifier.weight(1f), color = N.c.text, size = 15.sp)
                NButton("Allow", onAskSms)
            }
        }

        // ---------- widget stack ----------
        item {
            // Opens on "Next due" when something is due within three days.
            val pager = rememberPagerState(initialPage = if (anyHot) 2 else 0) { 4 }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                HorizontalPager(pager, Modifier.fillMaxWidth().height(232.dp), pageSpacing = 12.dp) { page ->
                    Box(Modifier.fillMaxSize().stackEffect(pager, page)) {
                        when (page) {
                            0 -> BalanceWidget(total, summary, name)
                            1 -> MonthWidget(month, summary) { onOpenMonth(month) }
                            2 -> DueWidget(nextDue, today) { onOpenDue(nextDue) }
                            else -> PhoneWidget(accounts[Account.PHONE], phoneUsed, vm.phoneMsg, onCheckPhone)
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                PagerIndicator(pager.pageCount, pager.currentPage)
            }
        }

        // ---------- account tiles ----------
        item {
            val tiles = accounts.entries.toList()
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                tiles.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        pair.forEach { (acc, bal) ->
                            AccountTile(
                                acc, bal, Modifier.weight(1f),
                                low = bal.amount != null && bal.amount < (limits[acc] ?: Long.MIN_VALUE),
                            ) { if (acc == Account.PHONE) onCheckPhone() else onOpenAccount(acc) }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        // ---------- upcoming ----------
        item { SectionTitle("Upcoming", "Add") { onOpenDue(null) } }
        item {
            if (dues.isEmpty()) {
                Empty("Loans, DPS and reminders appear here")
            } else {
                NCard(Modifier.fillMaxWidth(), padding = 0.dp) {
                    val shown = dues.take(5)
                    shown.forEachIndexed { i, d ->
                        DueRow(d, today) { onOpenDue(d) }
                        if (i < shown.lastIndex) Hairline()
                    }
                }
            }
        }

        // ---------- recent ----------
        item { SectionTitle("Recent", if (txns.isNotEmpty()) "See all" else null, onViewAll) }
        item {
            if (txns.isEmpty()) {
                Empty("No transactions yet")
            } else {
                NCard(Modifier.fillMaxWidth(), padding = 0.dp) {
                    recent.forEachIndexed { i, t ->
                        TxnRow(t, { onOpenTxn(t) }, showDate = true)
                        if (i < recent.lastIndex) Hairline()
                    }
                }
            }
        }
    }
}

/** Neighbouring widgets shrink, fade and tilt slightly, so the stack reads as physical cards. */
private fun Modifier.stackEffect(pager: PagerState, page: Int): Modifier = graphicsLayer {
    val offset = (pager.currentPage - page) + pager.currentPageOffsetFraction
    val f = offset.absoluteValue.coerceIn(0f, 1f)
    val scale = lerp(1f, 0.86f, f)
    scaleX = scale
    scaleY = scale
    alpha = lerp(1f, 0.45f, f)
    rotationZ = -offset.coerceIn(-1f, 1f) * 4f
}

@Composable
private fun PagerIndicator(count: Int, current: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(count) { i ->
            val active = i == current
            Box(Modifier.height(6.dp).width(if (active) 20.dp else 6.dp).clip(CircleShape).background(if (active) N.c.text else N.c.line))
        }
    }
}

// ---------------- widgets ----------------

@Composable
private fun Widget(bg: Color, onClick: (() -> Unit)? = null, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    Box(
        Modifier.fillMaxSize().clip(WIDGET_SHAPE).background(bg)
            .then(if (onClick != null) Modifier.tap(onClick) else Modifier)
            .padding(24.dp),
        content = content,
    )
}

@Composable
private fun BalanceWidget(total: Long, summary: Summary, name: String) {
    val c = N.c
    Widget(c.ink) {
        Caption(if (name.isBlank()) "Balance" else "$name's balance", Modifier.align(Alignment.TopStart), color = c.inkDim, size = 14.sp)
        Text("৳", Modifier.align(Alignment.TopEnd), color = c.red, fontSize = 22.sp)
        Column(Modifier.align(Alignment.BottomStart)) {
            AmountDots(total, pitch = 7.dp, prefix = "", color = c.onInk, fracColor = c.inkDim)
            Spacer(Modifier.height(18.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                DotIcon(DotIcons.IN, 12.dp, c.onInk)
                Spacer(Modifier.width(8.dp))
                Text(Fmt.whole(summary.income), color = c.onInk, fontSize = 15.sp, style = Tabular)
                Spacer(Modifier.width(22.dp))
                DotIcon(DotIcons.OUT, 12.dp, c.red)
                Spacer(Modifier.width(8.dp))
                Text(Fmt.whole(summary.spent), color = c.red, fontSize = 15.sp, style = Tabular)
            }
        }
    }
}

@Composable
private fun MonthWidget(month: YearMonth, summary: Summary, onOpen: () -> Unit) {
    val c = N.c
    val f = if (summary.income > 0) summary.spent.toFloat() / summary.income else 0f
    Widget(c.surface, onClick = onOpen) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(150.dp), contentAlignment = Alignment.Center) {
                SpendRing(f, Modifier.fillMaxSize())
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    DotText("${(f * 100).toInt().coerceAtMost(999)}", pitch = 3.2.dp, color = if (f > 1f) c.red else c.text)
                    Spacer(Modifier.height(6.dp))
                    Caption("% spent", size = 11.sp)
                }
            }
            Spacer(Modifier.width(18.dp))
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(month.month.getDisplayName(TextStyle.FULL, Locale.US), color = c.text, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                Column {
                    Caption("In", size = 12.sp)
                    Text(Fmt.whole(summary.income), color = c.text, fontSize = 20.sp, style = Tabular)
                }
                Column {
                    Caption("Out", size = 12.sp)
                    Text(Fmt.whole(summary.spent), color = c.red, fontSize = 20.sp, style = Tabular)
                }
            }
        }
    }
}

@Composable
private fun DueWidget(due: DueEntity?, today: Long, onClick: () -> Unit) {
    val c = N.c
    if (due == null) {
        Widget(c.surface) {
            Caption("Next due", Modifier.align(Alignment.TopStart), size = 14.sp)
            Caption("Nothing due", Modifier.align(Alignment.Center), color = c.text, size = 16.sp)
        }
        return
    }
    val days = due.nextDue - today
    val hot = days <= 3
    val fg = if (hot) Color.White else c.text
    val dim = if (hot) Color.White.copy(alpha = 0.75f) else c.dim
    Widget(if (hot) c.red else c.surface, onClick = onClick) {
        Row(Modifier.align(Alignment.TopStart), verticalAlignment = Alignment.CenterVertically) {
            DotIcon(dueIcon(due.kind), 16.dp, fg)
            Spacer(Modifier.width(10.dp))
            Caption(due.title, color = fg, size = 15.sp)
        }
        Row(Modifier.align(Alignment.CenterStart), verticalAlignment = Alignment.Bottom) {
            DotText(if (days < 0) "${-days}" else "$days", pitch = 9.dp, color = fg)
            Spacer(Modifier.width(12.dp))
            Caption(
                when {
                    days < 0 -> "days late"
                    days == 0L -> "due today"
                    days == 1L -> "day left"
                    else -> "days left"
                },
                Modifier.padding(bottom = 6.dp), color = dim, size = 15.sp,
            )
        }
        Row(Modifier.align(Alignment.BottomStart).fillMaxWidth()) {
            Text("৳" + Fmt.money(due.amount), color = fg, fontSize = 16.sp, fontWeight = FontWeight.Medium, style = Tabular)
            Spacer(Modifier.weight(1f))
            Caption(Fmt.epochDay(due.nextDue), color = dim, size = 14.sp)
        }
    }
}

@Composable
private fun PhoneWidget(bal: AccBal?, used: Long, status: String?, onCheck: () -> Unit) {
    val c = N.c
    Widget(c.surface, onClick = onCheck) {
        Row(Modifier.align(Alignment.TopStart), verticalAlignment = Alignment.CenterVertically) {
            DotIcon(DotIcons.PHONE, 16.dp, c.text)
            Spacer(Modifier.width(10.dp))
            Caption("Phone balance", color = c.text, size = 15.sp)
        }
        Caption(status?.sentence() ?: "Tap to check", Modifier.align(Alignment.TopEnd), size = 12.sp)
        AmountDots(bal?.amount, pitch = 7.dp, modifier = Modifier.align(Alignment.CenterStart), prefix = "")
        Caption("Used ৳${Fmt.whole(used)} this month", Modifier.align(Alignment.BottomStart), size = 14.sp)
    }
}

// ---------------- tiles & rows ----------------

@Composable
private fun AccountTile(acc: Account, bal: AccBal, modifier: Modifier, low: Boolean, onClick: () -> Unit) {
    val c = N.c
    val fresh = bal.updated != null && System.currentTimeMillis() - bal.updated < 86_400_000L
    val fg = if (low) Color.White else c.text
    // A low balance turns the whole tile red, like Nothing's red widgets.
    Box(modifier.aspectRatio(1f).clip(WIDGET_SHAPE).background(if (low) c.red else c.surface).tap(onClick).padding(20.dp)) {
        Text(acc.label, Modifier.align(Alignment.TopStart), color = fg, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        if (fresh) {
            Box(Modifier.align(Alignment.TopEnd).padding(top = 6.dp).size(7.dp).clip(CircleShape).background(if (low) Color.White else c.red))
        }
        Column(Modifier.align(Alignment.BottomStart)) {
            Caption(
                if (low) "Low balance" else Fmt.ago(bal.updated).sentence(),
                color = if (low) Color.White.copy(alpha = 0.8f) else c.dim, size = 12.sp,
            )
            Spacer(Modifier.height(8.dp))
            AmountDots(bal.amount, pitch = 3.6.dp, prefix = "", color = fg, fracColor = if (low) Color.White.copy(alpha = 0.7f) else c.dim)
        }
    }
}

@Composable
private fun DueRow(d: DueEntity, today: Long, onClick: () -> Unit) {
    val c = N.c
    val days = d.nextDue - today
    val hot = days <= 3
    Row(Modifier.fillMaxWidth().tap(onClick).padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(42.dp).clip(CircleShape).background(if (hot) c.red else c.surface2), contentAlignment = Alignment.Center) {
            DotIcon(dueIcon(d.kind), 16.dp, if (hot) Color.White else c.text)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Body(d.title, maxLines = 1)
            Caption(d.subtitle().sentence(), size = 12.sp)
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            DotText(LocalDate.ofEpochDay(d.nextDue).dayOfMonth.toString().padStart(2, '0'), pitch = 2.6.dp, color = if (hot) c.red else c.text)
            Caption(
                when {
                    days < 0 -> "Late"
                    days == 0L -> "Today"
                    else -> LocalDate.ofEpochDay(d.nextDue).month.getDisplayName(TextStyle.SHORT, Locale.US)
                },
                color = if (hot) c.red else c.dim, size = 11.sp,
            )
        }
    }
}

/** "Good evening, Tanim" over the dot-matrix wordmark, with today's date. */
@Composable
private fun Greeting(name: String) {
    val hour = java.time.LocalTime.now().hour
    val part = when (hour) {
        in 5..11 -> "Good morning"
        in 12..16 -> "Good afternoon"
        in 17..21 -> "Good evening"
        else -> "Good night"
    }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Caption(if (name.isBlank()) part else "$part, $name", Modifier.weight(1f), color = N.c.text, size = 17.sp)
            Caption(Fmt.today())
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            RedDot(size = 10.dp)
            Spacer(Modifier.width(12.dp))
            DotText("LEDGER", pitch = 3.6.dp)
        }
    }
}
