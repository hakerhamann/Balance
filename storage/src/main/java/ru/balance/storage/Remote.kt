package ru.balance.storage

import android.content.Context
import androidx.work.*
import kotlinx.coroutines.flow.Flow
import java.io.IOException


enum class Receipt { ACCEPTED, DUPLICATE, CONFLICT }
interface Replica {
    fun invalidations(space: String): Flow<Unit>
    suspend fun push(change: Pending): Receipt
    suspend fun pullAndMerge(space: String)
}

class Synchronize(private val journal: Journal, private val replica: Replica) {
    suspend fun flush(space: String): Boolean {
        while (true) {
            val item = journal.first(space) ?: break
            when (replica.push(item)) {
                Receipt.CONFLICT -> return false
                Receipt.ACCEPTED, Receipt.DUPLICATE -> journal.ack(item)
            }
        }
        replica.pullAndMerge(space)
        return true
    }
}

interface SyncProvider { val cloud: Cloud }

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val sync = (applicationContext as? SyncProvider)?.cloud ?: return Result.failure()
        val space = inputData.getString("space") ?: return Result.failure()
        return try {
            if (sync.flush(space)) Result.success() else Result.failure()
        } catch (_: IOException) { Result.retry() }
    }

    companion object {
        fun schedule(context: Context, space: String) {
            val request = OneTimeWorkRequestBuilder<SyncWorker>()
                .setInputData(workDataOf("space" to space))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("sync-$space",
                ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }
    }
}
