package com.bconf.homesync

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

val ink = Color.rgb(19, 41, 52)
val muted = Color.rgb(83, 102, 112)
val green = Color.rgb(0, 100, 82)
val mint = Color.rgb(225, 245, 237)
fun Context.dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()
fun Context.rounded(color: Int, radius: Int) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = dp(radius).toFloat()
}

fun Context.row() = LinearLayout(this).also { it.gravity = Gravity.CENTER_VERTICAL }
fun Context.column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

fun Context.label(value: String = "", size: Int = 15, color: Int = ink, bold: Boolean = false) =
    TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        setSingleLine()
        ellipsize = TextUtils.TruncateAt.MIDDLE
    }

fun LinearLayout.flex(child: View) {
    addView(child, LinearLayout.LayoutParams(0, -2, 1f))
}

fun LinearLayout.icon(image: Int, description: String, click: (View) -> Unit) =
    ImageButton(context).also {
        it.setImageResource(image)
        it.contentDescription = description
        it.tooltipText = description
        it.setBackgroundResource(android.R.drawable.list_selector_background)
        it.setOnClickListener(click)
        addView(it, context.dp(48), context.dp(48))
    }

class FileRows(private val onMenu: (View, Entry) -> Unit) : BaseAdapter() {
    private val date = SimpleDateFormat("d MMM yyyy", Locale.forLanguageTag("ru"))
    private var entries = emptyList<Entry>()
    private var searching = false
    private lateinit var root: File

    fun show(rows: List<Entry>, showPaths: Boolean, folder: File) {
        root = folder
        if (entries == rows && searching == showPaths) return
        entries = rows
        searching = showPaths
        notifyDataSetChanged()
    }

    override fun getCount() = entries.size
    override fun getItem(position: Int) = entries[position]
    override fun getItemId(position: Int) = position.toLong()

    private inner class Item(context: Context) : LinearLayout(context) {
        val image = ImageView(context)
        val name = context.label(size = 15, bold = true)
        val info = context.label(size = 12, color = muted)
        val size = context.label(size = 13, color = muted)
        lateinit var entry: Entry

        init {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = context.dp(62)
            setPadding(context.dp(15), 0, context.dp(2), 0)
            image.setPadding(context.dp(6), context.dp(6), context.dp(6), context.dp(6))
            addView(image, context.dp(36), context.dp(36))
            flex(context.column().apply {
                setPadding(context.dp(11), context.dp(6), context.dp(6), context.dp(6))
                addView(name)
                addView(info)
            })
            addView(size)
            icon(R.drawable.ic_more, "Действия") { onMenu(it, entry) }.isFocusable = false
        }

        fun bind(item: Entry) {
            entry = item
            image.setImageResource(if (item.directory) R.drawable.ic_folder else R.drawable.ic_file)
            image.setColorFilter(if (item.directory) green else Color.rgb(58, 93, 150))
            image.background = context.rounded(if (item.directory) mint else Color.rgb(231, 240, 253), 10)
            name.text = item.file.name
            info.text = when {
                searching -> item.file.parentFile?.relativeTo(root.parentFile!!)?.path
                item.directory -> "Внутри · ${item.children.orEmpty().size}"
                else -> date.format(Date(item.modified))
            }
            size.text = item.size(context)
        }
    }

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
        (convertView as? Item ?: Item(parent.context)).apply { bind(getItem(position)) }
}
