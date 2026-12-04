package app.dotledger.ui

import androidx.compose.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Reports/filtering run off the UI thread and are recomputed only when their inputs change. */
@Composable
fun <T> rememberCalculated(vararg keys:Any?, calculate:()->T):T? {
    val result=remember(*keys){mutableStateOf<T?>(null)}
    LaunchedEffect(result) { result.value=withContext(Dispatchers.Default){calculate()} }
    return result.value
}
