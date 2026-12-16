package com.am.music.data.model

import java.text.Normalizer
import java.util.Locale

/**
 * 跨音源认定「同一首歌」的严格口径：**歌名和作者都要完全一致**。
 *
 * 刻意不做「去掉 (Live) / 伴奏 / - Remix 后再比」那种模糊匹配：
 * 宁可这首不换源，也不能把现场版、伴奏版或翻唱当成原曲塞给用户。
 *
 * 只容忍各平台写法上的等价格式差异：
 * - 全角/半角（NFKC）、英文大小写、首尾与多余空白；
 * - 弯引号与直引号；
 * - 多歌手的连接符（`/`、`、`、`,`、`;`、`&`、`feat.` 等）以及歌手顺序。
 */
internal object SongExactMatch {

    private val SPACES = Regex("\\s+")
    private val INVISIBLE = Regex("[\\u200B-\\u200D\\uFEFF]")
    private val ARTIST_SPLIT = Regex(
        "\\s*(?:/|、|,|;|&|\\b(?:feat|ft|featuring)\\b\\.?)\\s*",
        RegexOption.IGNORE_CASE,
    )

    fun sameSong(a: Song, b: Song): Boolean =
        sameTitleArtist(a.title, a.artist, b.title, b.artist)

    fun sameTitleArtist(titleA: String, artistA: String, titleB: String, artistB: String): Boolean {
        val ta = titleKey(titleA)
        val tb = titleKey(titleB)
        if (ta.isEmpty() || tb.isEmpty() || ta != tb) return false
        val aa = artistParts(artistA)
        val ab = artistParts(artistB)
        return aa.isNotEmpty() && aa == ab
    }

    /** 同一首歌在换源链里的身份：换了一个音源之后仍应认得出来。 */
    fun identity(song: Song): String = identity(song.title, song.artist)

    fun identity(title: String, artist: String): String =
        titleKey(title) + "\u0000" + artistParts(artist).sorted().joinToString("/")

    private fun titleKey(raw: String): String = normalize(raw)

    private fun artistParts(raw: String): Set<String> =
        normalize(raw)
            .split(ARTIST_SPLIT)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()

    private fun normalize(raw: String): String {
        var text = Normalizer.normalize(raw, Normalizer.Form.NFKC)
        text = INVISIBLE.replace(text, "")
        text = text
            .replace('\u2019', '\'')
            .replace('\u2018', '\'')
            .replace('\u201C', '"')
            .replace('\u201D', '"')
        return SPACES.replace(text.trim(), " ").lowercase(Locale.ROOT)
    }
}