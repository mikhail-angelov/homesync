package com.bconf.homesync

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.text.format.Formatter
import android.util.AtomicFile
import org.json.JSONObject
import org.w3c.dom.Element
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.URL
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

fun Context.hasFolderAccess() = if (Build.VERSION.SDK_INT >= 30) {
    Environment.isExternalStorageManager()
} else {
    checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
}

data class SyncState(
    val title: String = "Синхронизация выключена",
    val links: Map<String, String> = emptyMap(),
    val offers: List<Offer> = emptyList(),
    val detail: String = "",
    val running: Boolean = false,
    val remaining: Int = 0,
    val files: Int? = null,
    val bytes: Long = 0,
    val percent: Int? = null,
    val ready: Boolean = false
)

class SyncEngine(private val context: Context, private val cellular: Boolean) {
    private val home = context.filesDir
    private val binary = File(context.applicationInfo.nativeLibraryDir, "libsyncthingnative.so")
    private val config = AtomicFile(File(home, "config.xml"))
    private val log = File(context.cacheDir, "engine.log")
    private var process: Process? = null
    private var port = 0
    private var apiKey = ""
    private var profile = context.readProfile()

    private fun launch(vararg args: String): Process {
        val builder = ProcessBuilder(binary.path, *args)
        builder.environment().putAll(mapOf(
            "HOME" to home.path, "STHOMEDIR" to home.path, "STMONITORED" to "1",
            "STNOUPGRADE" to "1", "SQLITE_TMPDIR" to context.cacheDir.path
        ))
        return builder.directory(home).redirectErrorStream(true).redirectOutput(log).start()
    }

    private fun configure() {
        if (!config.baseFile.exists()) {
            val generator = launch("generate", "--no-port-probing", "--gui-user=homesync",
                "--gui-password=${UUID.randomUUID()}")
            if (!generator.waitFor(20, TimeUnit.SECONDS)) {
                generator.destroyForcibly()
                error("Не удалось создать профиль за 20 секунд")
            }
            check(generator.exitValue() == 0) { "Не удалось создать профиль Syncthing" }
        }
        val doc = config.openRead().use {
            DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(it)
        }
        val root = doc.documentElement
        fun Element.add(tag: String, value: String = "") = doc.createElement(tag).also {
            if (value.isNotEmpty()) it.textContent = value
            appendChild(it)
        }
        fun Element.replace(tag: String, vararg values: String) {
            children(tag).forEach { removeChild(it) }
            values.forEach { add(tag, it) }
        }

        root.children("options").single().apply {
            replace("globalAnnounceEnabled", cellular.toString())
            replace("natEnabled", cellular.toString())
            replace("relaysEnabled", "false")
            replace("crashReportingEnabled", "false")
            replace("startBrowser", "false")
            replace("urAccepted", "-1")
            replace("autoUpgradeIntervalH", "0")
            replace("localAnnounceEnabled", (!cellular).toString())
            replace("listenAddress", "tcp://0.0.0.0:22001", "quic://0.0.0.0:22001")
        }
        val gui = root.children("gui").single()
        apiKey = gui.children("apikey").single().textContent
        check(apiKey.isNotEmpty() && gui.children("password").any { it.textContent.isNotEmpty() })
        val devices = root.children("device")
        val own = if (profile.phone.isEmpty()) devices.single()
            else devices.single { it.getAttribute("id") == profile.phone }
        own.setAttribute("name", "HomeSync · Android")
        val localId = own.getAttribute("id")
        profile = profile.copy(phone = localId)
        context.getSharedPreferences("device", 0).edit().putString("id", localId).apply()
        devices.filter { it !== own }.forEach { root.removeChild(it) }
        for (peer in profile.peers) {
            val device = root.add("device")
            device.setAttribute("id", peer.id)
            device.setAttribute("name", peer.name)
            device.add("address", "dynamic")
            if (peer.address.isNotEmpty()) device.add("address", peer.address)
            if (!cellular) {
                device.replace("allowedNetwork", "192.168.0.0/16", "10.0.0.0/8", "172.16.0.0/12")
            }
        }

        val dir = profile.dir
        val folder = root.children("folder").singleOrNull { it.getAttribute("id") == profile.folderId }
        root.children("folder").filter { it !== folder }.forEach { root.removeChild(it) }
        if (dir != null) {
            dir.validateDestination()
            if (folder != null && !dir.isDirectory) {
                error("Верните папку ${dir.name} вместе с .stfolder и повторите запуск")
            }
            check(dir.isDirectory || dir.mkdirs()) { "Не удалось создать папку" }
            (folder ?: root.add("folder")).apply {
                setAttribute("id", profile.folderId)
                setAttribute("label", dir.name)
                setAttribute("path", dir.path)
                setAttribute("type", "sendreceive")
                setAttribute("ignorePerms", "true")
                setAttribute("rescanIntervalS", "3600")
                setAttribute("fsWatcherEnabled", "true")
                setAttribute("fsWatcherDelayS", "1")
                children("device").forEach { removeChild(it) }
                for (id in profile.peers.map { it.id } + localId) add("device").setAttribute("id", id)
            }
        }
        val out = config.startWrite()
        try {
            TransformerFactory.newInstance().newTransformer().transform(DOMSource(doc), StreamResult(out))
            config.finishWrite(out)
        } catch (e: Exception) {
            config.failWrite(out)
            throw e
        }
    }

