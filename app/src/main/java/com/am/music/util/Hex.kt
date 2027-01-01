package com.am.music.util

private val HEX_CHARS = "0123456789abcdef".toCharArray()

/** 字节数组转小写十六进制（查表一次写满，替代各文件重复且较慢的 String.format 版本）。 */
internal fun ByteArray.toHex(): String {
    if (isEmpty()) return ""
    val out = CharArray(size * 2)
    for (i in indices) {
        val value = this[i].toInt() and 0xFF
        out[i * 2] = HEX_CHARS[value ushr 4]
        out[i * 2 + 1] = HEX_CHARS[value and 0x0F]
    }
    return String(out)
}
