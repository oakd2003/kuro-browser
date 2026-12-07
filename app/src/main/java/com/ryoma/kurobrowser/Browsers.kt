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
                .addCategory(Intent.CATEGORY_BROWSABLE),
            Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"))
                .addCategory(Intent.CATEGORY_DEFAULT),
            Intent(Intent.ACTION_VIEW, Uri.parse("http://example.com"))
                .addCategory(Intent.CATEGORY_BROWSABLE),
            Intent(Intent.ACTION_VIEW, Uri.parse("http://example.com"))
                .addCategory(Intent.CATEGORY_DEFAULT)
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
        // 主の問い合わせで少なすぎる時は、包ごとに直接問うて補う
        // （端末によっては暗黙の問い合わせが「見える包」の壁に削られるため）
        if (byPackage.size < 5) sweepByPackage(context, byPackage)
        android.util.Log.d("KuroBrowsers", "n=" + byPackage.size + " pkgs=" + byPackage.keys.joinToString(","))
        return byPackage.values.sortedBy {
            it.loadLabel(pm).toString().lowercase()
        }
    }

    private fun sweepByPackage(context: Context, out: MutableMap<String, ResolveInfo>) {
        val pm = context.packageManager
        val probe = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"))
            .addCategory(Intent.CATEGORY_BROWSABLE)
        val pkgs = try {
            pm.getInstalledPackages(0).map { it.packageName }
        } catch (e: Exception) {
            emptyList<String>()
        }
        for (pkg in pkgs) {
            if (pkg == context.packageName || out.containsKey(pkg)) continue
            val hit = try {
                pm.queryIntentActivities(Intent(probe).setPackage(pkg), 0)
                    .firstOrNull { it.activityInfo.packageName == pkg }
            } catch (e: Exception) {
                null
            }
            if (hit != null) out[pkg] = hit
        }
    }

    private fun isBrowsable(info: ResolveInfo): Boolean =
        info.filter?.hasCategory(Intent.CATEGORY_BROWSABLE) == true

    /** 端末の内側から見え方を読む（不具合の切り分け用）。 */
    fun diagnostics(context: Context): String {
        val pm = context.packageManager
        val visible = try {
            pm.getInstalledPackages(0).size
        } catch (e: Exception) {
            -1
        }
        val browsers = queryBrowsers(context).map {
            it.activityInfo.packageName + " (" + it.loadLabel(pm) + ")"
        }
        return context.getString(
            R.string.browsers_probe_body,
            visible, browsers.size, browsers.joinToString("\n")
        )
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
