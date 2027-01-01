package com.am.music.data.model

/** 歌曲百科里的一个制作角色（作词 / 作曲 / 编曲 / 制作人…）。 */
data class SongCreditRole(
    val role: String,
    val names: List<String>,
)

/** 歌曲百科里的获奖 / 收录记录。 */
data class EncyclopediaAward(
    val title: String,
    val detail: String? = null,
)

/** 歌曲百科「关于歌手」卡片。 */
data class EncyclopediaArtist(
    val platform: OnlinePlatform,
    val id: String,
    val name: String,
    val avatar: String? = null,
    val cover: String? = null,
    val brief: String = "",
    val albumCount: Int? = null,
    val songCount: Int? = null,
    val fansCount: Long? = null,
) {
    fun toSinger(): com.am.music.data.online.Singer = com.am.music.data.online.Singer(
        platform = platform,
        id = id,
        name = name,
        avatar = avatar,
        cover = cover,
        brief = brief,
        albumCount = albumCount,
        songCount = songCount,
        fansCount = fansCount,
    )
}

/** 歌曲百科「相关歌单」卡片。 */
data class EncyclopediaPlaylist(
    val platform: OnlinePlatform,
    val id: String,
    val name: String,
    val cover: String? = null,
    val playCount: Long = 0L,
)

/**
 * 歌曲百科聚合模型（对齐 NeriPlayer 的 SongEncyclopedia 设计）。
 *
 * 除基础字段外，未拿到的分区保持 null / 空列表，界面按「整段隐藏」处理，不展示空壳。
 */
data class SongEncyclopedia(
    val platform: OnlinePlatform?,
    val id: String,
    val title: String,
    val artists: List<String> = emptyList(),
    val album: String = "",
    val albumId: String = "",
    val albumCover: String? = null,
    val publishDate: String = "",
    val company: String = "",
    val genres: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val language: String = "",
    val bpm: Int? = null,
    val durationMs: Long = 0L,
    val description: String? = null,
    val awards: List<EncyclopediaAward> = emptyList(),
    val appearances: List<String> = emptyList(),
    val credits: List<SongCreditRole> = emptyList(),
    val artist: EncyclopediaArtist? = null,
    val similarSongs: List<Song> = emptyList(),
    val relatedPlaylists: List<EncyclopediaPlaylist> = emptyList(),
    /** 当前音源没有百科接口时的说明。 */
    val sourceNote: String? = null,
) {
    val hasExtendedInfo: Boolean
        get() = genres.isNotEmpty() || tags.isNotEmpty() || language.isNotBlank() ||
            bpm != null || publishDate.isNotBlank() || company.isNotBlank() ||
            album.isNotBlank() || description != null || credits.isNotEmpty() ||
            awards.isNotEmpty() || appearances.isNotEmpty() || artist != null ||
            similarSongs.isNotEmpty() || relatedPlaylists.isNotEmpty()
}
