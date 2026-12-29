package io.github.vandmollevej.photopack.sync

import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNUserNotificationCenter

/** Shows a message of the phone at once. Without the permission iOS shows nothing. */
internal fun showNotice(notice: Notice, text: String) {
    val content = UNMutableNotificationContent()
    content.setTitle("PhotoPack")
    content.setBody(text)
    val request = UNNotificationRequest.requestWithIdentifier("phone.${notice.name}", content = content, trigger = null)
    UNUserNotificationCenter.currentNotificationCenter().addNotificationRequest(request, withCompletionHandler = null)
}
