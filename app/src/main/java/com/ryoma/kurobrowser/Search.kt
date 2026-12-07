package com.ryoma.kurobrowser

import android.net.Uri

/**
 * 住所欄や選択メニューから来た文字を、URL として開くか、検索へ回すかを決める。
 * 検索先は設定で選べる（既定は Google）。
 */
enum class SearchEngine(val id: String, val label: String, private val prefix: String) {

    GOOGLE("google", "Google", "https://www.google.com/search?q="),
    DUCKDUCKGO("duckduckgo", "DuckDuckGo", "https://duckduckgo.com/?q="),
    BING("bing", "Bing", "https://www.bing.com/search?q="),
    STARTPAGE("startpage", "Startpage", "https://www.startpage.com/sp/search?query=");

    fun urlFor(query: String): String = prefix + Uri.encode(query)

    companion object {
        val DEFAULT = GOOGLE

        /** 覚えておる札から引く。知らぬ札・空なら既定へ戻す。 */
        fun of(id: String?): SearchEngine =
            values().firstOrNull { it.id == id } ?: DEFAULT
    }
}

object Address {

    /** 検索語として送る時の上限（長い選択で URL が膨らみすぎぬように）。 */
    private const val MAX_QUERY = 1000

    private val IPV4 = Regex("^\\d{1,3}(?:\\.\\d{1,3}){3}$")

    /**
     * 入力を URL か検索語かへ振り分ける。URL に読めぬ時は検索の URL を返す。
     * 空なら null（呼び元で「URL が正しくありません」を出す）。
     */
    fun resolve(raw: String, engine: SearchEngine): String? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        val explicitScheme = s.contains("://")
        val uri = Browsers.parseUrlInput(s)
        if (uri == null) return search(s, engine)
        if (explicitScheme) return uri.toString()
        val host = uri.host ?: return search(s, engine)
        return if (looksLikeHost(host)) uri.toString() else search(s, engine)
    }

    /** 「example.com」のような形だけを URL と見る（「2+2」「1234」は検索へ）。 */
    fun looksLikeHost(host: String): Boolean {
        if (host.equals("localhost", true)) return true
        if (IPV4.matches(host)) return true
        if (host.contains(':')) return true // IPv6
        val labels = host.split('.')
        if (labels.size < 2) return false
        val tld = labels.last()
        return tld.length >= 2 && tld.all { it.isLetter() }
    }

    private fun search(text: String, engine: SearchEngine): String =
        engine.urlFor(if (text.length > MAX_QUERY) text.substring(0, MAX_QUERY) else text)
}
