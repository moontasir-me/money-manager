package app.dotledger.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
    val unread by vm.unmatched.collectAsStateWithLifecycle()
    val dues by vm.dues.collectAsStateWithLifecycle()
    val finished by vm.finishedDps.collectAsStateWithLifecycle()
    val limits by vm.lowLimits.collectAsStateWithLifecycle()
    val txns by vm.txns.collectAsStateWithLifecycle()
    val latest by vm.balances.collectAsStateWithLifecycle()
    val month = YearMonth.now()
    val summary = remember(txns) { summarize(txns.filter { it.month() == month }) }
    val accounts = remember(txns, latest) { accountBalances(txns, latest) }
    val moneyAccounts = accounts.filterKeys { it != Account.PHONE }
    val knownAccounts = moneyAccounts.values.count { it.amount != null }
    val total = moneyAccounts.values.mapNotNull { it.amount }.takeIf { it.isNotEmpty() }?.sum()
    val phoneUsed = remember(txns) { txns.filter { it.acc() == Account.PHONE && it.isOut() && it.month() == month }.sumOf { it.amount } }
    val recent = remember(txns) { txns.filter { !it.isMicro() }.take(6) }
    val today = LocalDate.now().toEpochDay()
    val nextDue = dues.minByOrNull { it.nextDue }
    val anyHot = dues.any { it.nextDue - today <= 3 }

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

        // ---------- widget stack ----------
        item {
            val pager = rememberPagerState { 4 }
            val scope = rememberCoroutineScope()
            val widgetHeight = (212 * LocalDensity.current.fontScale.coerceAtLeast(1f)).dp
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                HorizontalPager(pager, Modifier.fillMaxWidth().height(widgetHeight), pageSpacing = 12.dp) { page ->
                    Box(Modifier.fillMaxSize().stackEffect(pager, page).semantics { contentDescription=listOf("Balance","Month","Due","Phone")[page]+" card, ${page+1} of 4" }) {
                        when (page) {
                            0 -> BalanceWidget(total, summary, knownAccounts, moneyAccounts.size)
                            1 -> MonthWidget(month, summary) { onOpenMonth(month) }
                            2 -> DueWidget(nextDue, today) { onOpenDue(nextDue) }
                            else -> PhoneWidget(accounts[Account.PHONE], phoneUsed, vm.phoneMsg, onCheckPhone)
                        }
                    }
                }
                PagerIndicator(pager.currentPage) { scope.launch { pager.animateScrollToPage(it) } }
            }
        }

        if (anyHot && nextDue != null) item {
            NCard(Modifier.fillMaxWidth(), onClick = { onOpenDue(nextDue) }, padding = 0.dp) {
                DueRow(nextDue, today) { onOpenDue(nextDue) }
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
                                low = bal.amount != null && (limits[acc] ?: 0L)>0 && bal.amount < (limits[acc] ?: 0L),
                            ) { if (acc == Account.PHONE) onCheckPhone() else onOpenAccount(acc) }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        // ---------- upcoming ----------
        if(dues.isNotEmpty()) item { SectionTitle("Due", "Add") { onOpenDue(null) } }
        if(dues.isNotEmpty()) item {
            run {
                NCard(Modifier.fillMaxWidth(), padding = 0.dp) {
                    val shown = dues.take(5)
                    shown.forEachIndexed { i, d ->
                        DueRow(d, today) { onOpenDue(d) }
                        if (i < shown.lastIndex) Hairline()
                    }
                }
            }
        }

        if (finished.isNotEmpty()) item { SectionTitle("Finished DPS", null) {} }
        if (finished.isNotEmpty()) item {
            NCard(Modifier.fillMaxWidth(), padding = 0.dp) {
                val shown = finished.take(3)
                shown.forEachIndexed { i, d ->
                    DueRow(d, today) { onOpenDue(d) }
                    if (i < shown.lastIndex) Hairline()
                }
            }
        }

        // ---------- recent ----------
        item { SectionTitle("Recent", if (txns.isNotEmpty()) "See all" else null, onViewAll) }
        item {
            if (txns.isEmpty()) {
                Empty("No entries")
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
private fun PagerIndicator(current: Int, onSelect: (Int) -> Unit) {
    Row(horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically) {
        listOf("Balance","Month","Due","Phone").forEachIndexed { i,label ->
            val active=i==current
            val width by animateDpAsState(if(active)16.dp else 5.dp,label="page marker")
            Box(Modifier.size(44.dp).clip(CircleShape)
                .semantics {contentDescription="$label card"}
                .selectable(active,role=Role.Tab,onClick={onSelect(i)}),contentAlignment=Alignment.Center) {
                Box(Modifier.width(width).height(5.dp).clip(CircleShape).background(if(active)N.c.text else N.c.line))
            }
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
private fun BalanceWidget(total: Long?, summary: Summary, known: Int, count: Int) {
    val c=N.c
    val fraction by androidx.compose.animation.core.animateFloatAsState(
        if(summary.income>0)summary.spent.toFloat()/summary.income else 0f,
        androidx.compose.animation.core.tween(450),label="balance ring")
    Widget(c.ink) {
        DotRing(fraction,Modifier.align(Alignment.CenterEnd).size(84.dp).graphicsLayer{alpha=.6f},rings=3)
        Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.SpaceBetween) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Caption("Balance"+(if(known<count) " · $known/$count" else ""),color=c.inkDim,size=13.sp)
                Spacer(Modifier.weight(1f))
                Text("৳",color=app.dotledger.ui.theme.NothingRed,fontSize=23.sp)
            }
            Column {
                MoneyAmount(total,Modifier.fillMaxWidth(),size=43.sp,color=c.onInk,symbol=false)
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    DotIcon(DotIcons.IN,11.dp,c.inkDim)
                    Spacer(Modifier.width(7.dp));Text(Fmt.whole(summary.income),color=c.onInk,fontSize=13.sp,style=Tabular)
                    Spacer(Modifier.width(22.dp));DotIcon(DotIcons.OUT,11.dp,c.red)
                    Spacer(Modifier.width(7.dp));Text(Fmt.whole(summary.spent),color=c.red,fontSize=13.sp,style=Tabular)
                }
            }
        }
    }
}

@Composable
private fun MonthWidget(month: YearMonth, summary: Summary, onOpen: () -> Unit) {
    val c = N.c
    val f = if (summary.income > 0) summary.spent.toFloat() / summary.income else 0f
    Widget(c.surface, onClick = onOpen) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Body(month.month.getDisplayName(TextStyle.FULL, Locale.US),size=17.sp,weight=FontWeight.Medium)
                Spacer(Modifier.weight(1f))
                DotIcon(DotIcons.ARROW, 16.dp, c.dim)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(112.dp), contentAlignment = Alignment.Center) {
                    SpendRing(f, Modifier.fillMaxSize())
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (summary.income > 0) "${(f * 100).toInt().coerceAtMost(999)}%" else "—", color = c.text, fontSize = 24.sp, style = Tabular)
                        Caption("of income", size = 10.sp)
                    }
                }
                Spacer(Modifier.width(22.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column { Caption("Money in", size = 11.sp); MoneyAmount(summary.income, size = 20.sp) }
                    Column { Caption("Money out", size = 11.sp); MoneyAmount(summary.spent, size = 20.sp, color=c.red) }
                }
            }
            Caption(Fmt.monthLabel(month), size = 11.sp)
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
    val urgent=days<=0
    val fg=if(urgent)Color.White else if(hot)Color(0xFF201A10) else c.text
    val dim=fg.copy(alpha=.7f)
    Widget(if(urgent)app.dotledger.ui.theme.NothingRed else if(hot)Color(0xFFE9B54A) else c.surface,onClick=onClick) {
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
        Caption(status?.sentence() ?: if (bal?.estimated == true) "Estimated · tap to check" else "Tap to check", Modifier.align(Alignment.TopEnd), size = 12.sp)
        AmountDots(bal?.amount, pitch = 7.dp, modifier = Modifier.align(Alignment.CenterStart), prefix = "")
        Caption("Used ৳${Fmt.whole(used)} this month", Modifier.align(Alignment.BottomStart), size = 14.sp)
    }
}

