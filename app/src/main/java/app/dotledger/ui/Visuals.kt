package app.dotledger.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dotledger.ui.theme.N

/** Shared money-in/out cards with real figures, used by Activity and Insights. */
@Composable
fun FlowMetrics(income: Long, spent: Long, modifier: Modifier = Modifier) {
    val c = N.c
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf(false to income, true to spent).forEach { (out, amount) ->
            Column(Modifier.weight(1f)
                .background(if (out) c.redSoft else c.surface,RoundedCornerShape(24.dp)).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    DotIcon(if (out) DotIcons.OUT else DotIcons.IN, 12.dp, if (out) c.red else c.dim)
                    Spacer(Modifier.width(8.dp))
                    Label(if (out) "Out" else "In", size=9.sp, color=if(out)c.red else c.dim)
                }
                MoneyAmount(amount, Modifier.fillMaxWidth(), size=23.sp, color=if(out)c.red else c.text)
            }
        }
    }
}
