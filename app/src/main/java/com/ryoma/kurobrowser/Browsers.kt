package com.ryoma.kurobrowser

import android.content.Context
import android.content.Intent
import android.content.pm.ResolveInfo
import android.net.Uri

object Browsers {

    fun parseUrlInput(input: String): Uri? {
        var s = input.trim()
        if (s.isEmpty()) return null
        if (!s.contains("://")) s = "https://$s"
        val u = Uri.parse(s)
        if (u.scheme !in setOf("http", "https")) return null
        if (u.host.isNullOrBlank()) return null
        return u
    }

    fun queryBrowsers(context: Context): List<ResolveInfo> {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"))
        return context.packageManager.queryIntentActivities(intent, 0)
            .filter { it.activityInfo.packageName != context.packageName }
    }

    fun openInBrowser(context: Context, url: String?, packageName: String): Boolean {
        return try {
            val intent = if (url.isNullOrBlank()) {
                context.packageManager.getLaunchIntentForPackage(packageName)
            } else {
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(packageName)
            }
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                true
            } else {
                false
            }
        } catch (e: Exception) {
            false
        }
    }
}
