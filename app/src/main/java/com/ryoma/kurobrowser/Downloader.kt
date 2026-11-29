package com.ryoma.kurobrowser

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.webkit.CookieManager
import com.ryoma.kurobrowser.data.AppDatabase
import com.ryoma.kurobrowser.data.DownloadEntity
import java.io.File

object Downloader {

    fun isDownloadableUrl(url: String): Boolean {
        val path = Uri.parse(url).path?.lowercase() ?: return false
        return DOWNLOAD_EXTENSIONS.any { path.endsWith(it) }
    }

    suspend fun enqueue(
        context: Context,
        url: String,
        userAgent: String,
        contentDisposition: String?,
        mimeType: String?,
        referer: String? = null,
        fileNameOverride: String? = null,
        subdirOverride: String? = null
    ): String? {
        if (url.startsWith("blob:") || url.startsWith("data:")) return null

        val subdir = sanitizeSubdir(subdirOverride ?: Settings.get(context).subdir())
        val name = fileNameOverride?.let { sanitizeFilename(it) }
            ?: deriveFileName(url, contentDisposition)
        val (fileName, destSubdir) = resolveUniqueName(subdir, name)

        val request = DownloadManager.Request(Uri.parse(url)).apply {
            setMimeType(mimeType ?: "application/octet-stream")
            setTitle(fileName)
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            addRequestHeader("User-Agent", userAgent)
            CookieManager.getInstance().getCookie(url)?.let { addRequestHeader("Cookie", it) }
            if (!referer.isNullOrBlank()) addRequestHeader("Referer", referer)
            setDestinationInExternalPublicDir(
                Environment.DIRECTORY_DOWNLOADS,
                if (destSubdir.isEmpty()) fileName else "$destSubdir/$fileName"
            )
        }

        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val id = dm.enqueue(request)
        AppDatabase.get(context).downloadDao()
            .insert(DownloadEntity(id = id, title = fileName, enqueuedAt = System.currentTimeMillis()))
        return fileName
    }

    /** 確認の窓に出す既定の名——Content-Disposition を優先し、無ければ URL の末尾。 */
    fun suggestFileName(url: String, contentDisposition: String?): String =
        deriveFileName(url, contentDisposition)

    /** 確認の窓に出す既定の保存先（Download/ の下の名）。 */
    suspend fun suggestSubdir(context: Context): String = sanitizeSubdir(Settings.get(context).subdir())

    private fun sanitizeSubdir(raw: String): String {
        var s = raw.trim().trimStart('/')
        while (s.contains("..")) {
            s = s.replace("..", "")
        }
        s = s.replace("/", "").trim()
        return s
    }

    private fun deriveFileName(url: String, contentDisposition: String?): String {
        contentDisposition?.let { cd ->
            extractDispositionFilename(cd)?.let { return sanitizeFilename(it) }
        }
        val path = Uri.parse(url).lastPathSegment
        if (!path.isNullOrBlank() && path != "/") {
            return sanitizeFilename(path)
        }
        return "download"
    }

    private fun extractDispositionFilename(cd: String): String? {
        val utf8 = Regex("filename\\*=UTF-8''([^;]+)")
        utf8.find(cd)?.let { m ->
            return try {
                java.net.URLDecoder.decode(m.groupValues[1], "UTF-8")
            } catch (e: Exception) {
                null
            }
        }
        val plain = Regex("filename=\"?([^\";]+)\"?")
        plain.find(cd)?.let { return it.groupValues[1].trim() }
        return null
    }

    private fun sanitizeFilename(name: String): String {
        val cleaned = name.replace("\\", "").replace("/", "").trim()
        return cleaned.ifBlank { "download" }
    }

    private fun resolveUniqueName(subdir: String, name: String): Pair<String, String> {
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), subdir)
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""

        var candidate = name
        var n = 1
        while (File(dir, candidate).exists()) {
            candidate = "$base ($n)$ext"
            n++
        }
        return candidate to subdir
    }

    private val DOWNLOAD_EXTENSIONS = listOf(
        ".pdf", ".apk", ".zip", ".rar", ".7z", ".tar", ".gz",
        ".doc", ".docx", ".xls", ".xlsx", ".ppt", ".pptx", ".csv", ".txt"
    )
}
