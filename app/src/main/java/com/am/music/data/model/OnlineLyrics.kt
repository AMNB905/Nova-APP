package com.am.music.data.model

/**
 * 在线歌词包：原词、翻译、罗马音分开保留。
 *
 * 各音源返回结构不同，统一在解析层拆成这三份；展示层只把原词当主行，
 * 翻译作为副行随「显示翻译」开关显隐，不再把多语言混成同一份 LRC。
 */
data class OnlineLyrics(
    val lrc: String,
    val translationLrc: String? = null,
    val romanLrc: String? = null,
) {
    fun hasAnnotation(): Boolean =
        !translationLrc.isNullOrBlank() || !romanLrc.isNullOrBlank()
}
