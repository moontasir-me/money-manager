package app.dotledger.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.dotledger.data.DueEntity
import app.dotledger.data.TxnEntity
import app.dotledger.model.Account
import app.dotledger.ui.theme.N
import java.time.LocalDate
import java.time.YearMonth

@Composable
fun HomeScreen(
    vm: MainVm,
    onAskSms: () -> Unit,
    onCheckPhone: () -> Unit,
    onOpenAccount: (Account) -> Unit,
    onOpenTxn: (TxnEntity) -> Unit,
    onViewAll: () -> Unit,
    onOpenDue: (DueEntity?) -> Unit,
) {
    val dues by vm.dues.collectAsStateWithLifecycle()
    val limits by vm.lowLimits.collectAsStateWithLifecycle()
    val txns by vm.txns.collectAsStateWithLifecycle()
    val latest by vm.balances.collectAsStateWithLifecycle()
    val month = YearMonth.now()
    val summary = remember(txns) { summarize(txns.filter { it.month() == month }) }
    val accounts = remember(txns, latest) { accountBalances(txns, latest) }
    val total = accounts.filterKeys { it != Account.PHONE }.values.sumOf { it.amount ?: 0L }
    val recent = remember(txns) { txns.filter { !it.isMicro() }.take(6) }

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Header("LEDGER", Fmt.shortDate(System.currentTimeMillis())) }

        if (!vm.smsGranted) item {
            NCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RedDot(); Spacer(Modifier.width(10.dp)); Label("SMS OFF", color = N.c.text)
                }
                Spacer(Modifier.height(16.dp))
                NButton("Allow SMS", onAskSms, Modifier.fillMaxWidth())
            }
        }

        // ---------- alert: anything due within 3 days ----------
        val hot = dues.filter { it.nextDue - LocalDate.now().toEpochDay() <= 3 }
        if (hot.isNotEmpty()) item {
            val c = N.c
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(c.red).padding(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // At most three rows; the rest are one tap away in Upcoming.
                hot.take(MAX_ALERTS).forEach { d ->
                    val days = d.nextDue - LocalDate.now().toEpochDay()
                    Row(Modifier.fillMaxWidth().tap { onOpenDue(d) }, verticalAlignment = Alignment.CenterVertically) {
                        DotIcon(dueIcon(d.kind), 16.dp, Color.White)
                        Spacer(Modifier.width(12.dp))
                        Body(d.title, Modifier.weight(1f), color = Color.White, size = 15.sp, maxLines = 1)
                        Label(Fmt.money(d.amount), color = Color.White)
                        Spacer(Modifier.width(14.dp))
                        Label(
                            when {
                                days < 0 -> "LATE"
                                days == 0L -> "TODAY"
                                else -> "${days}D"
                            },
                            Modifier.width(44.dp), color = Color.White,
                        )
                    }
                }
                if (hot.size > MAX_ALERTS) Label("+${hot.size - MAX_ALERTS} MORE BELOW", color = Color.White.copy(alpha = 0.8f), size = 10.sp)
            }
        }

        // ---------- hero ----------
        item {
            val c = N.c
            val f = if (summary.income > 0) summary.spent.toFloat() / summary.income else 0f
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(c.ink)
                    .dotGrid(c.inkFaint, spacing = 16.dp, radius = 1.dp),
            ) {
                Column(Modifier.fillMaxWidth().padding(22.dp)) {
                    // Top row: label left, ring right — the ring has its own space, never behind the digits.
                    Row(Modifier.fillMaxWidth()) {
                        Label("BALANCE", color = c.inkDim)
                        Spacer(Modifier.weight(1f))
                        Box(Modifier.size(92.dp), contentAlignment = Alignment.Center) {
                            DotRing(f, Modifier.size(92.dp), rings = 3)
                            if (summary.income > 0) {
                                // Plain mono text: at this size dot glyphs blur.
                                Text(
                                    "${(f * 100).toInt().coerceAtMost(999)}%",
                                    color = if (f > 1f) c.red else c.onInk,
                                    fontFamily = Mono, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    AmountDots(total, pitch = 7.dp, color = c.onInk, fracColor = c.red, prefixColor = c.red)
                    Spacer(Modifier.height(26.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        DotIcon(DotIcons.IN, 14.dp, c.onInk)
                        Spacer(Modifier.width(8.dp))
                        Body(Fmt.money(summary.income), color = c.onInk, size = 16.sp, modifier = Modifier.weight(1f))
                        DotIcon(DotIcons.OUT, 14.dp, c.red)
                        Spacer(Modifier.width(8.dp))
                        Body(Fmt.money(summary.spent), color = c.red, size = 16.sp)
                    }
                }
            }
        }

        // ---------- accounts ----------
        item {
            val list = accounts.entries.toList()
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                list.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        pair.forEach { (acc, bal) ->
                            AccountCard(
                                acc, bal, Modifier.weight(1f),
                                index = list.indexOfFirst { it.key == acc } + 1,
                                share = if (acc != Account.PHONE && total > 0) (bal.amount ?: 0L).toFloat() / total else null,
                                low = bal.amount != null && bal.amount < (limits[acc] ?: Long.MIN_VALUE),
                                status = if (acc == Account.PHONE) vm.phoneMsg else null,
                                onClick = { if (acc == Account.PHONE) onCheckPhone() else onOpenAccount(acc) },
                            )
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        // ---------- dues ----------
        item { IconTitle(DotIcons.BELL, DotIcons.PLUS) { onOpenDue(null) } }
        item {
            if (dues.isEmpty()) {
                Empty("—")
            } else {
                NCard(Modifier.fillMaxWidth(), padding = 0.dp) {
                    dues.take(5).forEachIndexed { i, d ->
                        DueRow(d) { onOpenDue(d) }
                        if (i < minOf(dues.size, 5) - 1) Hairline()
                    }
                }
            }
        }

        // ---------- recent ----------
        item { IconTitle(DotIcons.LOG, if (txns.isNotEmpty()) DotIcons.ARROW else null, onViewAll) }
        item {
            if (txns.isEmpty()) {
                Empty("—")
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

/** Section marker without words: a dot icon on the left, an optional action icon on the right. */
@Composable
fun IconTitle(icon: Array<String>, action: Array<String>? = null, onAction: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(top = 10.dp, start = 6.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        DotIcon(icon, 18.dp, N.c.red)
        Spacer(Modifier.weight(1f))
        if (action != null) {
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(N.c.surface).tap(onAction),
                contentAlignment = Alignment.Center,
            ) { DotIcon(action, 14.dp, N.c.text) }
        }
    }
}

@Composable
private fun DueRow(d: DueEntity, onClick: () -> Unit) {
    val days = d.nextDue - LocalDate.now().toEpochDay()
    val hot = days <= 3
    val c = N.c
    Row(
        Modifier.fillMaxWidth().tap(onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(if (hot) c.redSoft else c.surface2),
            contentAlignment = Alignment.Center,
        ) {
            DotIcon(dueIcon(d.kind), 16.dp, if (hot) c.red else c.text)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Body(d.title, maxLines = 1)
            Label(d.subtitle(), size = 10.sp)
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            DotText(LocalDate.ofEpochDay(d.nextDue).dayOfMonth.toString().padStart(2, '0'), pitch = 2.6.dp,
                color = if (hot) c.red else c.text)
            Label(Fmt.epochDay(d.nextDue).substringAfter(' '), size = 9.sp, color = if (hot) c.red else c.dim)
        }
    }
}

@Composable
private fun AccountCard(
    acc: Account,
    bal: AccBal,
    modifier: Modifier,
    status: String?,
    index: Int,
    share: Float?,
    low: Boolean,
    onClick: () -> Unit,
) {
    val c = N.c
    val fresh = bal.updated != null && System.currentTimeMillis() - bal.updated < 86_400_000L
    NCard(
        modifier.then(if (low) Modifier.border(1.5.dp, c.red, RoundedCornerShape(24.dp)) else Modifier),
        onClick = onClick, padding = 16.dp,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label(acc.label, color = if (low) c.red else c.text)
            Spacer(Modifier.weight(1f))
            if (fresh) RedDot(size = 6.dp) else Label(index.toString().padStart(2, '0'), color = N.c.dim, size = 10.sp)
        }
        Spacer(Modifier.height(22.dp))
        AmountDots(bal.amount, pitch = 3.4.dp, prefix = "", color = if (low) c.red else c.text,
            fracColor = if (low) c.red else c.dim)
        Spacer(Modifier.height(14.dp))
        if (status != null) Label(status, size = 9.sp, color = N.c.red)
        else if (share != null) DotBar(share, dots = 16, dot = 5.dp)
        else DotBar(0f, dots = 16, dot = 5.dp)
    }
}

private const val MAX_ALERTS = 3
