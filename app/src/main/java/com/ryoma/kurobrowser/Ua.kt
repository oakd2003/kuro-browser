package com.ryoma.kurobrowser

object Ua {
    fun clean(raw: String): String =
        raw.replace("; wv", "")
            .replace(" Version/4.0", "")
            .replace(";Version/4.0", "")
            .trim()
}
