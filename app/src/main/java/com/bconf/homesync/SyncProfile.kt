package com.bconf.homesync

import android.content.Context
import android.os.Environment
import android.util.AtomicFile
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

data class Peer(val id: String, val name: String, val address: String = "")
data class Offer(val id: String, val label: String, val from: String)
data class SyncProfile(
    val phone: String = "",
    val peers: List<Peer> = emptyList(),
    val folderId: String = "",
    val dir: File? = null
)

fun Element.children(tag: String) = (0 until childNodes.length)
    .map { childNodes.item(it) }.filterIsInstance<Element>().filter { it.tagName == tag }

var Context.mobileSync: Boolean
    get() = getSharedPreferences("device", 0).getBoolean("mobileSync", false)
    set(value) {
        getSharedPreferences("device", 0).edit().putBoolean("mobileSync", value).apply()
    }

fun Context.readProfile(): SyncProfile {
    val id = getSharedPreferences("device", 0).getString("id", null) ?: return SyncProfile()
    val xml = AtomicFile(File(filesDir, "config.xml"))
    if (!xml.baseFile.exists()) return SyncProfile()
    val root = xml.openRead().use {
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(it).documentElement
    }
    val peers = root.children("device").filterNot { it.getAttribute("id") == id }.map {
        val address = it.children("address").firstOrNull { a -> a.textContent.startsWith("tcp://") }
        Peer(it.getAttribute("id"), it.getAttribute("name"), address?.textContent.orEmpty())
    }
    val folder = root.children("folder").singleOrNull()
    return SyncProfile(id, peers, folder?.getAttribute("id").orEmpty(),
        folder?.getAttribute("path")?.let(::File))
}

@Suppress("DEPRECATION")
val storageRoot: File get() = Environment.getExternalStorageDirectory()

fun File.validateDestination() {
    check(isAbsolute && canonicalFile == this && startsWith(storageRoot) && this != storageRoot &&
        !startsWith(File(storageRoot, "Android")) && this != File(storageRoot, "Download") &&
        relativeTo(storageRoot).path.split('/').none { it.startsWith('.') }) {
        "Выберите отдельную папку во внутренней памяти телефона"
    }
    check(!exists() || (isDirectory && canWrite())) { "Нет доступа к выбранной папке" }
}
