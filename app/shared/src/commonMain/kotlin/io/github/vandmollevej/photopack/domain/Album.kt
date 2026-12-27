package io.github.vandmollevej.photopack.domain

/**
 * An album: a folder below one of the attached folders (requirement R68). [path] is where it is in that folder, [name] the
 * last part of it, and [covers] the ids of its newest four photos. [writable] says that the user may put photos in it.
 */
data class Album(
    val folderId: String,
    val path: String,
    val name: String,
    val count: Int = 0,
    val covers: List<String> = emptyList(),
    val writable: Boolean = false,
) {
    val key: String get() = "$folderId/$path"
}
