package app.dotledger.data

import androidx.room.withTransaction
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** One reentrant write boundary shared by ingestion, statements, edits, dues and restore. */
class Mutations(private val db: AppDatabase) {
    private val mutex = Mutex()
    private class Owner(val gate: Mutations) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<Owner>
    }
    suspend fun <T> restoreTransaction(block:suspend()->T,complete:()->Unit):T = mutex.withLock {
        withContext(Owner(this)) {
            val result=db.withTransaction { block() }
            withContext(kotlinx.coroutines.NonCancellable) { complete() }
            result
        }
    }
    suspend fun <T> run(block: suspend () -> T): T {
        if (currentCoroutineContext()[Owner]?.gate === this) return block()
        return mutex.withLock { withContext(Owner(this)) { db.withTransaction { block() } } }
    }
}
