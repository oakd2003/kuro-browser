package com.ryoma.kurobrowser

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.text.format.Formatter
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch

/**
 * 落とし物を預かる前面の service。頁（Activity）を畳んでも、ここが生きておる限り続く。
 * 進行は通知の帯に出す。
 */
class DownloadService : Service() {

    data class Request(
        val id: Long,
        val url: String,
        val userAgent: String?,
        val name: String,
        val subdir: String,
        val mimeType: String?,
        val referer: String?,
        /** 途中まで書いた物の続きを受ける時の、書きかけの場所と量。 */
        val resumeUri: String? = null,
        val resumeOffset: Long = 0L,
        val resumeTotal: Long = -1L
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = HashMap<Long, Job>()
    private val requests = LinkedHashMap<Long, Request>()
    private val lastNotified = HashMap<Long, Long>()
    private val lastPercent = HashMap<Long, Int>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        ensureChannel()
        scope.launch { DirectDownloader.sweepStale(applicationContext) }
    }

    override fun onDestroy() {
        instance = null
        scope.cancel()
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                val id = intent.getLongExtra(EXTRA_ID, 0L)
                DirectDownloader.requestCancel(id)
                return START_NOT_STICKY
            }
        }
        val req = intent?.let { read(it) }
        if (req == null) {
            if (jobs.isEmpty()) stopSelf()
            return START_NOT_STICKY
        }
        requests[req.id] = req
        // 5 秒の門を先に越える——中身は「準備中」で出す。
        ServiceCompat.startForeground(
            this, FOREGROUND_ID, buildProgress(req, -1, 0, -1),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        )
        if (jobs[req.id]?.isActive == true) return START_NOT_STICKY

        jobs[req.id] = scope.launch {
            try {
                DirectDownloader.run(this@DownloadService, req) { s -> onTick(req, s) }
            } finally {
                jobs.remove(req.id)
                requests.remove(req.id)
                lastNotified.remove(req.id)
                lastPercent.remove(req.id)
                if (jobs.isEmpty()) {
                    ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                } else {
                    val next = requests.values.lastOrNull()
                    if (next != null) {
                        getSystemService(NotificationManager::class.java)
                            .notify(FOREGROUND_ID, buildProgress(next, -1, 0, -1))
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun onTick(req: Request, s: Downloader.DlStatus) {
        when (s.status) {
            Downloader.SUCCESSFUL -> {
                postResult(req, true, null, s.uri)
            }
            Downloader.FAILED -> {
                postResult(req, false, s.message, null)
            }
            else -> {
                val now = System.currentTimeMillis()
                val last = lastNotified[req.id] ?: 0L
                val pct = Downloader.percent(s)
                val changed = pct != (lastPercent[req.id] ?: -2)
                if (now - last > 500 || changed) {
                    lastNotified[req.id] = now
                    lastPercent[req.id] = pct
                    getSystemService(NotificationManager::class.java)
                        .notify(FOREGROUND_ID, buildProgress(req, pct, s.soFar, s.total))
                }
            }
        }
    }

    private fun buildProgress(req: Request, pct: Int, soFar: Long, total: Long): Notification {
        val extra = if (jobs.size > 1) "　" + getString(R.string.dl_notif_multi, jobs.size - 1) else ""
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(req.name)
            .setContentIntent(listIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, getString(R.string.dl_notif_cancel), cancelIntent(req.id))

        if (pct >= 0) {
            val so = Formatter.formatShortFileSize(this, soFar)
            val tot = if (total > 0) Formatter.formatShortFileSize(this, total)
            else getString(R.string.dl_size_unknown)
            b.setProgress(100, pct, false)
            b.setContentText(getString(R.string.dl_notif_progress, pct, so, tot) + extra)
        } else {
            b.setProgress(0, 0, true)
            b.setContentText(getString(R.string.dl_notif_wait) + extra)
        }
        return b.build()
    }

    private fun postResult(req: Request, ok: Boolean, msg: String?, uri: String?) {
        val nm = getSystemService(NotificationManager::class.java)
        // 設定「通知をタップしたとき」が「ファイルを開く」なら、完了の知らせは保存先へ飛ばす。
        val openFile = ok && !uri.isNullOrBlank() && notifyOpensFile()
        val body = when {
            !ok -> getString(R.string.dl_notif_fail_body, msg ?: "")
            openFile -> getString(R.string.dl_notif_done_open)
            else -> getString(R.string.dl_notif_done_body)
        }
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(
                if (ok) android.R.drawable.stat_sys_download_done
                else android.R.drawable.stat_notify_error
            )
            .setContentTitle(req.name)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(
                if (openFile) openFileIntent(uri!!, req.mimeType ?: "*/*", req.id)
                else listIntent()
            )
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
        if (openFile) b.addAction(0, getString(R.string.dl_notif_open_list), listIntent())
        nm.notify(resultId(req.id), b.build())
    }

    private fun notifyOpensFile(): Boolean =
        runCatching { runBlocking { Settings.get(applicationContext).notifyOpenFile() } }.getOrDefault(false)

    private fun openFileIntent(uri: String, mime: String, id: Long): PendingIntent {
        val i = Intent(this, OpenFileActivity::class.java).apply {
            putExtra(OpenFileActivity.EXTRA_URI, uri)
            putExtra(OpenFileActivity.EXTRA_TYPE, mime)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        return PendingIntent.getActivity(
            this, (id.hashCode() xor 0x5F5F), i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun listIntent(): PendingIntent {
        val i = Intent(this, DownloadListActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        return PendingIntent.getActivity(
            this, 0, i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun cancelIntent(id: Long): PendingIntent {
        val i = Intent(this, DownloadService::class.java).apply {
            action = ACTION_CANCEL
            putExtra(EXTRA_ID, id)
        }
        return PendingIntent.getService(
            this, (id.hashCode()), i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = getSystemService(NotificationManager::class.java)
        val existing = nm.getNotificationChannel(CHANNEL)
        if (existing != null) return
        val ch = NotificationChannel(
            CHANNEL, getString(R.string.dl_notif_channel), NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = getString(R.string.dl_notif_channel_desc)
            setShowBadge(false)
            enableVibration(false)
        }
        nm.createNotificationChannel(ch)
    }

    private fun read(intent: Intent): Request? {
        val id = intent.getLongExtra(EXTRA_ID, 0L)
        val url = intent.getStringExtra(EXTRA_URL) ?: return null
        val name = intent.getStringExtra(EXTRA_NAME) ?: return null
        return Request(
            id = id,
            url = url,
            userAgent = intent.getStringExtra(EXTRA_UA),
            name = name,
            subdir = intent.getStringExtra(EXTRA_SUBDIR) ?: "",
            mimeType = intent.getStringExtra(EXTRA_MIME),
            referer = intent.getStringExtra(EXTRA_REFERER),
            resumeUri = intent.getStringExtra(EXTRA_RESUME_URI),
            resumeOffset = intent.getLongExtra(EXTRA_RESUME_OFFSET, 0L),
            resumeTotal = intent.getLongExtra(EXTRA_RESUME_TOTAL, -1L)
        )
    }

    companion object {
        const val ACTION_START = "com.ryoma.kurobrowser.action.DOWNLOAD"
        const val ACTION_CANCEL = "com.ryoma.kurobrowser.action.CANCEL"
        const val CHANNEL = "downloads_v2"
        private const val FOREGROUND_ID = 1001

        private const val EXTRA_ID = "id"
        private const val EXTRA_URL = "url"
        private const val EXTRA_UA = "ua"
        private const val EXTRA_NAME = "name"
        private const val EXTRA_SUBDIR = "subdir"
        private const val EXTRA_MIME = "mime"
        private const val EXTRA_REFERER = "referer"
        private const val EXTRA_RESUME_URI = "resume_uri"
        private const val EXTRA_RESUME_OFFSET = "resume_offset"
        private const val EXTRA_RESUME_TOTAL = "resume_total"

        @Volatile
        private var instance: DownloadService? = null

        fun enqueue(context: Context, req: Request) {
            val i = Intent(context, DownloadService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_ID, req.id)
                putExtra(EXTRA_URL, req.url)
                putExtra(EXTRA_UA, req.userAgent)
                putExtra(EXTRA_NAME, req.name)
                putExtra(EXTRA_SUBDIR, req.subdir)
                putExtra(EXTRA_MIME, req.mimeType)
                putExtra(EXTRA_REFERER, req.referer)
                putExtra(EXTRA_RESUME_URI, req.resumeUri)
                putExtra(EXTRA_RESUME_OFFSET, req.resumeOffset)
                putExtra(EXTRA_RESUME_TOTAL, req.resumeTotal)
            }
            ContextCompat.startForegroundService(context, i)
        }

        private fun resultId(id: Long): Int = 2000 + (id.hashCode() and 0x7fffffff) % 100000
    }
}
