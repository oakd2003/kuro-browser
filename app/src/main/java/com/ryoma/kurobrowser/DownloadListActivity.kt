package com.ryoma.kurobrowser

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.ryoma.kurobrowser.data.AppDatabase
import com.ryoma.kurobrowser.data.DownloadEntity
import com.ryoma.kurobrowser.databinding.ActivityDownloadListBinding
import com.ryoma.kurobrowser.databinding.ItemDownloadBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DownloadListActivity : AppCompatActivity() {

    private lateinit var binding: ActivityDownloadListBinding
    private lateinit var adapter: DownloadAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDownloadListBinding.inflate(layoutInflater)
        setContentView(binding.root)
        Insets.pad(binding.root)
        binding.backButton.setOnClickListener { finish() }

        adapter = DownloadAdapter(
            onOpen = { item -> open(item) },
            onDelete = { item -> delete(item) }
        )
        binding.downloadList.layoutManager = LinearLayoutManager(this)
        binding.downloadList.adapter = adapter
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    private fun load() {
        lifecycleScope.launch {
            val entities = withContext(Dispatchers.IO) {
                AppDatabase.get(this@DownloadListActivity).downloadDao().observe()
            }
            entities.collect { list ->
                val items = withContext(Dispatchers.IO) {
                    list.map { resolve(it) }
                }
                binding.downloadList.visibility =
                    if (items.isEmpty()) View.GONE else View.VISIBLE
                binding.emptyView.visibility =
                    if (items.isEmpty()) View.VISIBLE else View.GONE
                adapter.submit(items)
            }
        }
    }

    private fun resolve(entity: DownloadEntity): DownloadItem {
        val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        return try {
            dm.query(DownloadManager.Query().setFilterById(entity.id)).use { cursor ->
                if (cursor.moveToFirst()) {
                    val status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                    val localUri = cursor.getString(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI))
                    val mediaType = cursor.getString(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_MEDIA_TYPE))
                    val title = cursor.getString(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TITLE))
                    DownloadItem(
                        id = entity.id,
                        title = title ?: entity.title ?: "download",
                        status = status,
                        localUri = localUri,
                        mediaType = mediaType
                    )
                } else {
                    DownloadItem(entity.id, entity.title ?: "download", DownloadManager.STATUS_FAILED, null, null)
                }
            }
        } catch (e: Exception) {
            DownloadItem(entity.id, entity.title ?: "download", DownloadManager.STATUS_FAILED, null, null)
        }
    }

    private fun open(item: DownloadItem) {
        val uri = item.localUri
        if (uri == null || item.status != DownloadManager.STATUS_SUCCESSFUL) {
            toast(getString(R.string.download_not_ready))
            return
        }
        try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.parse(uri), item.mediaType ?: "*/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(intent)
        } catch (e: Exception) {
            toast(getString(R.string.cannot_open))
        }
    }

    private fun delete(item: DownloadItem) {
        val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        dm.remove(item.id)
        lifecycleScope.launch {
            AppDatabase.get(this@DownloadListActivity).downloadDao().delete(item.id)
        }
        toast(getString(R.string.deleted))
    }

    private fun toast(msg: String) {
        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show()
    }
}

data class DownloadItem(
    val id: Long,
    val title: String,
    val status: Int,
    val localUri: String?,
    val mediaType: String?
)

class DownloadAdapter(
    private val onOpen: (DownloadItem) -> Unit,
    private val onDelete: (DownloadItem) -> Unit
) : RecyclerView.Adapter<DownloadAdapter.VH>() {

    private var items: List<DownloadItem> = emptyList()

    fun submit(list: List<DownloadItem>) {
        items = list
        notifyDataSetChanged()
    }

    class VH(val binding: ItemDownloadBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemDownloadBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.binding.itemTitle.text = item.title
        holder.binding.itemStatus.text = statusLabel(item.status)
        holder.itemView.setOnClickListener { onOpen(item) }
        holder.itemView.setOnLongClickListener {
            onDelete(item)
            true
        }
    }

    override fun getItemCount(): Int = items.size

    private fun statusLabel(status: Int): String = when (status) {
        DownloadManager.STATUS_SUCCESSFUL -> "完了"
        DownloadManager.STATUS_FAILED -> "失敗"
        DownloadManager.STATUS_PENDING -> "待機中"
        DownloadManager.STATUS_RUNNING -> "進行中"
        DownloadManager.STATUS_PAUSED -> "一時停止"
        else -> "不明"
    }
}
