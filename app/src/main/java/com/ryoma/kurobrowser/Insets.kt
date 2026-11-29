package com.ryoma.kurobrowser

import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/** 画面の根に system bar の余白を足す小さな道具。 */
object Insets {
    fun pad(root: View) {
        val l = root.paddingLeft
        val t = root.paddingTop
        val r = root.paddingRight
        val b = root.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val s = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(l + s.left, t + s.top, r + s.right, b + s.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }
}
