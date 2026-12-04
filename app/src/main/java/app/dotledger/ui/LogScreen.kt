package app.dotledger.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.dotledger.data.TxnEntity
import app.dotledger.model.Account
import java.time.YearMonth

@Composable
fun LogScreen(vm: MainVm, filter: Account?, onFilter: (Account?) -> Unit, onOpenTxn: (TxnEntity) -> Unit) {
    val txns by vm.txns.collectAsStateWithLifecycle()
    var monthStr by rememberSaveable { mutableStateOf(YearMonth.now().toString()) }
    val month = YearMonth.parse(monthStr)
    var query by rememberSaveable { mutableStateOf("") }

    val list = rememberCalculated(txns, monthStr, filter, query) {
        val q = query.trim().lowercase()
        txns.filter { t ->
            t.month() == month && (if (filter == null) !t.isMicro() else t.acc() == filter) &&
                (q.isEmpty() || listOfNotNull(t.counterparty, t.category, t.note, t.trxId).any { it.lowercase().contains(q) })
        }
    } ?: emptyList()
    val groups = remember(list) { list.groupBy { Fmt.date(it.timestamp) } }
    val sum = remember(list) { summarize(list) }
    val accounts = remember(txns) { listOf(null) + Account.entries.filter { a -> a != Account.CASH || txns.any { it.acc() == a } } }

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Header("ACTIVITY", "${list.size}") }
        item { MonthSwitcher(month) { monthStr = it.toString() } }
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(accounts) { a -> Pill(a?.label ?: "All", filter == a, { onFilter(a) }) }
            }
        }
        item { NField(query, { query = it }, "Search notes, categories or references", mono = false) }
        item { FlowMetrics(sum.income,sum.spent) }
        if (groups.isEmpty()) item { Empty("NOTHING HERE") }
        groups.forEach { (day, rows) ->
            item(key = "h$day") { Caption(Fmt.dayHeader(day), Modifier.padding(start = 4.dp, top = 8.dp)) }
            items(rows,key={"t${it.id}"}) { t ->
                NCard(Modifier.fillMaxWidth(),padding=0.dp) { TxnRow(t,{onOpenTxn(t)}) }
            }
        }
    }
}
