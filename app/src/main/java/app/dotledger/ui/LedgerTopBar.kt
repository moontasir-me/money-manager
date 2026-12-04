package app.dotledger.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dotledger.ui.theme.N
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun LedgerTopBar(vm:MainVm) {
    val rotation=remember{Animatable(0f)}
    LaunchedEffect(vm.refreshTick) {
        if(vm.refreshTick>0) { rotation.snapTo(0f);rotation.animateTo(360f,tween(550)) }
    }
    Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).clip(CircleShape)
            .semantics {contentDescription=if(vm.refreshing) "Refreshing SMS" else "Refresh SMS"}
            .clickable(enabled=!vm.refreshing,role=Role.Button,onClick=vm::refresh),contentAlignment=Alignment.Center) {
            DotIcon(DotIcons.REFRESH,17.dp,if(vm.refreshing)N.c.red else N.c.dim,
                Modifier.graphicsLayer{rotationZ=rotation.value})
        }
        Spacer(Modifier.width(6.dp))
        DotText("LEDGER",pitch=2.3.dp)
        Spacer(Modifier.weight(1f))
        Caption(LocalDate.now().format(DateTimeFormatter.ofPattern("dd MMM",Locale.US)).uppercase(),size=11.sp)
        Spacer(Modifier.width(8.dp))
    }
}
