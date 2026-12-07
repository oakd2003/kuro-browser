package com.ryoma.kurobrowser

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.ryoma.kurobrowser.data.AppDatabase
import com.ryoma.kurobrowser.data.DownloadEntity
import com.ryoma.kurobrowser.databinding.ActivityDownloadListBinding
import com.ryoma.kurobrowser.databinding.ItemDownloadBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DownloadListActivity : AppCompatActivity() {

    private lateinit var binding: ActivityDownloadListBinding
    private lateinit var adapter: DownloadAdapter
    private var entities: List<DownloadEntity> = emptyList()
    private var ticker: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDownloadListBinding.inflate(layoutInflater)
        setContentView(binding.root)
        Insets.pad(binding.root)
        binding.backButton.setOnClickListener { finish() }

        BarKit.setup(
            this,
            binding.bar,
            getString(R.string.menu_downloads),
            listOf(
                BAR_HISTORY to R.string.menu_history,
                BAR_SETTINGS to R.string.menu_settings
            )
        ) { id ->
            when (id) {
                BAR_HISTORY -> startActivity(Intent(this, StartActivity::class.java))
                BAR_SETTINGS -> startActivity(Intent(this, SettingsActivity::class.java))
            }
        }
        lifecycleScope.launch { DirectDownloader.sweepStale(applicationContext) }

        binding.clearAllButton.setOnClickListener { askClearAll() }

        adapter = DownloadAdapter(
            onOpen = { item -> open(item) },
            onDelete = { item -> delete(item) },
            onStop = { item -> stop(item) }
        )
        binding.downloadList.layoutManager = LinearLayoutManager(this)
        binding.downloadList.adapter = adapter
    }

    override fun onResume() {
        super.onResume()
        load()
        startTicker()
    }

    override fun onPause() {
        ticker?.cancel()
        ticker = null
        super.onPause()
    }

    private fun load() {
        lifecycleScope.launch {
            AppDatabase.get(this@DownloadListActivity).downloadDao().observe()
                .collect { list ->
                    entities = list
                    render()
                }
        }
    }

    /** 進行中のものがあれば1秒ごとに描き直す。 */
    private fun startTicker() {
        ticker?.cancel()
        ticker = lifecycleScope.launch {
            while (isActive) {
                if (entities.isNotEmpty() && adapter.hasActive()) render()
                delay(1000)
            }
        }
    }

    private suspend fun render() {
        val list = entities
        val items = withContext(Dispatchers.IO) {
            val byId = Downloader.statuses(this@DownloadListActivity, list.map { it.id })
                .associateBy { it.id }
            list.map { entity -> toItem(entity, byId[entity.id]) }
        }
        binding.downloadList.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
        binding.emptyView.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        binding.clearAllButton.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
        adapter.submit(items)
    }

    private fun toItem(entity: DownloadEntity, s: Downloader.DlStatus?): DownloadItem {
        if (entity.id < 0) {
            val st = DirectDownloader.statusOf(entity.id) ?: when (entity.state) {
                1 -> Downloader.DlStatus(
                    entity.id, entity.title, Downloader.SUCCESSFUL, entity.total, entity.total, 0
                )
                2 -> Downloader.DlStatus(
                    entity.id, entity.title, Downloader.FAILED, entity.soFar, entity.total, 0, entity.error
                )
                else -> Downloader.DlStatus(
                    entity.id, entity.title, Downloader.FAILED, entity.soFar, entity.total, 0, getString(R.string.dl_interrupted)
                )
            }
            return DownloadItem(
                id = entity.id,
                title = st.title ?: entity.title ?: "download",
                status = st.status,
                soFar = st.soFar,
                total = st.total,
                reason = st.reason,
                localUri = entity.localUri,
                mediaType = DirectDownloader.guessMime(st.title ?: entity.title ?: ""),
                url = entity.url,
                message = st.message
            )
        }
        if (s == null) {
            return DownloadItem(entity.id, entity.title ?: "download", DownloadManager.STATUS_FAILED,
                0, 0, DownloadManager.ERROR_UNKNOWN, null, null, entity.url)
        }
        return DownloadItem(
            id = s.id,
            title = s.title ?: entity.title ?: "download",
            status = s.status,
            soFar = s.soFar,
            total = s.total,
            reason = s.reason,
            localUri = localUriOf(s.id),
            mediaType = mediaTypeOf(s.id),
            url = entity.url,
            message = s.message
        )
    }

    private fun localUriOf(id: Long): String? = column(id, DownloadManager.COLUMN_LOCAL_URI)
    private fun mediaTypeOf(id: Long): String? = column(id, DownloadManager.COLUMN_MEDIA_TYPE)

    private fun column(id: Long, name: String): String? = try {
        val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        dm.query(DownloadManager.Query().setFilterById(id)).use { c ->
            if (c.moveToFirst()) c.getString(c.getColumnIndexOrThrow(name)) else null
        }
    } catch (e: Exception) {
        null
    }

    private fun open(item: DownloadItem) {
        val uri = item.localUri
        if (uri == null || item.status != DownloadManager.STATUS_SUCCESSFUL) {
            askRetry(item)
            return
        }
        val type = item.mediaType ?: "*/*"
        if (type == APK_MIME && !packageManager.canRequestPackageInstalls()) {
            androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle(R.string.install_blocked_title)
                .setMessage(R.string.install_blocked_body)
                .setPositiveButton(R.string.install_blocked_settings) { _, _ ->
                    runCatching {
                        startActivity(
                            Intent(
                                android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:$packageName")
                            )
                        )
                    }
                }
                .setNegativeButton(R.string.dl_cancel, null)
                .show()
            return
        }
        try {
            val parsed = Uri.parse(uri)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(parsed, type)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                clipData = android.content.ClipData.newRawUri("", parsed)
            }
            startActivity(intent)
        } catch (e: Exception) {
            toast(getString(R.string.cannot_open))
        }
    }

    private fun askRetry(item: DownloadItem) {
        val url = item.url
        if (url.isNullOrBlank()) {
            toast(getString(R.string.download_not_ready))
            return
        }
        val resumable = resumeEntity(item) != null
        val body = if (resumable) {
            getString(
                R.string.dl_resume_body,
                Formatter.formatShortFileSize(this, item.soFar),
                if (item.total > 0) Formatter.formatShortFileSize(this, item.total) else getString(R.string.dl_size_unknown)
            ) + "\n" + url
        } else url
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(item.title)
            .setMessage(body)
            .setPositiveButton(if (resumable) R.string.dl_resume_continue else R.string.retry_download) { _, _ -> retry(item) }
            .setNeutralButton(R.string.dl_remove) { _, _ -> delete(item) }
            .setNegativeButton(R.string.dl_cancel, null)
            .show()
    }

    /** 続きから受けられる行（書きかけの場所と量が残っておる失敗の行）を引く。 */
    private fun resumeEntity(item: DownloadItem): DownloadEntity? {
        if (item.id >= 0) return null
        val e = entities.firstOrNull { it.id == item.id } ?: return null
        if (e.state == 1) return null
        if (e.localUri.isNullOrBlank() || e.soFar <= 0) return null
        return e
    }

    private fun retry(item: DownloadItem) {
        val url = item.url ?: return
        val resumable = resumeEntity(item) != null
        lifecycleScope.launch {
            val started = withContext(Dispatchers.IO) {
                val e = resumeEntity(item)
                if (e != null) {
                    DirectDownloader.resume(this@DownloadListActivity, e) != null
                } else {
                    DirectDownloader.start(
                        this@DownloadListActivity, url,
                        android.webkit.WebSettings.getDefaultUserAgent(this@DownloadListActivity),
                        item.title,
                        Settings.get(this@DownloadListActivity).subdir(),
                        item.mediaType, null
                    )
                    true
                }
            }
            if (!started) toast(getString(R.string.download_failed))
            else if (resumable) toast(getString(R.string.dl_resumed_fmt, item.title))
            else toast(getString(R.string.download_started_fmt, item.title))
            render()
        }
    }

    private fun delete(item: DownloadItem) {
        if (isActive(item.status)) stopQuietly(item)
        val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        if (item.id > 0) dm.remove(item.id)
        val e = entities.firstOrNull { it.id == item.id }
        lifecycleScope.launch {
            AppDatabase.get(this@DownloadListActivity).downloadDao().delete(item.id)
            // 書きかけを残したままにすると、Downloads の下に伏せたファイルが居座る。
            if (e != null && e.state != 1 && !e.localUri.isNullOrBlank()) {
                withContext(Dispatchers.IO) { DirectDownloader.discard(applicationContext, e.localUri) }
            }
        }
        toast(getString(R.string.deleted))
    }

    /** 落とし途中の物を止める。 */
    private fun stop(item: DownloadItem) {
        stopQuietly(item)
        lifecycleScope.launch { render() }
    }

    private fun stopQuietly(item: DownloadItem) {
        if (!isActive(item.status)) return
        if (item.id < 0) {
            DirectDownloader.requestCancel(item.id)
        } else {
            (getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).remove(item.id)
        }
    }

    private fun askClearAll() {
        val count = entities.size
        if (count == 0) return
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(R.string.dl_clear_title)
            .setMessage(getString(R.string.dl_clear_body, count))
            .setPositiveButton(R.string.dl_clear_confirm) { _, _ -> clearAll() }
            .setNegativeButton(R.string.dl_cancel, null)
            .show()
    }

    private fun clearAll() {
        val list = entities
        val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        list.forEach { e ->
            if (e.id < 0) {
                DirectDownloader.requestCancel(e.id)
            } else {
                runCatching { dm.remove(e.id) }
            }
        }
        lifecycleScope.launch {
            AppDatabase.get(this@DownloadListActivity).downloadDao().deleteAll()
            withContext(Dispatchers.IO) {
                list.filter { it.id < 0 && it.state != 1 && !it.localUri.isNullOrBlank() }
                    .forEach { DirectDownloader.discard(applicationContext, it.localUri) }
            }
            toast(getString(R.string.dl_clear_done))
        }
    }

    private fun isActive(status: Int): Boolean = when (status) {
        DownloadManager.STATUS_PENDING, DownloadManager.STATUS_RUNNING, DownloadManager.STATUS_PAUSED -> true
        else -> false
    }

    companion object {
        private const val BAR_HISTORY = 1
        private const val BAR_SETTINGS = 2

        private const val APK_MIME = "application/vnd.android.package-archive"
    }

    private fun toast(msg: String) {
        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show()
    }
}

