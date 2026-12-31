package com.bconf.homesync

import android.content.Context
import android.content.Intent
import android.text.format.Formatter
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File
import java.nio.file.Files

data class Entry(
    val file: File,
    val bytes: Long,
    val modified: Long,
    val children: List<Entry>? = null
) {
    val directory get() = children != null

    fun descendants(): Sequence<Entry> = sequence {
        for (child in children.orEmpty()) {
            yield(child)
            yieldAll(child.descendants())
        }
    }

    fun size(context: Context): String = Formatter.formatShortFileSize(context, bytes)

    // Recheck the confirmation snapshot. Never recursively remove unlisted files.
    fun deleteLocal(root: File) {
        check(file != root && readEntry(file, root) == this) { "Содержимое изменилось. Обновите список." }
        val items = descendants().toList().asReversed() + this
        check(items.all { !it.directory || it.file.list()?.size == it.children?.size }) {
            "В папке есть скрытые или служебные файлы. Удаление отменено."
        }
        for (entry in items) {
            val path = entry.file
            check(path.canonicalFile == path && path.startsWith(root) &&
                (entry.directory || (path.length() == entry.bytes && path.lastModified() == entry.modified))
            ) { "Содержимое изменилось. Удаление остановлено." }
            check(path.delete()) { "Не удалось удалить ${path.name}" }
        }
    }
}

fun readEntry(file: File, root: File): Entry {
    check(file.canonicalFile == file && file.startsWith(root)) { "Недоступный путь" }
    if (!file.isDirectory) {
        check(file.isFile) { "Файл недоступен" }
        return Entry(file, file.length(), file.lastModified())
    }
    val children = checkNotNull(file.listFiles()) { "Не удалось прочитать папку" }
        .filter { !it.name.startsWith('.') && !it.name.startsWith("~syncthing~") &&
            !Files.isSymbolicLink(it.toPath()) }
        .sortedBy { it.name }
        .map { readEntry(it, root) }
    return Entry(file, children.sumOf { it.bytes }, file.lastModified(), children)
}

fun Context.openFile(file: File) {
    check(file.canonicalFile == file && file.isFile && file.startsWith(checkNotNull(readProfile().dir)))
    val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
    val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase())
        ?: contentResolver.getType(uri) ?: "*/*"
    val open = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    startActivity(Intent.createChooser(open, "Открыть файл"))
}
