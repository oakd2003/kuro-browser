package com.ryoma.kurobrowser

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast

/**
 * 完了通知からファイルを直接開く時の小さな口。画面は持たぬ。
 * 開けねば（受け手が無い・APK の導入が許されておらぬ）一覧へ落とす。
 */
class OpenFileActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val raw = intent.getStringExtra(EXTRA_URI)
        val type = intent.getStringExtra(EXTRA_TYPE) ?: "*/*"
        if (raw.isNullOrBlank()) {
            toList()
            return
        }
        val uri = Uri.parse(raw)
        if (type == APK_MIME && !packageManager.canRequestPackageInstalls()) {
            toList()
            return
        }
        try {
            startActivity(
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, type)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    clipData = ClipData.newRawUri("", uri)
                }
            )
            finish()
        } catch (e: ActivityNotFoundException) {
            cannot()
        } catch (e: Exception) {
            cannot()
        }
    }

    private fun cannot() {
        Toast.makeText(this, R.string.cannot_open, Toast.LENGTH_SHORT).show()
        toList()
    }

    private fun toList() {
        startActivity(
            Intent(this, DownloadListActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        )
        finish()
    }

    companion object {
        const val EXTRA_URI = "uri"
        const val EXTRA_TYPE = "type"
        private const val APK_MIME = "application/vnd.android.package-archive"
    }
}
