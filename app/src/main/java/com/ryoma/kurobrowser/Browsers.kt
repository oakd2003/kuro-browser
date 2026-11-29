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

    /**
     * http/https のリンクを開けるアプリを拾う。複数の問い合わせの結果を束ね、
     * パッケージごとに1件へ畳む（Firefox・Vivaldi・Brave・Edge なども拾えるように）。
     */
    fun queryBrowsers(context: Context): List<ResolveInfo> {
        val pm = context.packageManager
        val probes = listOf(
            Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")),
            Intent(Intent.ACTION_VIEW, Uri.parse("http://example.com")),
            Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"))
                .addCategory(Intent.CATEGORY_BROWSABLE)
        )
        val byPackage = LinkedHashMap<String, ResolveInfo>()
        for (probe in probes) {
            for (info in pm.queryIntentActivities(probe, 0)) {
                val pkg = info.activityInfo.packageName
                if (pkg == context.packageName) continue
                val prev = byPackage[pkg]
                // 同じ包なら、BROWSABLE を名乗る活動を優先して残す
                if (prev == null || !isBrowsable(prev) && isBrowsable(info)) {
                    byPackage[pkg] = info
                }
            }
        }
        return byPackage.values.sortedBy {
            it.loadLabel(pm).toString().lowercase()
        }
    }

    private fun isBrowsable(info: ResolveInfo): Boolean =
        info.filter?.hasCategory(Intent.CATEGORY_BROWSABLE) == true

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
