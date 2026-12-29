package io.github.vandmollevej.photopack.i18n

import android.content.res.Configuration
import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import java.util.Locale

actual fun deviceLanguage(): String = Resources.getSystem().configuration.locales[0].toLanguageTag()

@Composable
actual fun WithLocale(code: String, content: @Composable () -> Unit) {
    val configuration = Configuration(LocalConfiguration.current)
    val locale = Locale.forLanguageTag(code)
    Locale.setDefault(locale)
    configuration.setLocale(locale)
    val resources = LocalContext.current.resources
    @Suppress("DEPRECATION")
    resources.updateConfiguration(configuration, resources.displayMetrics)
    CompositionLocalProvider(LocalConfiguration provides configuration, content = content)
}
