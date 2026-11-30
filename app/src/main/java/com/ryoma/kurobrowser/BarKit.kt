package com.ryoma.kurobrowser

import android.app.Activity
import android.view.View
import android.widget.PopupMenu
import androidx.lifecycle.lifecycleScope
import com.ryoma.kurobrowser.databinding.ViewBottomBarBinding
import kotlinx.coroutines.launch

/**
 * 履歴・ダウンロードの画面でも、頁の画面と同じ下部帯を使うための小さな道具。
 * 頁を持たぬ画面ゆえ「メイン」と住所欄は灰色にして、押しても何も起きぬようにする。
 */
object BarKit {

    fun setup(
        activity: Activity,
        bar: ViewBottomBarBinding,
        title: String,
        moreItems: List<Pair<Int, Int>>,
        onMore: (Int) -> Unit
    ) {
        // 頁の画面と同じく「閉じる」はアプリごと閉じる。
        // 子の画面で finishAndRemoveTask だけを呼ぶと一つ戻るだけになるゆえ、task ごと畳む。
        bar.btnClose.setOnClickListener {
            activity.finishAffinity()
            activity.finishAndRemoveTask()
        }

        bar.titleView.text = title
        bar.titleView.visibility = View.VISIBLE
        bar.urlView.visibility = View.GONE

        // 頁を持たぬゆえ住所欄の書き換えは受け付けぬ
        bar.urlBlock.isClickable = false
        bar.urlBlock.isLongClickable = false

        // メインは灰色（宛先の頁が無い）
        bar.btnMain.isEnabled = false
        bar.btnMain.alpha = 0.35f
        bar.btnMainText.text = activity.getString(R.string.main_button)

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
