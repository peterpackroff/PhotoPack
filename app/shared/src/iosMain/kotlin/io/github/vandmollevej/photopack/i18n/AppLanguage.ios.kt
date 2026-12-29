package io.github.vandmollevej.photopack.i18n

import androidx.compose.runtime.Composable
import platform.Foundation.NSLocale
import platform.Foundation.NSUserDefaults
import platform.Foundation.preferredLanguages

actual fun deviceLanguage(): String = NSLocale.preferredLanguages.firstOrNull() as? String ?: "en"

@Composable
actual fun WithLocale(code: String, content: @Composable () -> Unit) {
    // The resources are chosen by the preferred languages of the app.
    NSUserDefaults.standardUserDefaults.setObject(listOf(code), "AppleLanguages")
    content()
}