data class DownloadItem(
    val id: Long,
    val title: String,
    val status: Int,
    val soFar: Long,
    val total: Long,
    val reason: Int,
    val localUri: String?,
    val mediaType: String?,
    val url: String? = null,
    val message: String? = null
)

class DownloadAdapter(
    private val onOpen: (DownloadItem) -> Unit,
    private val onDelete: (DownloadItem) -> Unit,
    private val onStop: (DownloadItem) -> Unit
) : RecyclerView.Adapter<DownloadAdapter.VH>() {

    private var items: List<DownloadItem> = emptyList()

    fun submit(list: List<DownloadItem>) {
        items = list
        notifyDataSetChanged()
    }

    fun hasActive(): Boolean = items.any { isActive(it.status) }

    class VH(val binding: ItemDownloadBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemDownloadBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        val ctx = holder.itemView.context
        val b = holder.binding
        b.itemTitle.text = item.title

        val pct = percent(item)
        if (item.status == DownloadManager.STATUS_RUNNING || item.status == DownloadManager.STATUS_PENDING) {
            b.itemBar.visibility = View.VISIBLE
            b.itemBar.progress = if (pct >= 0) pct else 0
        } else if (item.status == DownloadManager.STATUS_PAUSED) {
            b.itemBar.visibility = View.VISIBLE
            b.itemBar.progress = if (pct >= 0) pct else 0
        } else {
            b.itemBar.visibility = View.GONE
        }

        b.itemStatus.text = statusLine(ctx, item, pct)
        holder.itemView.setOnClickListener { onOpen(item) }
        holder.itemView.setOnLongClickListener {
            onDelete(item)
            true
        }
        b.itemStop.visibility = if (isActive(item.status)) View.VISIBLE else View.GONE
        b.itemStop.setOnClickListener { onStop(item) }
        b.itemClose.setOnClickListener { onDelete(item) }
    }

    override fun getItemCount(): Int = items.size

    private fun statusLine(ctx: Context, item: DownloadItem, pct: Int): String {
        val soFar = Formatter.formatShortFileSize(ctx, item.soFar)
        val total = if (item.total > 0) Formatter.formatShortFileSize(ctx, item.total)
        else ctx.getString(R.string.dl_size_unknown)
        val host = item.url?.let { runCatching { Uri.parse(it).host + ":" + Uri.parse(it).port }.getOrNull() }
            ?.takeIf { !it.startsWith("null") }
        val suffix = if (host != null) "　·　$host" else ""
        if (item.message != null) {
            val partial = if (item.soFar > 0 && item.total > 0) "　·　${ctx.getString(R.string.dl_partial_fmt, soFar, total)}" else ""
            return item.message + partial + suffix
        }
        return when (item.status) {
            DownloadManager.STATUS_RUNNING ->
                if (pct >= 0) "$pct%  ·  $soFar / $total"
                else ctx.getString(R.string.dl_status_receiving, soFar, total)
            DownloadManager.STATUS_PENDING -> ctx.getString(R.string.dl_status_pending, soFar, total)
            DownloadManager.STATUS_PAUSED ->
                ctx.getString(R.string.dl_status_paused, pauseLabel(ctx, item.reason), soFar, total)
            DownloadManager.STATUS_FAILED ->
                ctx.getString(R.string.dl_status_failed, reasonLabel(ctx, item.reason))
            DownloadManager.STATUS_SUCCESSFUL -> ctx.getString(R.string.dl_status_done, total)
            else -> ctx.getString(R.string.dl_status_unknown)
        } + suffix
    }

    private fun pauseLabel(ctx: Context, reason: Int): String = when (reason) {
        DownloadManager.PAUSED_WAITING_FOR_NETWORK -> ctx.getString(R.string.dl_pause_network)
        DownloadManager.PAUSED_WAITING_TO_RETRY -> ctx.getString(R.string.dl_pause_retry)
        DownloadManager.PAUSED_QUEUED_FOR_WIFI -> ctx.getString(R.string.dl_pause_wifi)
        else -> ctx.getString(R.string.dl_pause_unknown)
    }

    private fun reasonLabel(ctx: Context, reason: Int): String = when (reason) {
        DownloadManager.ERROR_CANNOT_RESUME -> ctx.getString(R.string.dl_err_resume)
        DownloadManager.ERROR_DEVICE_NOT_FOUND -> ctx.getString(R.string.dl_err_device)
        DownloadManager.ERROR_FILE_ALREADY_EXISTS -> ctx.getString(R.string.dl_err_exists)
        DownloadManager.ERROR_FILE_ERROR -> ctx.getString(R.string.dl_err_file)
        DownloadManager.ERROR_HTTP_DATA_ERROR -> ctx.getString(R.string.dl_err_http_data)
        DownloadManager.ERROR_INSUFFICIENT_SPACE -> ctx.getString(R.string.dl_err_space)
        DownloadManager.ERROR_TOO_MANY_REDIRECTS -> ctx.getString(R.string.dl_err_redirect)
        DownloadManager.ERROR_UNHANDLED_HTTP_CODE -> ctx.getString(R.string.dl_err_unhandled)
        DownloadManager.ERROR_UNKNOWN -> ctx.getString(R.string.dl_err_unknown)
        else -> if (reason in 100..599) ctx.getString(R.string.dl_err_http, reason)
        else ctx.getString(R.string.dl_err_number, reason)
    }

    private fun percent(item: DownloadItem): Int {
        if (item.total <= 0) return if (item.status == DownloadManager.STATUS_SUCCESSFUL) 100 else -1
        return ((item.soFar * 100) / item.total).toInt().coerceIn(0, 100)
    }

    private fun isActive(status: Int): Boolean = when (status) {
        DownloadManager.STATUS_PENDING, DownloadManager.STATUS_RUNNING, DownloadManager.STATUS_PAUSED -> true
        else -> false
    }
}
