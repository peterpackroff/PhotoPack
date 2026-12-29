package io.github.vandmollevej.photopack.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import io.github.vandmollevej.photopack.net.AndroidSecureStore
import java.io.File

/** The upload while the app is closed, run by Android when the phone has a network. */
class SyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val context = applicationContext
        syncOnce(AndroidSecureStore(context), AndroidPhotoLibrary(context), dataFolderOf(context)) { notice, text -> showNotice(context, notice, text) }
        return Result.success()
    }
}

internal fun dataFolderOf(context: Context): String = File(context.filesDir, "sync").absolutePath
