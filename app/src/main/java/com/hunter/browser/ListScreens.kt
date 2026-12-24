package com.hunter.browser

import android.app.DownloadManager
import android.content.Intent
import android.os.Bundle
import android.text.format.DateUtils
import android.text.format.Formatter
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** A screen with a back arrow, a title and the given content. */
fun AppCompatActivity.setScreen(titleId: Int, content: View): MaterialToolbar {
    val toolbar = MaterialToolbar(this).apply {
        setTitle(titleId)
        setNavigationIcon(R.drawable.ic_back)
        setNavigationIconTint(ContextCompat.getColor(context, R.color.icon))
        setNavigationOnClickListener { finish() }
    }
    setContentView(LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(toolbar)
        addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
    })
    return toolbar
}

/** Two-line list used by History and Downloads. */
abstract class ListScreen<T>(private val titleId: Int, private val emptyId: Int) :
    AppCompatActivity() {

    private val items = mutableListOf<T>()
    private lateinit var adapter: ArrayAdapter<T>
    protected lateinit var toolbar: MaterialToolbar

    abstract fun load(): List<T>
    abstract fun lines(item: T): Pair<String, String>
    abstract fun open(item: T)
    abstract fun remove(item: T)
    abstract val removeMessage: Int

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        adapter = object : ArrayAdapter<T>(
            this, android.R.layout.simple_list_item_2, android.R.id.text1, items
        ) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = convertView
                    ?: layoutInflater.inflate(android.R.layout.simple_list_item_2, parent, false)
                val (first, second) = lines(items[position])
                row.findViewById<TextView>(android.R.id.text1).apply {
                    text = first
                    maxLines = 1
                }
                row.findViewById<TextView>(android.R.id.text2).apply {
                    text = second
                    maxLines = 2
                }
                return row
            }
        }
        val list = ListView(this)
        val empty = TextView(this).apply {
            setText(emptyId)
            setPadding(48, 96, 48, 0)
            textAlignment = View.TEXT_ALIGNMENT_CENTER
        }
        val frame = android.widget.FrameLayout(this)
        frame.addView(list)
        frame.addView(empty)
        list.emptyView = empty
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ -> open(items[position]) }
        list.setOnItemLongClickListener { _, _, position, _ ->
            val item = items[position]
            MaterialAlertDialogBuilder(this)
                .setTitle(lines(item).first)
                .setMessage(removeMessage)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.delete) { _, _ ->
                    remove(item)
                    refresh()
                }
                .show()
            true
        }
        toolbar = setScreen(titleId, frame)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    protected fun refresh() {
        items.clear()
        items.addAll(load())
        adapter.notifyDataSetChanged()
    }
}

class HistoryActivity :
    ListScreen<HistoryStore.Entry>(R.string.history, R.string.history_empty) {

    private val store by lazy { HistoryStore(this) }
    override val removeMessage = R.string.remove_history

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        toolbar.menu.add(R.string.clear_history).setOnMenuItemClickListener {
            MaterialAlertDialogBuilder(this)
                .setMessage(R.string.clear_history_confirm)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.delete) { _, _ ->
                    store.clear()
                    refresh()
                }
                .show()
            true
        }
    }

    override fun load() = store.all()

    override fun lines(item: HistoryStore.Entry) = Pair(
        item.title.ifBlank { item.url },
        DateUtils.getRelativeTimeSpanString(item.time).toString() + " • " + item.url
    )

    /** Hands the address back to the browser. */
    override fun open(item: HistoryStore.Entry) {
        setResult(RESULT_OK, Intent().putExtra(EXTRA_URL, item.url))
        finish()
    }

    override fun remove(item: HistoryStore.Entry) = store.delete(item.id)

    companion object {
        const val EXTRA_URL = "url"
    }
}

class DownloadItem(val id: Long, val name: String, val status: Int, val size: Long)

/** Files downloaded by Hunter. */
class DownloadsActivity : ListScreen<DownloadItem>(R.string.downloads, R.string.downloads_empty) {

    private val manager by lazy { getSystemService(DOWNLOAD_SERVICE) as DownloadManager }
    override val removeMessage = R.string.remove_download

    override fun load(): List<DownloadItem> {
        val list = mutableListOf<DownloadItem>()
        manager.query(DownloadManager.Query())?.use { c ->
            val id = c.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)
            val title = c.getColumnIndexOrThrow(DownloadManager.COLUMN_TITLE)
            val status = c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)
            val size = c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
            while (c.moveToNext()) {
                list.add(
                    DownloadItem(
                        c.getLong(id), c.getString(title).orEmpty(),
                        c.getInt(status), c.getLong(size)
                    )
                )
            }
        }
        return list.sortedByDescending { it.id }
    }

    override fun lines(item: DownloadItem): Pair<String, String> {
        val state = getString(
            when (item.status) {
                DownloadManager.STATUS_SUCCESSFUL -> R.string.download_done
                DownloadManager.STATUS_FAILED -> R.string.download_failed
                else -> R.string.download_running
            }
        )
        val size = if (item.size > 0) " • " + Formatter.formatFileSize(this, item.size) else ""
        return Pair(item.name, state + size)
    }

    override fun open(item: DownloadItem) {
        val uri = manager.getUriForDownloadedFile(item.id)
        try {
            val view = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri!!, manager.getMimeTypeForDownloadedFile(item.id))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(view)
        } catch (e: Exception) {
            Toast.makeText(this, R.string.cannot_open_file, Toast.LENGTH_SHORT).show()
        }
    }

    override fun remove(item: DownloadItem) {
        manager.remove(item.id)
    }
}