// ---------------- tiles & rows ----------------

@Composable
private fun AccountTile(acc: Account, bal: AccBal, modifier: Modifier, low: Boolean, onClick: () -> Unit) {
    val c=N.c
    val foreground=if(low)Color.White else c.text
    val secondary=if(low)Color.White.copy(alpha=.75f) else c.dim
    Column(modifier.clip(RoundedCornerShape(28.dp))
        .background(if(low)app.dotledger.ui.theme.NothingRed else c.surface)
        .clickable(onClick=onClick).heightIn(min=166.dp).padding(17.dp),verticalArrangement=Arrangement.SpaceBetween) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            Body(acc.label,Modifier.weight(1f),color=foreground,size=16.sp,weight=FontWeight.Medium)
            BrandMark(acc,Modifier.size(42.dp),color=if(low)Color.White.copy(alpha=.85f) else c.dim)
        }
        Spacer(Modifier.height(22.dp))
        Column {
            Caption(if(low) "Low balance" else if(bal.amount==null) "No balance" else
                (if(bal.estimated) "~ " else "")+Fmt.ago(bal.updated).lowercase(),color=secondary,size=10.sp)
            Spacer(Modifier.height(9.dp))
            MoneyAmount(bal.amount,Modifier.fillMaxWidth(),size=25.sp,color=foreground,symbol=false)
        }
    }
}

@Composable
private fun DueRow(d: DueEntity, today: Long, onClick: () -> Unit) {
    val c = N.c
    val done = d.isFinished()
    val days = if (done) Long.MAX_VALUE else d.nextDue - today
    val hot = days <= 3
    Row(Modifier.fillMaxWidth().tap(onClick).padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(42.dp).clip(CircleShape).background(if(days<=0)app.dotledger.ui.theme.NothingRed else if(hot)c.warningSoft else c.surface2), contentAlignment = Alignment.Center) {
            DotIcon(dueIcon(d.kind),16.dp,if(days<=0)Color.White else if(hot)c.warning else c.text)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Body(d.title, maxLines = 1)
            Caption(d.subtitle().sentence(), size = 12.sp)
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            DotText(LocalDate.ofEpochDay(d.nextDue).dayOfMonth.toString().padStart(2, '0'), pitch = 2.6.dp, color = if(days<=0)c.red else if(hot)c.warning else c.text)
            Caption(
                when {
                    days < 0 -> "Late"
                    days == 0L -> "Today"
                    done -> LocalDate.ofEpochDay(d.nextDue).month.getDisplayName(TextStyle.SHORT, Locale.US) + " · Done"
                    else -> LocalDate.ofEpochDay(d.nextDue).month.getDisplayName(TextStyle.SHORT, Locale.US)
                },
                color = if(done)c.success else if(days<=0)c.red else if(hot)c.warning else c.dim, size = 11.sp,
            )
        }
    }
}
