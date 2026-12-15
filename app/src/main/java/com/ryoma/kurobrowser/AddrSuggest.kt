package com.ryoma.kurobrowser

import android.content.Context

/**
 * 住所欄の入力から候補行を作る。URL と読める時は「へ移動」、どんな入力にも「で検索」を出す。
 */
data class AddrSuggestion(val isGo: Boolean, val label: String, val url: String)

object AddrSuggest {
    fun build(context: Context, raw: String, engine: SearchEngine): List<AddrSuggestion> {
        val s = raw.trim()
        if (s.isEmpty()) return emptyList()
        val rows = ArrayList<AddrSuggestion>(2)
        Address.asUrl(s)?.let { url ->
            rows.add(AddrSuggestion(true, context.getString(R.string.suggest_go, s), url))
        }
        Address.searchUrl(s, engine)?.let { url ->
            rows.add(
                AddrSuggestion(
                    false,
                    context.getString(R.string.suggest_search, s, engine.label),
                    url
                )
            )
        }
        return rows
    }
}
