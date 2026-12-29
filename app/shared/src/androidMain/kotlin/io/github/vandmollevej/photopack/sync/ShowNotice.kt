package io.github.vandmollevej.photopack.sync

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build

private const val CHANNEL = "phone"

/** Shows a message of the phone; a tap on it opens the app. Without the permission Android shows nothing. */
internal fun showNotice(context: Context, notice: Notice, text: String) {
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    if (Build.VERSION.SDK_INT >= 26) {
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "PhotoPack", NotificationManager.IMPORTANCE_DEFAULT))
    }
    val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(context, CHANNEL) else @Suppress("DEPRECATION") Notification.Builder(context)
    context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
        builder.setContentIntent(PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE))
    }
    builder.setSmallIcon(context.applicationInfo.icon)
        .setContentTitle("PhotoPack")
        .setContentText(text)
        .setStyle(Notification.BigTextStyle().bigText(text))
        .setAutoCancel(true)
    manager.notify(notice.ordinal + 1, builder.build())
}
