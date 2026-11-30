package com.ryoma.kurobrowser

import android.app.Activity
import android.view.View
import android.widget.PopupMenu
import com.ryoma.kurobrowser.databinding.ViewBottomBarBinding

/**
 * 頁を持たぬ画面（履歴・ダウンロード）の下部帯。
 * 「閉じる」と「メイン」は出さず、題と「その他」だけを置く。
 */
object BarKit {

    fun setup(
        activity: Activity,
        bar: ViewBottomBarBinding,
        title: String,
        moreItems: List<Pair<Int, Int>>,
        onMore: (Int) -> Unit
    ) {
        // 履歴・ダウンロードの画面では「閉じる」と「メイン」を出さぬ（2026-11-30・Ryoma の指示）。
        bar.btnClose.visibility = View.GONE
        bar.btnMain.visibility = View.GONE

        bar.titleView.text = title
        bar.titleView.visibility = View.VISIBLE
        bar.urlView.visibility = View.GONE

        // 頁を持たぬゆえ住所欄の書き換えは受け付けぬ
        bar.urlBlock.isClickable = false
        bar.urlBlock.isLongClickable = false

        bar.btnMore.setOnClickListener {
            val popup = PopupMenu(activity, bar.btnMore)
            moreItems.forEach { (id, res) -> popup.menu.add(0, id, 0, res) }
            popup.setOnMenuItemClickListener { item ->
                onMore(item.itemId)
                true
            }
            popup.show()
        }
    }
}
