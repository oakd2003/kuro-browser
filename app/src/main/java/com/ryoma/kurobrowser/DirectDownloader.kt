package com.ryoma.kurobrowser

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.webkit.CookieManager
import com.ryoma.kurobrowser.data.AppDatabase
import com.ryoma.kurobrowser.data.DownloadEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * 自前の落とし手。DownloadManager を通さず、このアプリの HTTP で受けて
 * MediaStore の Download/ へ書く。OEM や系統の器の気まぐれに巻き込まれぬ。
 *
 * 実際に落とすのは [DownloadService]（前面の service）じゃ——頁を畳んでも続く。
 * ここは受付・状態の置き場・転送の本体を持つ。
 *
 * 途中で切れた物は**書きかけを MediaStore に伏せたまま残し**（IS_PENDING=1・
 * 他のアプリからは見えぬ）、次に [resume] で `Range` を添えて続きから受ける。
 */
object DirectDownloader {

    private val _states = MutableStateFlow<Map<Long, Downloader.DlStatus>>(emptyMap())
    val states: StateFlow<Map<Long, Downloader.DlStatus>> = _states

    fun statusOf(id: Long): Downloader.DlStatus? = _states.value[id]

    /** 進行中の接続。取り消す時に閉じる。 */
    internal val conns = ConcurrentHashMap<Long, HttpURLConnection>()
    internal val cancelled = ConcurrentHashMap<Long, Boolean>()

    /** 保存先と名前を決めて service へ渡す。返すのは自家の id（負値）。 */
    fun start(
        context: Context,
        url: String,
        userAgent: String?,
        name: String,
        subdir: String,
        mimeType: String?,
        referer: String?
    ): Long {
        val app = context.applicationContext
        var id = -(System.currentTimeMillis() % 1_000_000_000_000L) - 1
        while (_states.value.containsKey(id)) id -= 1
        val fileName = uniqueName(app, subdir, name)
        publish(id, Downloader.DlStatus(id, fileName, Downloader.RUNNING, 0, -1, 0))

        val req = DownloadService.Request(
            id = id,
            url = url,
            userAgent = userAgent,
            name = fileName,
            subdir = subdir,
            mimeType = mimeType ?: guessMime(fileName),
            referer = referer
        )
        DownloadService.enqueue(app, req)
        return id
    }

    /**
     * 途中で切れた物の続きを受ける。行が持つ書きかけの場所（[DownloadEntity.localUri]）と
     * そこまで書いた量（[DownloadEntity.soFar]）を使い、`Range: bytes=<soFar>-` を添える。
     * 続けられる行が無ければ null。
     */
    fun resume(context: Context, entity: DownloadEntity): Long? {
        val uri = entity.localUri ?: return null
        val url = entity.url ?: return null
        if (entity.soFar <= 0) return null
        val app = context.applicationContext
        val id = entity.id
        val title = entity.title ?: "download"
        publish(id, Downloader.DlStatus(id, title, Downloader.RUNNING, entity.soFar, entity.total, 0))
        val req = DownloadService.Request(
            id = id,
            url = url,
            userAgent = runCatching {
                android.webkit.WebSettings.getDefaultUserAgent(app)
            }.getOrNull(),
            name = title,
            subdir = "",
            mimeType = guessMime(title),
            referer = null,
            resumeUri = uri,
            resumeOffset = entity.soFar,
            resumeTotal = entity.total
        )
        DownloadService.enqueue(app, req)
        return id
    }

    /** 前の process が落ちて残った「進行中」の行を、中断として閉じる（書きかけは残す）。 */
    suspend fun sweepStale(app: Context) {
        val dao = AppDatabase.get(app).downloadDao()
        runCatching {
            dao.pendingOwn().forEach { e ->
                if (statusOf(e.id) == null) {
                    dao.updateState(
                        e.id, e.soFar, e.total, 2,
                        app.getString(R.string.dl_interrupted), e.localUri
                    )
                }
            }
        }
    }

