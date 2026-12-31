package com.bconf.homesync

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Color
import android.os.Bundle
import android.os.IBinder
import android.provider.DocumentsContract
import android.text.Html
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import androidx.activity.addCallback
import com.journeyapps.barcodescanner.ScanIntentResult
import com.journeyapps.barcodescanner.ScanOptions
import java.io.File

class MainActivity : SyncActivity() {
    private enum class Page { HOME, ADD, WAIT, FOLDER, MOVE }
    private lateinit var profile: SyncProfile
    private lateinit var page: Page
    private lateinit var title: TextView
    private lateinit var body: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var primary: Button
    private lateinit var headingBack: View
    private lateinit var logo: View
    private lateinit var navigationBar: View
    private var overview: SyncOverview? = null
    private lateinit var checkNow: View
    private var offer: Offer? = null
    private var destination: File? = null
    private var deviceInput = ""
    private var host = ""
    private var busy = false
    private var bound = false
    private var binder: SyncService.SettingsBinder? = null
    private var status: TextView? = null
    private val peers = mutableMapOf<String, TextView>()
    private var offers = emptyList<Offer>()

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            binder = service as SyncService.SettingsBinder
        }
        override fun onServiceDisconnected(name: ComponentName) { binder = null }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        profile = readProfile()
        deviceInput = savedInstanceState?.getString("input").orEmpty()
        host = savedInstanceState?.getString("host").orEmpty()
        destination = savedInstanceState?.getString("destination")?.let(::File)
        savedInstanceState?.getString("offer")?.let {
            offer = Offer(it, savedInstanceState.getString("label").orEmpty(),
                savedInstanceState.getString("from").orEmpty())
        }
        val screen = column()
        val heading = row()
        logo = ImageView(this).apply { setImageResource(R.drawable.ic_home) }
        heading.addView(logo, LinearLayout.LayoutParams(dp(29), dp(29)).apply {
            setMargins(dp(17), 0, dp(9), 0)
        })
        headingBack = heading.icon(R.drawable.ic_up, "Назад") { back() }
        title = label(size = 18, bold = true)
        heading.flex(title)
        checkNow = heading.icon(R.drawable.ic_sync, "Проверить папку") {
            if (SyncService.state.running) rescan() else enable()
        }
        heading.icon(android.R.drawable.ic_menu_info_details, "О приложении") {
            showPrivacy()
        }.setColorFilter(green)
        screen.addView(heading, -1, dp(48))
        body = column().apply { setPadding(dp(18), dp(4), dp(18), dp(6)) }
        scroll = ScrollView(this).apply { addView(body) }
        screen.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        primary = button("", true) {}
        screen.addView(primary, LinearLayout.LayoutParams(-1, dp(52)).apply {
            setMargins(dp(18), dp(8), dp(18), dp(14))
        })
        navigationBar = navigation(files = false) {
            startActivity(Intent(this, FilesActivity::class.java))
        }
        screen.addView(navigationBar)
        installContent(screen)
        onBackPressedDispatcher.addCallback(this) { back() }
        display(savedInstanceState?.getString("page")?.let(Page::valueOf) ?: initialPage())
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        readFields()
        outState.putString("input", deviceInput)
        outState.putString("host", host)
        outState.putString("page", page.name)
        outState.putString("destination", destination?.path)
        outState.putString("offer", offer?.id)
        outState.putString("label", offer?.label)
        outState.putString("from", offer?.from)
    }

    private fun initialPage() = when {
        profile.dir != null -> Page.HOME
        profile.peers.isNotEmpty() -> Page.WAIT
        else -> Page.ADD
    }

    private fun back() {
        if (busy) return
        if (page != initialPage()) display(initialPage()) else finish()
    }

    private fun button(text: String, main: Boolean = false, action: () -> Unit) =
        Button(this).apply {
            isAllCaps = false
            this.text = text
            textSize = 14f
            minHeight = dp(48)
            setTextColor(if (main) Color.WHITE else green)
            background = rounded(if (main) green else mint, 14)
            setOnClickListener { if (!busy) action() }
        }

    private fun LinearLayout.action(text: String, click: () -> Unit) {
        addView(button(text, action = click), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }

    private fun LinearLayout.note(text: String, color: Int = muted) =
        label(text, 14, color).apply {
            setSingleLine(false)
            ellipsize = null
            setPadding(0, dp(4), 0, dp(4))
        }.also { addView(it, -1, -2) }

    private fun card(heading: String, content: LinearLayout.() -> Unit) {
        val box = column().apply {
            background = rounded(Color.rgb(244, 247, 248), 18)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            addView(label(heading, 15, ink, true))
            content()
        }
        body.addView(box, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
    }

    private fun footer(text: String, click: () -> Unit) {
        primary.text = text
        primary.setOnClickListener { if (!busy) click() }
    }

    private fun display(next: Page) {
        page = next
        pending = null
        val home = next == Page.HOME
        navigationBar.visibility = if (home) View.VISIBLE else View.GONE
        checkNow.visibility = navigationBar.visibility
        logo.visibility = navigationBar.visibility
        headingBack.visibility = if (home) View.GONE else View.VISIBLE
        primary.visibility = headingBack.visibility
        overview = null
        status = null
        peers.clear()
        body.removeAllViews()
        scroll.scrollTo(0, 0)
        when (page) {
            Page.HOME -> home()
            Page.ADD -> addDevice()
            Page.WAIT -> waitForShare()
            Page.FOLDER, Page.MOVE -> chooseFolder()
        }
        updateStatus()
    }

    private fun home() {
        title.text = "HomeSync"
        val dir = checkNotNull(profile.dir)
        overview = SyncOverview(this, dir) {
            if (SyncService.state.running) {
                if (bound) unbindService(connection)
                binder = null
                bound = false
                stopService(Intent(this, SyncService::class.java))
            } else enable()
        }.also { body.addView(it, -1, -2) }
        body.addView(Switch(this).apply {
            text = "Мобильный интернет"
            textSize = 14f
            setTextColor(ink)
            minHeight = dp(48)
            setPadding(dp(14), 0, dp(14), 0)
            isChecked = mobileSync
            setOnCheckedChangeListener { _, checked ->
                mobileSync = checked
                if (SyncService.state.running) rescan()
            }
        }, -1, -2)
        card("Папка на телефоне") {
            val path = row()
            path.flex(column().apply {
                addView(label(dir.relativeTo(storageRoot).path, 14, ink, true))
                addView(label("ID · ${profile.folderId}", 12, muted))
            })
            path.addView(button("Сменить") {
                destination = null
                display(Page.MOVE)
            })
            addView(path, -1, -2)
        }
        card("Устройства") {
            for (peer in profile.peers) {
                val line = row()
                line.flex(column().apply {
                    addView(label(peer.name, 13, ink, true))
                    peers[peer.id] = label("", 12, muted).also { addView(it) }
                })
                line.icon(R.drawable.ic_more, "Настройки устройства") { deviceDetails(peer) }
                addView(line, -1, -2)
            }
            action("Добавить устройство") { display(Page.ADD) }
        }
        val phone = row()
        phone.flex(label("ID · ${profile.phone}", 13, muted).apply { setTextIsSelectable(true) })
        phone.addView(button("Копировать ID") { copyPhoneId() })
        body.addView(phone, -1, -2)
    }

    private fun showPrivacy() {
        val html = assets.open("index.html").bufferedReader().use { it.readText() }
        val body = html.substringAfter("<body>").substringBefore("</body>")
        AlertDialog.Builder(this)
            .setMessage(Html.fromHtml(body, Html.FROM_HTML_MODE_COMPACT))
            .setNegativeButton("Лицензии") { _, _ ->
                val notice = assets.open("NOTICE.txt").bufferedReader().use { it.readText() }
                val dialog = AlertDialog.Builder(this).setMessage(notice)
                    .setPositiveButton("Готово", null).show()
                dialog.findViewById<TextView>(android.R.id.message)?.setTextIsSelectable(true)
            }
            .setPositiveButton("Готово", null).show()
    }

    private fun copyPhoneId() {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("HomeSync", profile.phone))
        toast("ID телефона скопирован")
    }

    private fun deviceDetails(peer: Peer) {
        AlertDialog.Builder(this).setTitle(peer.name)
            .setMessage(peer.id + "\n\n" + peer.address.ifBlank { "Автоматический поиск" })
            .setNegativeButton("Назад", null)
            .setPositiveButton("Отключить") { _, _ ->
                edit({ removePeer(peer.id) }) { display(initialPage()) }
            }.show()
    }

    private fun addDevice() {
        val first = profile.dir == null
        title.text = if (first) "Подключить компьютер" else "Новое устройство"
        if (first) body.note("ШАГ 1 ИЗ 3    /    ОДНА СЕТЬ WI-FI", green)
        card("На компьютере") {
            note("Откройте Syncthing → Действия → Показать ID. Сканируйте QR-код или вставьте ID устройства ниже.")
            action("Сканировать QR-код") {
                readFields()
                val options = ScanOptions()
                    .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                    .setOrientationLocked(false).setBeepEnabled(false)
                    .setPrompt("Наведите камеру на QR-код Syncthing")
                startActivityForResult(options.createScanIntent(this@MainActivity), 43)
            }
        }
        card("На телефоне") {
            field("id", "ID устройства", deviceInput, 3)
            field("host", "IPv4 или IPv4:порт · необязательно", host, 1)
            note(if (first) "Телефон запросит доступ к файлам для синхронизации."
                else "Устройство получит доступ ко всей папке ${profile.dir?.name}, включая изменение и удаление файлов.")
        }
        status = body.note("", green)
        footer("Подключить") {
            readFields()
            val id = deviceInput.trim().uppercase().replace(Regex("[\\s-]"), "")
            if (!id.matches(Regex("[A-Z2-7]{52}([A-Z2-7]{4})?"))) {
                toast("Проверьте ID устройства Syncthing")
                return@footer
            }
            val address = host.trim()
            val ip = address.substringBefore(':')
            val port = address.substringAfter(':', "22000").toIntOrNull()
            if (address.isNotEmpty() && (!privateIp(ip) || port !in 1..65535)) {
                toast("Укажите локальный IPv4 с портом или без него")
                return@footer
            }
            val endpoint = if (address.isEmpty()) "" else "tcp://$ip:$port"
            edit({ addPeer(id, endpoint) }) {
                deviceInput = ""
                host = ""
                display(initialPage())
            }
        }
    }

    private fun privateIp(value: String): Boolean {
        val parts = value.split('.')
        if (parts.size != 4 || parts.any { it.toIntOrNull() !in 0..255 }) return false
        return parts[0] == "10" || parts.take(2) == listOf("192", "168") ||
            (parts[0] == "172" && parts[1].toInt() in 16..31)
    }

    private fun LinearLayout.field(key: String, placeholder: String, value: String, lines: Int) {
        addView(EditText(context).apply {
            tag = key
            hint = placeholder
            setText(value)
            textSize = 14f
            minHeight = dp(48)
            maxLines = lines
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
                (if (lines > 1) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
        }, -1, -2)
    }

    private fun readFields() {
        if (page != Page.ADD) return
        deviceInput = body.findViewWithTag<EditText>("id").text.toString()
        host = body.findViewWithTag<EditText>("host").text.toString()
    }

    private fun waitForShare() {
        title.text = "Подтвердите связь"
        body.note("ШАГ 2 ИЗ 3    /    ДОСТУП К ПАПКЕ", green)
        card("На компьютере") {
            note("В Syncthing примите запрос с телефона. Сверьте ID и отметьте нужную папку на вкладке «Общий доступ».")
            note(profile.phone, ink).setTextIsSelectable(true)
            action("Скопировать ID телефона") { copyPhoneId() }
        }
        card("Доступные папки") {
            status = note("", green)
            if (offers.isEmpty()) note("Папки появятся здесь автоматически. Если запроса нет, добавьте телефон на компьютере по ID.")
            for (item in offers) action(if (item.label == item.id) item.id else "${item.label} · ${item.id}") {
                offer = item
                destination = File(storageRoot, "Download/Sync")
                display(Page.FOLDER)
            }
        }
        for (peer in profile.peers) body.action("Отключить ${peer.name}") { deviceDetails(peer) }
        footer("Проверить подключение") {
            if (SyncService.state.running) rescan() else enable()
        }
    }

    private fun chooseFolder() {
        val move = page == Page.MOVE
        title.text = if (move) "Перенос папки" else "Папка на телефоне"
        if (!move) body.note("ШАГ 3 ИЗ 3    /    СИНХРОНИЗАЦИЯ", green)
        card(if (move) "Текущая папка" else "На компьютере") {
            note(if (move) profile.dir!!.relativeTo(storageRoot).path else "${offer!!.label} · ${offer!!.id}", ink)
        }
        card(if (move) "Новая папка" else "На телефоне") {
            note(destination?.relativeTo(storageRoot)?.path ?: "Выберите пустую папку во внутренней памяти.", ink)
            action("Выбрать папку") { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), 42) }
        }
        body.note(if (move) "Все файлы переместятся вместе с папкой на этом телефоне. На компьютере они останутся на месте."
            else "Файлы из выбранной папки тоже отправятся на компьютер. Изменения и удаления передаются в обе стороны.")
        status = body.note("", green)
        footer(if (move) "Перенести файлы" else "Начать синхронизацию") {
            val dir = destination
            if (dir == null) {
                toast("Сначала выберите папку")
                return@footer
            }
            if (move) edit({ move(dir) }) { display(Page.HOME) }
            else {
                val selected = checkNotNull(offer)
                edit({ accept(selected, dir) }) {
                    display(Page.HOME)
                }
            }
        }
    }

    @Deprecated("Platform activity result")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 42) {
            val uri = data?.data ?: return
            val id = DocumentsContract.getTreeDocumentId(uri)
            if (uri.authority != "com.android.externalstorage.documents" || !id.startsWith("primary:")) {
                toast("Выберите папку во внутренней памяти телефона")
                return
            }
            val picked = File(storageRoot, id.substringAfter(':'))
            try {
                picked.validateDestination()
                destination = picked
                display(page)
            } catch (e: Exception) {
                toast(e.message.orEmpty())
            }
        } else if (requestCode == 43) {
            val scanned = ScanIntentResult.parseActivityResult(resultCode, data)?.contents ?: return
            deviceInput = scanned.trim()
            display(Page.ADD)
        }
    }

    private var pending: (() -> Unit)? = null

    private fun edit(change: SyncEngine.() -> Unit, done: () -> Unit) {
        if (busy) return
        if (binder == null || !SyncService.state.ready) {
            pending = { edit(change, done) }
            if (!SyncService.state.running) enable()
            return
        }
        busy = true
        primary.isEnabled = false
        binder!!.edit(change) complete@{ error ->
            if (isDestroyed) return@complete
            busy = false
            primary.isEnabled = true
            if (error != null) toast(error.message ?: "Не удалось изменить настройки")
            else {
                profile = readProfile()
                done()
            }
        }
    }

    private fun rescan() {
        startForegroundService(Intent(this, SyncService::class.java).setAction(SyncService.RESCAN))
    }

    private fun updateStatus() {
        val state = SyncService.state
        overview?.render(state)
        val message = if (state.running || state.detail.isNotBlank())
            listOf(state.title, state.detail).filter(String::isNotBlank).joinToString("\n")
        else if (page == Page.ADD) "" else "Синхронизация выключена"
        if (status?.text != message) status?.text = message
        peers.forEach { (id, label) ->
            val link = state.links[id] ?: "Нет связи"
            if (label.text != link) label.text = link
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            val state = SyncService.state
            if (state.running && !bound) bound = bindService(
                Intent(this@MainActivity, SyncService::class.java), connection, 0
            )
            if (binder != null && state.ready) {
                val run = pending
                pending = null
                run?.invoke()
            }
            if (offers != state.offers) {
                offers = state.offers
                if (page == Page.WAIT && !busy) display(page)
            }
            updateStatus()
            body.postDelayed(this, 1000)
        }
    }

    override fun onResume() {
        super.onResume()
        tick.run()
    }

    override fun onPause() {
        body.removeCallbacks(tick)
        super.onPause()
    }

    override fun onDestroy() {
        if (bound) unbindService(connection)
        super.onDestroy()
    }
}