    fun addPeer(rawId: String, address: String) {
        val id = request("svc/deviceid?id=${Uri.encode(rawId)}").optString("id")
        require(id.isNotBlank()) { "Неверный ID устройства. Откройте «Показать ID» на компьютере." }
        require(id != profile.phone) { "Нужен ID компьютера, а не этого телефона" }
        require(profile.peers.none { it.id == id }) { "Устройство уже подключено" }
        val peer = Peer(id, "Устройство ${id.take(7)}", address)
        change(profile.copy(peers = profile.peers + peer))
    }

    fun removePeer(id: String) {
        change(profile.copy(peers = profile.peers.filterNot { it.id == id }))
    }

    fun accept(offer: Offer, dir: File) {
        require(profile.dir == null && offer in offers()) { "Предложение папки больше не доступно" }
        dir.validateDestination()
        change(profile.copy(folderId = offer.id, dir = dir))
    }

    fun move(dir: File) {
        val old = checkNotNull(profile.dir)
        dir.validateDestination()
        check(!dir.startsWith(old) && !old.startsWith(dir)) { "Папки не должны быть вложены друг в друга" }
        check(dir.list()?.isEmpty() == true) { "Для переноса выберите пустую папку" }
        check(File(old, ".stfolder").exists()) { "Исходная папка недоступна" }
        check(request("db/status?folder=${Uri.encode(profile.folderId)}").optString("state") == "idle") {
            "Дождитесь окончания синхронизации"
        }
        change(profile.copy(dir = dir))
    }

    private fun change(next: SyncProfile) {
        val previous = profile
        val old = previous.dir
        val target = next.dir
        var moved = false
        stop()
        try {
            if (old != null && target != null && old != target) {
                check(old.renameTo(target)) { "Android не разрешил перенос. Исходная папка сохранена." }
                moved = true
            }
            profile = next
            configure()
        } catch (e: Exception) {
            profile = previous
            if (moved) check(target!!.renameTo(old!!)) { "Папка осталась в ${target.path}. Проверьте путь." }
            throw e
        } finally {
            if (profile.dir?.isDirectory != false) runEngine()
        }
    }

    fun start() {
        configure()
        runEngine()
    }

    private fun runEngine() {
        port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        process = launch("serve", "--no-browser", "--no-restart", "--gui-address=http://127.0.0.1:$port")
    }

    fun stop() {
        val child = process ?: return
        child.destroy()
        if (!child.waitFor(5, TimeUnit.SECONDS)) child.destroyForcibly().waitFor()
        process = null
    }

    private fun request(path: String, post: Boolean = false): JSONObject {
        val http = URL("http://127.0.0.1:$port/rest/$path").openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try {
            http.connectTimeout = 1500
            http.readTimeout = 4000
            http.instanceFollowRedirects = false
            http.setRequestProperty("X-API-Key", apiKey)
            if (post) http.requestMethod = "POST"
            check(http.responseCode in 200..299) { "Syncthing вернул код ${http.responseCode}" }
            return if (post) JSONObject() else http.inputStream.bufferedReader().use { JSONObject(it.readText()) }
        } finally {
            http.disconnect()
        }
    }

    private fun offers(): List<Offer> {
        val pending = request("cluster/pending/folders")
        return pending.keys().asSequence().mapNotNull { id ->
            val devices = pending.getJSONObject(id).getJSONObject("offeredBy")
            val from = profile.peers.firstOrNull { devices.has(it.id) } ?: return@mapNotNull null
            val label = devices.getJSONObject(from.id).optString("label").ifBlank { id }
            Offer(id, label, from.id)
        }.sortedBy { it.id }.toList()
    }