    /** 書きかけの控えを捨てる（行を消す時に呼ぶ。出来上がった物には触らぬ）。 */
    fun discard(app: Context, uri: String?) {
        if (uri.isNullOrBlank()) return
        runCatching { app.contentResolver.delete(Uri.parse(uri), null, null) }
    }

    internal fun requestCancel(id: Long) {
        cancelled[id] = true
        runCatching { conns[id]?.disconnect() }
    }

    internal fun forget(id: Long) {
        cancelled.remove(id)
        conns.remove(id)
    }

    internal fun publish(id: Long, s: Downloader.DlStatus) {
        _states.value = _states.value + (id to s)
    }

    /**
     * 転送の本体。service の coroutine から呼ぶ。
     * [tick] は進行のたび（200ms 毎）に呼ばれる。
     */
    internal suspend fun run(
        app: Context,
        req: DownloadService.Request,
        tick: (Downloader.DlStatus) -> Unit
    ) {
        val id = req.id
        val fileName = req.name
        val db = AppDatabase.get(app).downloadDao()
        val resumeFrom = req.resumeUri?.let { runCatching { Uri.parse(it) }.getOrNull() }
            ?.takeIf { req.resumeOffset > 0 }
        if (resumeFrom == null) {
            runCatching {
                db.insert(
                    DownloadEntity(
                        id = id, title = fileName,
                        enqueuedAt = System.currentTimeMillis(), url = req.url,
                        soFar = 0, total = -1, state = 0
                    )
                )
            }
        } else {
            runCatching { db.updateState(id, req.resumeOffset, req.resumeTotal, 0, null, req.resumeUri) }
        }

        var conn: HttpURLConnection? = null
        var out: OutputStream? = null
        var target: Uri? = resumeFrom
        var soFar = if (resumeFrom != null) req.resumeOffset else 0L
        var total = if (resumeFrom != null) req.resumeTotal else -1L
        try {
            conn = (URL(req.url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", req.userAgent ?: "Mozilla/5.0")
                setRequestProperty("Accept", "*/*")
                if (!req.referer.isNullOrBlank()) setRequestProperty("Referer", req.referer)
                CookieManager.getInstance().getCookie(req.url)?.let { setRequestProperty("Cookie", it) }
                if (resumeFrom != null) setRequestProperty("Range", "bytes=$soFar-")
            }
            conns[id] = conn

            val code = conn.responseCode
            val append: Boolean
            if (resumeFrom != null && code == 206) {
                append = true
                total = totalOf(conn, soFar)
            } else if (code in 200..299) {
                // サーバが Range を無視した時は、頭から書き直す。
                append = false
                soFar = 0
                total = conn.contentLengthLong
            } else {
                throw IllegalStateException("HTTP $code")
            }

            if (target == null) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, req.mimeType)
                    put(
                        MediaStore.MediaColumns.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + (if (req.subdir.isBlank()) "" else "/${req.subdir}")
                    )
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                target = app.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException(app.getString(R.string.err_no_target))
            }
            val mode = when {
                append -> "wa"
                resumeFrom != null -> "wt"
                else -> "w"
            }
            out = app.contentResolver.openOutputStream(target, mode)
                ?: throw IllegalStateException(app.getString(R.string.err_no_write))

            val start = Downloader.DlStatus(id, fileName, Downloader.RUNNING, soFar, total, 0)
            publish(id, start)
            tick(start)

            val buf = ByteArray(64 * 1024)
            var lastPush = 0L
            var lastDb = System.currentTimeMillis()
            conn.inputStream.use { input ->
                while (true) {
                    if (!currentCoroutineContext().isActive || cancelled.containsKey(id)) {
                        throw CancellationException("cancelled")
                    }
                    val n = input.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    soFar += n
                    val now = System.currentTimeMillis()
                    if (now - lastPush > 200) {
                        lastPush = now
                        val s = Downloader.DlStatus(id, fileName, Downloader.RUNNING, soFar, total, 0)
                        publish(id, s)
                        tick(s)
                    }
                    if (now - lastDb > 2_000) {
                        // 途中で落ちても続きから受けられるよう、書いた量と場所を控える。
                        lastDb = now
                        runCatching { db.updateState(id, soFar, total, 0, null, target.toString()) }
                    }
                }
            }
            out.flush()
            out.close()
            out = null
            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            app.contentResolver.update(target, done, null, null)

            val ok = Downloader.DlStatus(id, fileName, Downloader.SUCCESSFUL, soFar, soFar, 0, uri = target.toString())
            publish(id, ok)
            tick(ok)
            db.updateState(id, soFar, soFar, 1, null, target.toString())
        } catch (e: Exception) {
            runCatching { out?.close() }
            val stopped = cancelled.containsKey(id)
            // 途中まで書けた物は伏せたまま残し、続きから受けられるようにする。
            val keep = !stopped && target != null && soFar > 0
            if (!keep) runCatching { if (target != null) app.contentResolver.delete(target, null, null) }
            val msg = if (stopped) app.getString(R.string.dl_cancelled) else wordFor(app, e)
            val bad = Downloader.DlStatus(
                id, fileName, Downloader.FAILED,
                if (keep) soFar else 0, if (keep) total else -1, 0, msg
            )
            publish(id, bad)
            tick(bad)
            runCatching {
                db.updateState(
                    id, if (keep) soFar else 0, if (keep) total else -1, 2, msg,
                    if (keep) target.toString() else null
                )
            }
            if (stopped) return
        } finally {
            runCatching { conn?.disconnect() }
            conns.remove(id)
            forget(id)
        }
    }

    /** 206 の全量。Content-Range の末尾（`bytes 100-999/1000` の 1000）を優先する。 */
    private fun totalOf(conn: HttpURLConnection, from: Long): Long {
        val cr = conn.getHeaderField("Content-Range")
        if (cr != null) {
            val tail = cr.substringAfterLast('/', "").trim()
            val v = tail.toLongOrNull()
            if (v != null && v > 0) return v
        }
        val len = conn.contentLengthLong
        return if (len > 0) from + len else -1
    }

    private fun wordFor(context: Context, e: Exception): String {
        val m = (e.message ?: "").lowercase()
        return when {
            m.contains("http ") -> e.message ?: context.getString(R.string.err_http_reply)
            m.contains("timeout") || m.contains("timed out") -> context.getString(R.string.err_timeout)
            m.contains("unable to resolve") || m.contains("unknownhost") -> context.getString(R.string.err_host)
            m.contains("connection") || m.contains("reset") || m.contains("broken pipe") ->
                context.getString(R.string.err_connection)
            m.contains("space") || m.contains("no space") -> context.getString(R.string.err_space)
            else -> e.message ?: context.getString(R.string.err_download)
        }
    }

    fun guessMime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "apk" -> "application/vnd.android.package-archive"
        "pdf" -> "application/pdf"
        "zip" -> "application/zip"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "txt" -> "text/plain"
        else -> "application/octet-stream"
    }

    /** 同じ名が既に在れば `(1)` を付ける。 */
    private fun uniqueName(context: Context, subdir: String, name: String): String {
        val rel = Environment.DIRECTORY_DOWNLOADS + (if (subdir.isBlank()) "" else "/$subdir")
        val base = name.substringBeforeLast('.', name)
        val ext = name.substringAfterLast('.', "")
        var candidate = name
        var i = 1
        while (exists(context, rel, candidate) && i < 100) {
            candidate = if (ext.isEmpty()) "$base ($i)" else "$base ($i).$ext"
            i++
        }
        return candidate
    }

    private fun exists(context: Context, relPath: String, name: String): Boolean {
        val uri = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val cursor = runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME}=?",
                arrayOf(if (relPath.endsWith("/")) relPath else "$relPath/", name),
                null
            )
        }.getOrNull() ?: return false
        cursor.use { return it.moveToFirst() }
    }
}
