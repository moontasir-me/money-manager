package app.dotledger.ui

import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.dotledger.model.Account
import app.dotledger.model.Categories
import app.dotledger.ui.theme.N
import java.time.LocalDate
import java.time.YearMonth

@Composable
fun StatsScreen(vm: MainVm, onOpenMonth: (YearMonth) -> Unit) {
    val txns by vm.txns.collectAsStateWithLifecycle()
    val allBalances by vm.allBalances.collectAsStateWithLifecycle()
    val saved by vm.statements.collectAsStateWithLifecycle()
    val upload = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) vm.openStatement(uri) }
    var monthStr by rememberSaveable { mutableStateOf(YearMonth.now().toString()) }
    val month = YearMonth.parse(monthStr)

    val data = rememberCalculated(txns, monthStr) {
        val all = txns.filter { it.month() == month }
        val inMonth = app.dotledger.data.Accounting.projected(all)
        val prev = summarize(txns.filter { it.month() == month.minusMonths(1) })
        val outs = inMonth.filter { it.isOut() }
        val ins = inMonth.filter { !it.isOut() }
        val daily = LongArray(month.lengthOfMonth())
        outs.forEach { daily[Fmt.date(it.timestamp).dayOfMonth - 1] += it.total() }
        StatsData(
            summary = summarize(inMonth),
            prevSpent = prev.spent,
            daily = daily,
            outByCat = outs.groupBy { it.category }.mapValues { e -> e.value.sumOf { it.total() } }.entries.sortedByDescending { it.value }.map { it.key to it.value },
            inByCat = ins.groupBy { it.category }.mapValues { e -> e.value.sumOf { it.total() } }.entries.sortedByDescending { it.value }.map { it.key to it.value },
            outByAcc = outs.groupBy { it.acc().label }.mapValues { e -> e.value.sumOf { it.total() } }.entries.sortedByDescending { it.value }.map { it.key to it.value },
            fees = all.filter { it.acc() != Account.PHONE }.sumOf { it.fee },
            dps = all.filter { it.category == Categories.DPS }.sumOf { it.amount },
            repaid = all.filter { it.category == Categories.LOAN_REPAY }.sumOf { it.amount },
            borrowed = all.filter { it.category == Categories.LOAN }.sumOf { it.amount },
            phoneUsed = all.filter { it.acc() == Account.PHONE && it.isOut() }.sumOf { it.amount },
        )
    }
    if(data==null){ Empty("Calculating monthly totals…");return }
    val today = LocalDate.now()
    val highlight = if (YearMonth.from(today) == month) today.dayOfMonth - 1 else -1

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Header("INSIGHTS") }
        item { FlowMetrics(data.summary.income,data.summary.spent) }
        item { MonthsCard(txns, month) { monthStr = it.toString() } }
        item { MonthSwitcher(month) { monthStr = it.toString() } }
        item {
            NCard(Modifier.fillMaxWidth(), onClick = { onOpenMonth(month) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label("Spending", color = N.c.text, size = 10.sp)
                    Spacer(Modifier.weight(1f))
                    Caption("Report ↗", size = 10.sp)
                }
                Spacer(Modifier.height(18.dp))
                MoneyAmount(data.summary.spent, size = 36.sp, color=N.c.red)
                Spacer(Modifier.height(12.dp))
                val delta = if (data.prevSpent > 0) ((data.summary.spent - data.prevSpent) * 100 / data.prevSpent) else null
                Caption(
                    listOfNotNull(
                        delta?.let { (if (it >= 0) "+" else "") + "$it% VS ${Fmt.monthLabel(month.minusMonths(1)).substringBefore(' ')}" },
                    ).joinToString("  ·  "),
                )
                Spacer(Modifier.height(20.dp))
                DotChart(data.daily, highlight)
                Spacer(Modifier.height(8.dp))

            }
        }
        item { BalanceTrendCard(allBalances) }
        item { Breakdown("Spending by category", data.outByCat, data.summary.spent) }
        item { Breakdown("Income by category", data.inByCat, data.summary.income) }
        item { Breakdown("Spending by account", data.outByAcc, data.summary.spent) }
        if (data.dps > 0 || data.repaid > 0 || data.borrowed > 0) item {
            NCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    DotIcon(DotIcons.LOAN, 14.dp, N.c.red); Spacer(Modifier.width(10.dp)); DotIcon(DotIcons.DPS, 14.dp, N.c.red)
                }
                Spacer(Modifier.height(14.dp))
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (data.dps > 0) Line("DPS", data.dps)
                    if (data.repaid > 0) Line("Repaid", data.repaid)
                    if (data.borrowed > 0) Line("Borrowed", data.borrowed)
                }
            }
        }
        item {
            StatementsCard(month, saved) {
                upload.launch(arrayOf("application/pdf", "text/csv", "text/comma-separated-values", "text/plain", "application/vnd.ms-excel"))
            }
        }
        if (data.fees > 0 || data.phoneUsed > 0) item {
            NCard(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (data.fees > 0) Line("Fees", data.fees)
                    if (data.phoneUsed > 0) Line("Phone", data.phoneUsed)
                }
            }
        }

    }
}

private data class StatsData(
    val summary: Summary,
    val prevSpent: Long,
    val daily: LongArray,
    val outByCat: List<Pair<String, Long>>,
    val inByCat: List<Pair<String, Long>>,
    val outByAcc: List<Pair<String, Long>>,
    val fees: Long,
    val dps: Long,
    val repaid: Long,
    val borrowed: Long,
    val phoneUsed: Long,
)

@Composable
private fun Line(label: String, value: Long) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Caption(label); Spacer(Modifier.weight(1f)); Body(Fmt.money(value), size = 15.sp)
    }
}

@Composable
private fun Breakdown(title: String, rows: List<Pair<String, Long>>, total: Long) {
    NCard(Modifier.fillMaxWidth()) {
        Body(title, size = 16.sp, weight = androidx.compose.ui.text.font.FontWeight.Medium)
        Spacer(Modifier.height(16.dp))
        if (rows.isEmpty() || total <= 0) {
            Caption("—", color = N.c.dim)
            return@NCard
        }
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            rows.forEachIndexed { i, (name, v) ->
                val f = v.toFloat() / total
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Body(name, Modifier.weight(1f), size = 14.sp, maxLines = 1)
                        Caption("${(f * 100).toInt()}%  ")
                        Body(Fmt.money(v), size = 14.sp)
                    }
                    Spacer(Modifier.height(8.dp))
                    DotBar(f, dot = 5.dp, color = N.c.red.copy(alpha = (1f - i * 0.12f).coerceAtLeast(0.45f)))
                }
            }
        }
    }
}
