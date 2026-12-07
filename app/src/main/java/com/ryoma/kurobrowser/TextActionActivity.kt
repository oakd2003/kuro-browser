package com.ryoma.kurobrowser

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import kotlinx.coroutines.runBlocking

/**
 * 文字を選んだ時のメニュー（ACTION_PROCESS_TEXT）から呼ばれる口。
 * 選んだ文字がリンクなら、その頁を Kuro で開く。リンクでなければ、設定の検索先で調べる。
 */
class TextActionActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = intent
            ?.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)
            ?.toString()
            ?.trim()
            .orEmpty()

        if (intent?.action != Intent.ACTION_PROCESS_TEXT || text.isEmpty()) {
            Toast.makeText(this, R.string.not_a_link, Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        // 検索先の札は小さな設定ゆえ、その場で読んでも待たされぬ。
        val engine = SearchEngine.of(
            runBlocking { Settings.get(this@TextActionActivity).searchEngine() }
        )
        val target = Address.resolve(text, engine)
        if (target == null) {
            Toast.makeText(this, R.string.not_a_link, Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val open = Intent(this, BrowserActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .setData(Uri.parse(target))
        startActivity(open)
        finish()
    }
}
