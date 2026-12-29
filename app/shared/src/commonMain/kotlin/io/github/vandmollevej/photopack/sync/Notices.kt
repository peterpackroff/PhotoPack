package io.github.vandmollevej.photopack.sync

import io.github.vandmollevej.photopack.net.SecureStore

private const val DAY_MILLIS = 24L * 60 * 60 * 1000
private const val GIGABYTE_BYTES = 1024L * 1024 * 1024

/** The messages that the phone itself shows, as the user chose them under Settings. Kept on the phone. */
data class NoticeSettings(
    /** Days without a backup of new photos before the user is reminded; 0 is off. */
    val remindDays: Int = 3,
    val failed: Boolean = false,
    val offline: Boolean = false,
    /** New photos in chosen folders are told by the server; this only keeps the square ticked. */
    val shared: Boolean = false,
    val bin: Boolean = true,
    val binGigabytes: Int = 5,
    val binPercent: Int = 80,
) {
    fun save(store: SecureStore) = store.write(KEY, "$remindDays,${flag(failed)},${flag(offline)},${flag(shared)},${flag(bin)},$binGigabytes,$binPercent")

    companion object {
        private const val KEY = "settings.notices"
        private fun flag(on: Boolean) = if (on) 1 else 0

        fun load(store: SecureStore): NoticeSettings {
            val v = store.read(KEY)?.split(',')?.map { it.toIntOrNull() ?: return NoticeSettings() }
            if (v == null || v.size != 7) return NoticeSettings()
            return NoticeSettings(v[0], v[1] == 1, v[2] == 1, v[3] == 1, v[4] == 1, v[5], v[6])
        }
    }
}

enum class Notice { Reminder, Failed, Offline, BinFull }

/** What one look at the phone and the server found. Null is what could not be told. */
data class Round(
    /** Photos that are not backed up. */
    val waiting: Int,
    val offline: Boolean = false,
    val failed: Boolean = false,
    val binBytes: Long? = null,
)

/** When the photos were last all backed up: the reminder counts from here. */
fun backedUp(store: SecureStore, now: Long) = store.write(BACKED_UP, now.toString())

private const val BACKED_UP = "notices.backedUp"
private const val REMINDED = "notices.reminded"

/** A thing that stays wrong is told once, and again only after it has been right in between. */
private fun SecureStore.once(notice: Notice, wrong: Boolean): Boolean {
    val key = "notices.told.${notice.name}"
    if (!wrong) {
        if (read(key) != "0") write(key, "0")
        return false
    }
    if (read(key) == "1") return false
    write(key, "1")
    return true
}

/** The messages that are due after [round]. */
fun dueNotices(store: SecureStore, round: Round, now: Long): List<Notice> {
    val chosen = NoticeSettings.load(store)
    val due = mutableListOf<Notice>()
    if (store.once(Notice.Offline, round.offline) && chosen.offline) due += Notice.Offline
    if (!round.offline && store.once(Notice.Failed, round.failed) && chosen.failed) due += Notice.Failed
    round.binBytes?.let { bytes ->
        val full = bytes * 100 >= chosen.binGigabytes * GIGABYTE_BYTES * chosen.binPercent
        if (store.once(Notice.BinFull, chosen.bin && full)) due += Notice.BinFull
    }
    val since = store.read(BACKED_UP)?.toLongOrNull()
    if (round.waiting == 0 || since == null) {
        backedUp(store, now)
    } else if (chosen.remindDays > 0) {
        val wait = chosen.remindDays * DAY_MILLIS
        val reminded = store.read(REMINDED)?.toLongOrNull() ?: 0
        if (now - since >= wait && now - reminded >= wait) {
            store.write(REMINDED, now.toString())
            due += Notice.Reminder
        }
    }
    return due
}

/** The text of a message in the language [language]; the title is the name of the app. */
fun noticeText(notice: Notice, language: String): String {
    val texts = NOTICE_TEXTS[language.take(2).lowercase()] ?: NOTICE_TEXTS.getValue("en")
    return texts[notice.ordinal]
}

// In the order of [Notice].
private val NOTICE_TEXTS = mapOf(
    "en" to listOf("New photos are not backed up. Open PhotoPack to transfer them.", "Some photos could not be transferred.", "There is no connection to the server.", "The recycle bin is almost full."),
    "da" to listOf("Nye billeder er ikke sikkerhedskopieret. Åbn PhotoPack for at overføre dem.", "Nogle billeder kunne ikke overføres.", "Der er ingen forbindelse til serveren.", "Papirkurven er næsten fuld."),
    "de" to listOf("Neue Fotos sind nicht gesichert. Öffnen Sie PhotoPack, um sie zu übertragen.", "Einige Fotos konnten nicht übertragen werden.", "Es besteht keine Verbindung zum Server.", "Der Papierkorb ist fast voll."),
    "es" to listOf("Hay fotos nuevas sin copia de seguridad. Abre PhotoPack para transferirlas.", "No se pudieron transferir algunas fotos.", "No hay conexión con el servidor.", "La papelera está casi llena."),
    "fr" to listOf("De nouvelles photos ne sont pas sauvegardées. Ouvrez PhotoPack pour les transférer.", "Certaines photos n’ont pas pu être transférées.", "Il n’y a pas de connexion au serveur.", "La corbeille est presque pleine."),
)
