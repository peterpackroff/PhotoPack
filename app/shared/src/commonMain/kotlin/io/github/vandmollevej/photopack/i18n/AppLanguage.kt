package io.github.vandmollevej.photopack.i18n

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import io.github.vandmollevej.photopack.domain.MonthNames

/** The languages that PhotoPack speaks, each with its own name for itself. */
enum class AppLanguage(val code: String, val label: String, val months: List<String>) {
    Danish("da", "Dansk", listOf("Januar", "Februar", "Marts", "April", "Maj", "Juni", "Juli", "August", "September", "Oktober", "November", "December")),
    English("en", "English", listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")),
    French("fr", "Français", listOf("Janvier", "Février", "Mars", "Avril", "Mai", "Juin", "Juillet", "Août", "Septembre", "Octobre", "Novembre", "Décembre")),
    Spanish("es", "Español", listOf("Enero", "Febrero", "Marzo", "Abril", "Mayo", "Junio", "Julio", "Agosto", "Septiembre", "Octubre", "Noviembre", "Diciembre")),
    German("de", "Deutsch", listOf("Januar", "Februar", "März", "April", "Mai", "Juni", "Juli", "August", "September", "Oktober", "November", "Dezember")),
    ;

    companion object {
        /** The language of a tag such as "da-DK"; English when PhotoPack does not speak it. */
        fun of(tag: String): AppLanguage = entries.firstOrNull { it.code == tag.take(2).lowercase() } ?: English

        /** Makes [language] the one of the texts that are not resources. */
        fun use(language: AppLanguage) {
            MonthNames = language.months
        }
    }
}

/** Where the choice is kept on the phone. Until the user chooses, the language of the phone is used. */
const val LanguageKey = "language"

/** The language in use, and how to choose another one. */
class LanguageChoice(val current: AppLanguage, val choose: (AppLanguage) -> Unit)

val LocalLanguage = staticCompositionLocalOf { LanguageChoice(AppLanguage.English) {} }

/** The language of the phone, as a tag such as "da-DK". */
expect fun deviceLanguage(): String

/** Shows [content] with the resources of the language [code]. */
@Composable
expect fun WithLocale(code: String, content: @Composable () -> Unit)
