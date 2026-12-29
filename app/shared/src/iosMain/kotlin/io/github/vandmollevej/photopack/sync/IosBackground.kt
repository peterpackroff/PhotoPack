package io.github.vandmollevej.photopack.sync

import io.github.vandmollevej.photopack.net.SecureStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask

internal val iosPhotoLibrary: PhotoLibrary by lazy { IosPhotoLibrary() }

internal fun iosDataFolder(): String {
    val support = NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true).first() as String
    return "$support/sync"
}

/** One round of the upload in the background time that iOS gave. [done] is called when it is over; the result stops it. */
fun startBackgroundSync(secureStore: SecureStore, done: (Boolean) -> Unit): () -> Unit {
    val job: Job = CoroutineScope(Dispatchers.Main).launch {
        syncOnce(secureStore, iosPhotoLibrary, iosDataFolder(), ::showNotice)
    }
    job.invokeOnCompletion { cause -> done(cause == null) }
    return { job.cancel() }
}
