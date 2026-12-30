package io.github.vandmollevej.photopack.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.WorkerParameters
import io.github.vandmollevej.photopack.net.AndroidSecureStore
import java.io.File

/** The upload while the app is closed, run by Android when the phone has a network. */
class SyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val context = applicationContext
        val wait = inputData.getString(WAIT)
        if (wait != WAIT_LEAVE) {
            syncOnce(AndroidSecureStore(context), AndroidPhotoLibrary(context), dataFolderOf(context)) { notice, text -> showNotice(context, notice, text) }
        }
        when (wait) {
            WAIT_WIFI -> waitForWifi(context, WAIT_LEAVE, ExistingWorkPolicy.APPEND_OR_REPLACE)
            WAIT_LEAVE -> waitForWifi(context, WAIT_WIFI, ExistingWorkPolicy.APPEND_OR_REPLACE)
            // For a phone that was set up before there was a wait for Wi-Fi.
            else -> waitForWifi(context, WAIT_WIFI, ExistingWorkPolicy.KEEP)
        }
        return Result.success()
    }
}

internal fun dataFolderOf(context: Context): String = File(context.filesDir, "sync").absolutePath
