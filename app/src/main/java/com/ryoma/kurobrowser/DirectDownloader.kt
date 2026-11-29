package com.ryoma.kurobrowser

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.webkit.CookieManager
import com.ryoma.kurobrowser.data.AppDatabase
import com.ryoma.kurobrowser.data.DownloadEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.net.HttpURLConnection
import java.net.URL

/**
 * 自前の落とし手。DownloadManager を通さず、このアプリの HTTP で受けて
 * MediaStore の Download/ へ書く。OEM や系統の器の気まぐれに巻き込まれぬ。
 */
object DirectDownloader {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _states = MutableStateFlow<Map<Long, Downloader.DlStatus>>(emptyMap())
    val states: StateFlow<Map<Long, Downloader.DlStatus>> = _states

    fun statusOf(id: Long): Downloader.DlStatus? = _states.value[id]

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
        val key = -(System.currentTimeMillis() % 1_000_000_000_000L) - 1
        val id = if (_states.value.containsKey(key)) key - 1 else key
        val fileName = uniqueName(app, subdir, name)
        val mime = mimeType ?: guessMime(fileName)

        publish(id, fileName, Downloader.DlStatus(id, fileName, Downloader.RUNNING, 0, -1, 0))
        scope.launch {
            val db = AppDatabase.get(app).downloadDao()
            runCatching {
                db.insert(
                    DownloadEntity(
                        id = id, title = fileName,
                        enqueuedAt = System.currentTimeMillis(), url = url,
                        soFar = 0, total = -1, state = 0
                    )
                )
            }
            var conn: HttpURLConnection? = null
            var out: java.io.OutputStream? = null
            var inserted: Uri? = null
            try {
                conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    setRequestProperty("User-Agent", userAgent ?: "Mozilla/5.0")
                    setRequestProperty("Accept", "*/*")
                    if (!referer.isNullOrBlank()) setRequestProperty("Referer", referer)
                    CookieManager.getInstance().getCookie(url)?.let { setRequestProperty("Cookie", it) }
                }
                val code = conn.responseCode
                if (code !in 200..299) throw IllegalStateException("HTTP $code")
                val total = conn.contentLengthLong
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(
                        MediaStore.MediaColumns.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + (if (subdir.isBlank()) "" else "/$subdir")
                    )
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val resolver = app.contentResolver
                inserted = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("保存先を作れなかった")
                out = resolver.openOutputStream(inserted) ?: throw IllegalStateException("書けなかった")

                publish(id, fileName, Downloader.DlStatus(id, fileName, Downloader.RUNNING, 0, total, 0))
                val buf = ByteArray(64 * 1024)
                var soFar = 0L
                var lastPush = 0L
                conn.inputStream.use { input ->
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        soFar += n
                        val now = System.currentTimeMillis()
                        if (now - lastPush > 200) {
                            lastPush = now
                            publish(id, fileName, Downloader.DlStatus(id, fileName, Downloader.RUNNING, soFar, total, 0))
                        }
                    }
                }
                out.flush()
                out.close()
                out = null
                val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                resolver.update(inserted, done, null, null)

                publish(id, fileName, Downloader.DlStatus(id, fileName, Downloader.SUCCESSFUL, soFar, soFar, 0))
                db.updateState(id, soFar, soFar, 1, null, inserted.toString())
            } catch (e: Exception) {
                runCatching { out?.close() }
                runCatching { if (inserted != null) app.contentResolver.delete(inserted, null, null) }
                val msg = wordFor(e)
                publish(id, fileName, Downloader.DlStatus(id, fileName, Downloader.FAILED, 0, -1, 0, msg))
                runCatching { db.updateState(id, 0, -1, 2, msg, null) }
            } finally {
                runCatching { conn?.disconnect() }
            }
        }
        return id
    }

    private fun publish(id: Long, name: String, s: Downloader.DlStatus) {
        _states.value = _states.value + (id to s)
    }

    private fun wordFor(e: Exception): String {
        val m = (e.message ?: "").lowercase()
        return when {
            m.contains("http ") -> e.message ?: "サーバが応答した"
            m.contains("timeout") || m.contains("timed out") -> "応答が返らなかった"
            m.contains("unable to resolve") || m.contains("unknownhost") -> "宛先が見つからなかった"
            m.contains("connection") || m.contains("reset") || m.contains("broken pipe") -> "通信が途中で切れた"
            m.contains("space") || m.contains("no space") -> "空きが足りぬ"
            else -> e.message ?: "落とせなかった"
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
