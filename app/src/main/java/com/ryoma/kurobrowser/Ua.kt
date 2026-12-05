package com.ryoma.kurobrowser

object Ua {
    /** 端末の UA から Chrome の版を取り、PC（Windows）の UA を組み立てる。 */
    fun desktop(mobileUa: String): String {
        val v = Regex("Chrome/(\\d+)").find(mobileUa)?.groupValues?.get(1) ?: "131"
        return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/$v.0.0.0 Safari/537.36"
    }

    fun clean(raw: String): String =
        raw.replace("; wv", "")
            .replace(" Version/4.0", "")
            .replace(";Version/4.0", "")
            .trim()
}
