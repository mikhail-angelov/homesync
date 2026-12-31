package com.bconf.homesync

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Environment
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import java.io.File
import java.util.concurrent.Executors

fun Context.navigation(files: Boolean, switchPage: () -> Unit): View = column().apply {
    addView(View(context).apply { setBackgroundColor(Color.rgb(224, 232, 232)) }, -1, dp(1))
    val tabs = row()
    fun tab(name: String, icon: Int, active: Boolean, weight: Float) {
        val color = if (active) green else muted
        val button = row().apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            isSelected = active
            if (active) background = rounded(mint, 16)
            else setOnClickListener { switchPage() }
            addView(ImageView(context).apply {
                setImageResource(icon)
                setColorFilter(color)
            }, dp(20), dp(20))
            addView(label(name, 12, color, active).apply {
                setPadding(dp(6), 0, 0, 0)
            })
        }
        tabs.addView(button, LinearLayout.LayoutParams(0, -2, weight).apply {
            setMargins(dp(6), dp(4), dp(6), dp(4))
        })
    }
    tab("Синхронизация", R.drawable.ic_sync, !files, 1.25f)
    tab("Файлы", R.drawable.ic_folder, files, 1f)
    addView(tabs, -1, -2)
}

class SyncOverview(context: Context, private val dir: File, toggle: () -> Unit) : LinearLayout(context) {
    private val accent = Color.rgb(118, 236, 199)
    private val heading = context.label(size = 16, color = Color.WHITE, bold = true)
    private val info = context.label(size = 12, color = Color.rgb(222, 239, 238))
    private val percent = context.label(size = 14, color = accent, bold = true)
    private val progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal)
    private val fileCount = context.label("—", 15, ink, true)
    private val volume = context.label("—", 15, ink, true)
    private val available = context.label("—", 15, ink, true)
    private val control = context.row()
    private val icon = ImageView(context)
    private val action = context.label(size = 13, color = green, bold = true)
    private var last: SyncState? = null

    init {
        orientation = VERTICAL
        val hero = context.column().apply {
            background = context.rounded(Color.rgb(14, 58, 57), 20)
            setPadding(context.dp(14), context.dp(10), context.dp(14), context.dp(10))
        }
        val top = context.row()
        heading.setSingleLine(false)
        top.flex(heading)
        top.addView(percent)
        hero.addView(top, -1, -2)
        info.setSingleLine(false)
        info.setPadding(0, context.dp(2), 0, context.dp(4))
        hero.addView(info, -1, -2)
        progress.progressTintList = ColorStateList.valueOf(accent)
        progress.progressBackgroundTintList = ColorStateList.valueOf(Color.rgb(62, 101, 98))
        progress.indeterminateTintList = ColorStateList.valueOf(accent)
        hero.addView(progress, -1, context.dp(10))
        control.gravity = Gravity.CENTER
        control.background = context.rounded(mint, 13)
        control.setOnClickListener { toggle() }
        icon.setColorFilter(green)
        control.addView(icon, context.dp(20), context.dp(20))
        action.setPadding(context.dp(6), 0, 0, 0)
        control.addView(action)
        hero.addView(control, LayoutParams(-1, context.dp(48)).apply { topMargin = context.dp(6) })
        addView(hero, -1, -2)

        val stats = context.row()
        fun metric(name: String, value: TextView) {
            val item = context.column().apply {
                gravity = Gravity.CENTER
                addView(value)
                addView(context.label(name, 11, muted))
            }
            stats.flex(item)
        }
        metric("Файлов", fileCount)
        metric("Объём", volume)
        metric("Свободно", available)
        addView(stats, -1, context.dp(60))
    }

    private fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (SyncService.state.files != null || !context.hasFolderAccess()) return
        // A paused or freshly updated app may not have an index from the engine yet.
        val worker = Executors.newSingleThreadExecutor()
        worker.execute {
            val root = runCatching { readEntry(dir, dir) }.getOrNull() ?: return@execute
            val count = root.descendants().count { !it.directory }
            post {
                if (isAttachedToWindow && last?.files == null) {
                    fileCount.text = count.toString()
                    volume.text = size(root.bytes)
                }
            }
        }
        worker.shutdown()
    }

    fun render(state: SyncState) {
        val space = dir.usableSpace.takeIf { it > 0 } ?: Environment.getDataDirectory().usableSpace
        val free = if (space > 0) size(space) else "—"
        if (available.text != free) available.text = free
        if (state == last) return
        last = state
        val hasAccess = context.hasFolderAccess()
        heading.text = when {
            !hasAccess -> "Нет доступа к файлам"
            !state.running && state.detail.isEmpty() -> "На паузе"
            else -> state.title
        }
        info.text = when {
            !hasAccess -> "Разрешите доступ к памяти телефона"
            state.detail.isNotBlank() -> state.detail
            !state.running -> "Изменения не передаются"
            else -> "Двусторонняя синхронизация"
        }
        percent.text = state.percent?.let { "  $it%" }.orEmpty()
        progress.isIndeterminate = state.running && state.percent == null && state.remaining > 0
        progress.progress = state.percent ?: 0
        icon.setImageResource(if (state.running) R.drawable.ic_pause else R.drawable.ic_play)
        action.text = if (state.running) "Приостановить" else "Начать синхронизацию"
        control.contentDescription = action.text
        if (state.files != null) {
            fileCount.text = state.files.toString()
            volume.text = size(state.bytes)
        }
    }
}
