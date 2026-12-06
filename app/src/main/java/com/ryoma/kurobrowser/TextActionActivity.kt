package com.ryoma.kurobrowser

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast

/**
 * 文字を選んだ時のメニュー（ACTION_PROCESS_TEXT）から呼ばれる口。
 * 選んだ文字がリンクなら、その頁を Kuro で開く。リンクでなければ其の旨を伝えて閉じる。
 * Kuro は検索を持たぬ（正本 §46）ゆえ、検索へは回さぬ。
 */
class TextActionActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = intent
            ?.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)
            ?.toString()
            ?.trim()
            .orEmpty()

        val url = if (intent?.action == Intent.ACTION_PROCESS_TEXT) toUrl(text) else null
        if (url == null) {
            Toast.makeText(this, R.string.not_a_link, Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val open = Intent(this, BrowserActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .setData(Uri.parse(url))
        startActivity(open)
        finish()
    }

    /** 選んだ文字がリンクかを見る。前後の空白は捨て、中に空白があればリンクと見なさぬ。 */
    private fun toUrl(raw: String): String? {
        if (raw.isEmpty() || raw.any { it.isWhitespace() }) return null
        if (raw.startsWith("http://", true) || raw.startsWith("https://", true)) {
            val uri = Uri.parse(raw)
            return if (!uri.host.isNullOrBlank()) raw else null
        }
        return if (HOST_LIKE.matches(raw)) "https://$raw" else null
    }

    private companion object {
        /** example.com・www.example.co.jp/path?q=1 のような形だけをリンクと見る。 */
        val HOST_LIKE = Regex(
            "^(?:[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?\\.)+" +
                "[A-Za-z]{2,24}(?::\\d{1,5})?(?:[/?#]\\S*)?$"
        )
    }
}
