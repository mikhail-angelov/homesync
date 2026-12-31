package com.bconf.homesync

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.TextView
import androidx.activity.addCallback
import java.io.File
import java.util.concurrent.Executors

class FilesActivity : SyncActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val files = FileRows(::actions)
    private lateinit var list: ListView
    private lateinit var empty: TextView
    private lateinit var title: TextView
    private lateinit var summary: TextView
    private lateinit var up: ImageButton
    private lateinit var search: EditText
    private lateinit var searchButton: ImageButton
    private lateinit var location: LinearLayout
    private lateinit var sortButton: TextView
    private val sortNames = listOf("По имени", "По размеру", "По дате")
    private val prefs by lazy { getSharedPreferences("device", 0) }
    private var order = 0
    private lateinit var rootFolder: File
    private lateinit var current: File
    private var tree: Entry? = null
    private var busy = false
    private var loadingError: String? = null
    private val positions = mutableMapOf<File, Pair<Int, Int>>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val profile = readProfile()
        if (profile.dir == null) {
            finish()
            return
        }
        rootFolder = profile.dir
        order = prefs.getInt("order", 0)
        current = savedInstanceState?.getString("path")?.let(::File)?.takeIf { it.startsWith(rootFolder) } ?: rootFolder
        val body = column()
        installContent(body)
        val top = row().apply { setPadding(dp(16), 0, dp(4), 0) }
        top.flex(label("Файлы", 22, ink, true))
        searchButton = top.icon(R.drawable.ic_search, "Поиск") { showSearch(!searching) }
        body.addView(top, -1, dp(56))

        val tools = row().apply { setPadding(0, 0, dp(8), 0) }
        location = row()
        up = location.icon(R.drawable.ic_up, "На уровень выше") { goUp() }
        val text = column()
        title = label(size = 17, bold = true)
        summary = label(size = 12, color = muted)
        text.addView(title)
        text.addView(summary)
        text.setOnClickListener { if (current != rootFolder) navigate(rootFolder) }
        location.flex(text)
        tools.flex(location)
        search = EditText(this).apply {
            hint = "Поиск во всех папках"
            textSize = 15f
            setSingleLine()
            visibility = View.GONE
            setPadding(dp(16), 0, dp(6), 0)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    render()
                    list.setSelection(0)
                }
            })
        }
        tools.flex(search)
        sortButton = label(sortNames[order], 13, green, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(8), 0, dp(8), 0)
            setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_sort, 0, 0, 0)
            compoundDrawablePadding = dp(4)
            setOnClickListener { sortMenu() }
        }
        tools.addView(sortButton, -2, dp(48))
        body.addView(tools, -1, dp(60))
        list = ListView(this).apply {
            adapter = files
            isFastScrollEnabled = true
            dividerHeight = 1
            setOnItemClickListener { _, _, position, _ -> open(files.getItem(position)) }
            setOnItemLongClickListener { _, view, position, _ ->
                actions(view, files.getItem(position))
                true
            }
        }
        empty = label("", 16, muted).apply {
            gravity = Gravity.CENTER
            setSingleLine(false)
            setPadding(dp(24), dp(16), dp(24), dp(16))
            setOnClickListener { if (!hasFolderAccess()) enable() else reload() }
        }
        body.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        body.addView(empty, LinearLayout.LayoutParams(-1, 0, 1f))
        list.emptyView = empty
        body.addView(navigation(files = true) { finish() })
        onBackPressedDispatcher.addCallback(this) { goUp() }
        render()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("path", current.path)
        super.onSaveInstanceState(outState)
    }

    private val searching get() = search.visibility == View.VISIBLE

    private fun showSearch(show: Boolean) {
        location.visibility = if (show) View.GONE else View.VISIBLE
        search.visibility = if (show) View.VISIBLE else View.GONE
        searchButton.setImageResource(if (show) R.drawable.ic_close else R.drawable.ic_search)
        searchButton.contentDescription = if (show) "Закрыть поиск" else "Поиск"
        val keyboard = getSystemService(InputMethodManager::class.java)
        if (show) {
            search.requestFocus()
            keyboard.showSoftInput(search, 0)
        } else {
            keyboard.hideSoftInputFromWindow(search.windowToken, 0)
            search.setText("")
        }
    }

    private fun goUp() {
        when {
            searching -> showSearch(false)
            current != rootFolder -> navigate(current.parentFile ?: rootFolder)
            else -> finish()
        }
    }

    private fun navigate(folder: File) {
        if (!searching) positions[current] = list.firstVisiblePosition to (list.getChildAt(0)?.top ?: 0)
        else showSearch(false)
        current = folder
        render()
        val (index, offset) = positions[folder] ?: (0 to 0)
        list.setSelectionFromTop(index, offset)
    }

    private fun sortMenu() {
        PopupMenu(this, sortButton).apply {
            sortNames.forEachIndexed { index, text ->
                menu.add(0, index, index, text)
            }
            menu.setGroupCheckable(0, true, true)
            menu.getItem(order).isChecked = true
            setOnMenuItemClickListener {
                order = it.itemId
                sortButton.text = sortNames[order]
                prefs.edit().putInt("order", order).apply()
                positions.clear()
                render()
                list.setSelection(0)
                true
            }
            show()
        }
    }

    private fun render() {
        val root = tree
        val dir = if (current == rootFolder) root else
            root?.descendants()?.find { it.file == current && it.directory } ?: root
        if (dir != null) current = dir.file
        val query = search.text.toString().trim()
        val matches = if (query.isBlank()) dir?.children.orEmpty() else
            root?.descendants()?.filter { it.file.name.contains(query, ignoreCase = true) }?.toList().orEmpty()
        val sorted = when (order) {
            1 -> matches.sortedByDescending { it.bytes }
            2 -> matches.sortedByDescending { it.modified }
            else -> matches.sortedWith(compareByDescending<Entry> { it.directory }
                .thenBy { it.file.name.lowercase() })
        }
        up.visibility = if (current == rootFolder) View.GONE else View.VISIBLE
        location.setPadding(if (current == rootFolder) dp(16) else 0, 0, 0, 0)
        title.text = current.name
        summary.text = if (dir == null) "Папка на телефоне" else "Внутри · ${dir.children?.size}   /   ${dir.size(this)}"
        empty.text = when {
            !hasFolderAccess() -> "Открыть доступ к папке"
            loadingError != null -> loadingError
            root == null -> "Читаем папку…"
            query.isNotEmpty() -> "Ничего не найдено"
            else -> "Здесь пока нет файлов"
        }
        files.show(sorted, query.isNotEmpty(), rootFolder)
    }

    private fun open(entry: Entry) {
        if (entry.directory) navigate(entry.file)
        else try {
            openFile(entry.file)
        } catch (_: Exception) {
            toast("Не удалось открыть файл на телефоне")
        }
    }

    private fun actions(anchor: View, entry: Entry) {
        PopupMenu(this, anchor).apply {
            menu.add(0, 1, 0, "Открыть")
            menu.add(0, 2, 1, "Сведения")
            menu.add(0, 3, 2, "Удалить везде")
            setOnMenuItemClickListener {
                when (it.itemId) {
                    1 -> open(entry)
                    2 -> AlertDialog.Builder(this@FilesActivity)
                        .setTitle(if (entry.directory) "Папка" else "Файл")
                        .setMessage(entry.file.relativeTo(rootFolder.parentFile!!).path +
                            "\n\n${entry.size(this@FilesActivity)} · ${entry.bytes} байт")
                        .setPositiveButton("Закрыть", null).show()
                    3 -> confirmDelete(entry)
                }
                true
            }
            show()
        }
    }

    private fun confirmDelete(entry: Entry) {
        val name = entry.file.relativeTo(rootFolder).path
        val contents = if (entry.directory) " и всё содержимое" else ""
        val dialog = AlertDialog.Builder(this).setTitle("Удалить на всех устройствах?")
            .setMessage("«$name»$contents · ${entry.size(this)}\n\n" +
                "На телефоне данные удалятся без корзины. При синхронизации они удалятся и на Mac, и на других подключённых устройствах.")
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Удалить") { _, _ ->
                worker.execute {
                    val result = runCatching { entry.deleteLocal(rootFolder) }
                    runOnUiThread {
                        if (!isDestroyed) {
                            if (result.isSuccess && SyncService.state.running && SyncService.visible) {
                                startForegroundService(Intent(this, SyncService::class.java)
                                    .setAction(SyncService.RESCAN))
                            }
                            toast(result.exceptionOrNull()?.message ?: "Удалено. Изменения передадутся при синхронизации")
                            reload()
                        }
                    }
                }
            }.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(Color.rgb(185, 36, 42))
    }

    private fun reload() {
        if (busy) return
        if (!hasFolderAccess()) {
            tree = null
            render()
            return
        }
        busy = true
        worker.execute {
            val result = runCatching { readEntry(rootFolder, rootFolder) }
            runOnUiThread {
                busy = false
                if (isDestroyed) return@runOnUiThread
                val next = result.getOrNull()
                loadingError = result.exceptionOrNull()?.message
                if (next != tree || next == null) {
                    tree = next
                    render()
                }
            }
        }
    }

    private val rescan = object : Runnable {
        override fun run() {
            reload()
            list.postDelayed(this, if (SyncService.state.remaining > 0) 3000 else 10000)
        }
    }

    override fun onResume() {
        super.onResume()
        if (!::list.isInitialized) return
        if (readProfile().dir != rootFolder) {
            recreate()
            return
        }
        rescan.run()
    }

    override fun onPause() {
        if (::list.isInitialized) list.removeCallbacks(rescan)
        super.onPause()
    }

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }
}