    fun status(rescan: Boolean): SyncState {
        check(process?.isAlive == true) { "Движок остановился. Проверьте конфигурацию и порт 22001." }
        val folderId = Uri.encode(profile.folderId)
        val links = request("system/connections").getJSONObject("connections")
        val dir = profile.dir
        var shared = 0
        var outgoing: JSONObject? = null
        fun link(id: String): String {
            val info = links.optJSONObject(id)
            if (info?.optBoolean("connected") != true) return "Не подключён"
            if (dir == null) return "Подключён"
            val remote = request("db/completion?folder=$folderId&device=$id")
            return when (remote.optString("remoteState")) {
                "notSharing" -> "Нет доступа к папке"
                "paused" -> "Папка на паузе"
                "valid" -> {
                    shared++
                    if (remote.optInt("needItems") > 0 &&
                        remote.optLong("needBytes") >= (outgoing?.optLong("needBytes") ?: 0L)) {
                        outgoing = remote
                    }
                    val transport = info.optString("type").substringBefore('-').uppercase()
                    if (transport == "RELAY") "Через ретранслятор" else "$transport · напрямую"
                }
                else -> "Проверка доступа"
            }
        }
        val connections = profile.peers.associate { it.id to link(it.id) }
        val online = profile.peers.any { links.optJSONObject(it.id)?.optBoolean("connected") == true }
        if (dir == null) {
            val title = when {
                profile.peers.isEmpty() -> "Готово к подключению"
                online -> "Ожидаем папку"
                else -> "Поиск устройства"
            }
            return SyncState(title, connections, if (profile.peers.isEmpty()) emptyList() else offers(),
                running = true, ready = true)
        }
        if (rescan) request("db/scan?folder=$folderId", true)
        val folder = request("db/status?folder=$folderId")
        val remaining = folder.optInt("needTotalItems")
        val needed = folder.optLong("needBytes")
        val error = folder.optString("error")
        val remote = outgoing
        val errors = folder.optInt("errors")
        val scanning = folder.optString("state") in listOf("scanning", "scan-waiting", "sync-preparing")
        val missing = profile.peers.size - shared
        val title = when {
            error.isNotBlank() -> "Ошибка папки"
            needed > dir.usableSpace -> "Недостаточно места"
            errors > 0 -> "Ошибки синхронизации"
            scanning -> "Проверка файлов"
            profile.peers.isEmpty() -> "Нет устройств"
            !online -> "Поиск устройств"
            shared == 0 -> "Ожидание доступа"
            remaining > 0 -> if (needed > 0) "Получение" else "Обновление"
            remote != null -> "Отправка"
            missing > 0 -> "На связи"
            else -> "Синхронизировано"
        }
        fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
        val detail = when {
            error.isNotBlank() -> error
            errors > 0 -> "Не удалось обновить · $errors"
            scanning -> "Сравниваем содержимое папки"
            profile.peers.isEmpty() -> "Добавьте компьютер ниже"
            !online -> if (cellular) "Поиск через мобильную сеть" else "Ждём подключения по Wi-Fi"
            shared == 0 -> "Проверьте общий доступ на компьютере"
            remaining > 0 && needed > 0 -> "Осталось ${size(needed)} · файлов ${folder.optInt("needFiles")}"
            remaining > 0 -> "Осталось изменений · $remaining"
            remote != null && remote.optLong("needBytes") > 0 ->
                "Осталось передать ${size(remote.optLong("needBytes"))}"
            remote != null -> "Осталось изменений · ${remote.optInt("needItems")}"
            missing > 0 -> "Актуально для $shared из ${profile.peers.size} устройств"
            else -> "Все изменения переданы"
        }
        // Progress is measured against the folder's total bytes, not the current batch.
        val total = folder.optLong("globalBytes")
        val percent = when {
            shared == 0 || scanning || errors > 0 || error.isNotBlank() -> null
            remaining > 0 && total > 0 && needed > 0 ->
                ((total - needed) * 100.0 / total).toInt().coerceIn(0, 99)
            remaining > 0 -> null
            remote != null -> remote.optDouble("completion", 0.0).toInt().coerceIn(0, 99)
            missing > 0 -> null
            else -> 100
        }
        return SyncState(title, connections, detail = detail, running = true,
            remaining = remaining + (remote?.optInt("needItems") ?: 0),
            files = folder.optInt("localFiles"), bytes = folder.optLong("localBytes"),
            percent = percent, ready = true)
    }
}
