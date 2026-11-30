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

    /** 前の process が落ちて残った「進行中」の行を、中断として閉じる。 */
    suspend fun sweepStale(app: Context) {
        val dao = AppDatabase.get(app).downloadDao()
        runCatching {
            dao.pendingOwn().forEach { e ->
                if (statusOf(e.id) == null) {
                    dao.updateState(
                        e.id, e.soFar, e.total, 2,
                        app.getString(R.string.dl_interrupted), null
                    )
                }
            }
        }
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
        runCatching {
            db.insert(
                DownloadEntity(
                    id = id, title = fileName,
                    enqueuedAt = System.currentTimeMillis(), url = req.url,
                    soFar = 0, total = -1, state = 0
                )
            )
        }

        var conn: HttpURLConnection? = null
        var out: OutputStream? = null
        var inserted: Uri? = null
        try {
            conn = (URL(req.url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", req.userAgent ?: "Mozilla/5.0")
                setRequestProperty("Accept", "*/*")
                if (!req.referer.isNullOrBlank()) setRequestProperty("Referer", req.referer)
                CookieManager.getInstance().getCookie(req.url)?.let { setRequestProperty("Cookie", it) }
            }
            conns[id] = conn

            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            val total = conn.contentLengthLong
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, req.mimeType)
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + (if (req.subdir.isBlank()) "" else "/${req.subdir}")
                )
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val resolver = app.contentResolver
            inserted = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("保存先を作成できませんでした")
            out = resolver.openOutputStream(inserted) ?: throw IllegalStateException("ファイルに書き込めませんでした")

            val start = Downloader.DlStatus(id, fileName, Downloader.RUNNING, 0, total, 0)
            publish(id, start)
            tick(start)

            val buf = ByteArray(64 * 1024)
            var soFar = 0L
            var lastPush = 0L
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
                }
            }
            out.flush()
            out.close()
            out = null
            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            resolver.update(inserted, done, null, null)

            val ok = Downloader.DlStatus(id, fileName, Downloader.SUCCESSFUL, soFar, soFar, 0)
            publish(id, ok)
            tick(ok)
            db.updateState(id, soFar, soFar, 1, null, inserted.toString())
        } catch (e: Exception) {
            runCatching { out?.close() }
            runCatching { if (inserted != null) app.contentResolver.delete(inserted, null, null) }
            val msg = if (cancelled.containsKey(id)) app.getString(R.string.dl_cancelled) else wordFor(e)
            val bad = Downloader.DlStatus(id, fileName, Downloader.FAILED, 0, -1, 0, msg)
            publish(id, bad)
            tick(bad)
            runCatching { db.updateState(id, 0, -1, 2, msg, null) }
            if (cancelled.containsKey(id)) return
        } finally {
            runCatching { conn?.disconnect() }
            conns.remove(id)
            forget(id)
        }
    }

    private fun wordFor(e: Exception): String {
        val m = (e.message ?: "").lowercase()
        return when {
            m.contains("http ") -> e.message ?: "サーバが応答しました"
            m.contains("timeout") || m.contains("timed out") -> "応答がありませんでした"
            m.contains("unable to resolve") || m.contains("unknownhost") -> "宛先が見つかりません"
            m.contains("connection") || m.contains("reset") || m.contains("broken pipe") -> "通信が途中で切断されました"
            m.contains("space") || m.contains("no space") -> "空き容量が足りません"
            else -> e.message ?: "ダウンロードできませんでした"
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
