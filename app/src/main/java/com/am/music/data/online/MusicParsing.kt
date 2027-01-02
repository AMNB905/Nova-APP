package com.am.music.data.online

import com.am.music.data.model.ChorusSpan
import com.am.music.data.model.EncyclopediaArtist
import com.am.music.data.model.EncyclopediaAward
import com.am.music.data.model.EncyclopediaPlaylist
import com.am.music.data.model.OnlineLyrics
import com.am.music.data.model.OnlinePlatform
import com.am.music.data.model.Song
import com.am.music.data.model.SongChorus
import com.am.music.data.model.SongCreditRole
import com.am.music.data.model.SongEncyclopedia
import com.am.music.data.model.SongFacts
import com.am.music.data.model.SongSource
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * 接口 JSON → 领域对象的全部解析逻辑。
 *
 * 从 `MusicApi.kt` 里拆出来（原来那个文件 750 行，请求、签名、缓存、解析挤在一起，
 * 改任何一处都得先在几百行里找位置）。这里只做纯函数：给一段 JSON，回一个对象，
 * 不碰网络、不碰磁盘，所以也能被缓存快照那条路径直接复用。
 */
internal object MusicParsing {

    private val TIME_TAG = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]")
    private val QRC_TUPLE = Regex("\\(\\d+,\\d+\\)")


    fun qqDaily(body: String): List<Song> = runCatching {
        val songs = JSONObject(body).optJSONObject("data")?.optJSONArray("songs") ?: JSONArray()
        (0 until songs.length()).mapNotNull { index ->
            val obj = songs.optJSONObject(index) ?: return@mapNotNull null
            val mid = obj.optString("mid").ifBlank { obj.optString("songmid") }
            if (mid.isBlank()) return@mapNotNull null
            val albumMid = obj.optString("albummid")
            val cover = albumMid.takeIf { it.isNotBlank() }
                ?.let { "https://y.qq.com/music/photo_new/T002R500x500M000$it.jpg" }
            Song(
                id = mid,
                title = obj.optString("name").ifBlank { "未命名歌曲" },
                artist = obj.optString("singer").ifBlank {
                    buildList {
                        val singers = obj.optJSONArray("singers") ?: JSONArray()
                        for (i in 0 until singers.length()) {
                            singers.optJSONObject(i)?.optString("name")
                                ?.takeIf { name -> name.isNotBlank() }?.let { add(it) }
                        }
                    }.joinToString(" / ").ifBlank { "未知艺术家" }
                },
                album = obj.optString("album"),
                durationMs = obj.optLong("interval", 0L) * 1000L,
                uri = android.net.Uri.EMPTY,
                albumArtUri = cover?.let { android.net.Uri.parse(it) },
                source = SongSource.ONLINE,
                platform = OnlinePlatform.QQ,
                coverUrl = cover,
                sourceId = obj.optString("id").takeIf { it.isNotBlank() },
            )
        }
    }.getOrDefault(emptyList())


    fun similarSong(obj: JSONObject?, platform: OnlinePlatform): Song? {
        if (obj == null) return null
        val id = when (platform) {
            OnlinePlatform.NETEASE -> obj.optString("id")
            OnlinePlatform.QQ -> obj.optString("mid").ifBlank { obj.optString("songmid") }
            // 汽水/波点/酷狗没有相似歌曲接口，这个分支只为编译完整保留
            OnlinePlatform.QISHUI, OnlinePlatform.BODIAN,
            OnlinePlatform.KUGOU, OnlinePlatform.KUGOU_CONCEPT -> obj.optString("id")
        }
        if (id.isBlank()) return null
        val qqAlbumMid = obj.optString("albummid")
        val cover = when (platform) {
            OnlinePlatform.NETEASE -> obj.optString("coverImgUrl")
            OnlinePlatform.QQ -> if (qqAlbumMid.isBlank()) "" else
                "https://y.qq.com/music/photo_new/T002R500x500M000$qqAlbumMid.jpg"
            OnlinePlatform.QISHUI, OnlinePlatform.BODIAN,
            OnlinePlatform.KUGOU, OnlinePlatform.KUGOU_CONCEPT -> obj.optString("cover")
        }
        val durationMs = when (platform) {
            // 网易给的是毫秒（duration），QQ 给的是秒（interval）
            OnlinePlatform.NETEASE -> obj.optLong("duration", 0L)
            OnlinePlatform.QQ -> obj.optLong("interval", 0L) * 1000L
            OnlinePlatform.QISHUI, OnlinePlatform.BODIAN,
            OnlinePlatform.KUGOU, OnlinePlatform.KUGOU_CONCEPT -> obj.optLong("durationMs", 0L)
        }
        return Song(
            id = id,
            title = obj.optString("name").ifBlank { "未命名歌曲" },
            artist = when (platform) {
                OnlinePlatform.NETEASE -> obj.optString("artistNames")
                OnlinePlatform.QQ -> obj.optString("singer")
                OnlinePlatform.QISHUI, OnlinePlatform.BODIAN,
                OnlinePlatform.KUGOU, OnlinePlatform.KUGOU_CONCEPT -> obj.optString("artist")
            }.ifBlank { "未知艺术家" },
            album = obj.optString("album"),
            durationMs = durationMs,
            uri = android.net.Uri.EMPTY,
            albumArtUri = url(cover)?.let { android.net.Uri.parse(it) },
            source = SongSource.ONLINE,
            platform = platform,
            coverUrl = url(cover),
            sourceId = if (platform == OnlinePlatform.QQ) {
                obj.optString("id").takeIf { it.isNotBlank() }
            } else {
                null
            },
        )
    }

    fun qqFacts(data: JSONObject, song: Song): SongFacts {
        val rows = buildList {
            data.optString("public_time").takeIf { it.isNotBlank() }?.let { add("发行时间" to it) }
            data.optString("genre").takeIf { it.isNotBlank() }?.let { add("曲风" to it) }
            data.optString("language").takeIf { it.isNotBlank() }?.let { add("语种" to it) }
            data.optString("company").takeIf { it.isNotBlank() }?.let { add("发行公司" to it) }
            data.optString("subtitle").takeIf { it.isNotBlank() }?.let { add("副标题" to it) }
        }
        return SongFacts(
            title = data.optString("name").ifBlank { song.title },
            rows = rows,
            desc = data.optString("desc").takeIf { it.isNotBlank() },
        )
    }

    fun neteaseFacts(data: JSONObject, song: Song): SongFacts {
        val base = data.optJSONArray("base") ?: JSONArray()
        val rows = buildList {
            for (index in 0 until base.length()) {
                val item = base.optJSONObject(index) ?: continue
                val title = item.optString("title")
                val text = item.optString("text")
                if (title.isNotBlank() && text.isNotBlank()) add(title to text)
            }
            // 制作名单：按「角色：人名/人名」压成一行，避免一长串小行把面板撑满
            val credits = data.optJSONArray("credits") ?: JSONArray()
            for (index in 0 until credits.length()) {
                val item = credits.optJSONObject(index) ?: continue
                val role = item.optString("role")
                val persons = item.optJSONArray("persons") ?: JSONArray()
                val names = buildList {
                    for (p in 0 until persons.length()) {
                        persons.optJSONObject(p)?.optString("name")?.takeIf { it.isNotBlank() }?.let { add(it) }
                    }
                }
                if (role.isNotBlank() && names.isNotEmpty()) add(role to names.joinToString(" / "))
            }
        }
        return SongFacts(
            title = data.optJSONObject("song")?.optString("songName")?.takeIf { it.isNotBlank() }
                ?: song.title,
            rows = rows,
            desc = null,
        )
    }

    /**
     * 后端统一格式的歌曲百科（`/wy/api/encyclopedia`、`/qq/api/encyclopedia`）。
     *
     * 所有分区都被视为可缺省：后端哪项没拿到就整段不出现，不在界面补空占位。
     */
    fun songEncyclopedia(body: String, song: Song, platform: OnlinePlatform): SongEncyclopedia? =
        songEncyclopedia(
            body = body,
            song = EncyclopediaFallback(
                id = song.id,
                title = song.title,
                artist = song.artist,
                album = song.album,
                durationMs = song.durationMs,
                coverUrl = song.coverUrl,
            ),
            platform = platform,
        )

    /** 解析百科响应时只需要歌曲本身的兜底字段，抽出来便于本地单测（不依赖 android.net.Uri）。 */
    internal data class EncyclopediaFallback(
        val id: String,
        val title: String,
        val artist: String,
        val album: String,
        val durationMs: Long,
        val coverUrl: String?,
    )

    internal fun songEncyclopedia(
        body: String,
        song: EncyclopediaFallback,
        platform: OnlinePlatform,
    ): SongEncyclopedia? = runCatching {
        val root = JSONObject(body)
        val code = root.optInt("code", -1)
        if (code != 0 && code != 200) return@runCatching null
        val data = root.optJSONObject("data") ?: return@runCatching null
        val artists = data.optJSONArray("artists").stringList()
            .ifEmpty { song.artist.split('、', '/', '&').map(String::trim).filter(String::isNotBlank) }
        val artistObj = data.optJSONObject("artist")?.let { o ->
            val id = o.optString("id")
            val name = o.optString("name")
            if (id.isBlank() || name.isBlank()) null else EncyclopediaArtist(
                platform = platform,
                id = id,
                name = name,
                avatar = url(o.optString("avatar").ifBlank { o.optString("cover") }),
                cover = url(o.optString("cover").ifBlank { o.optString("avatar") }),
                brief = o.optString("brief"),
                albumCount = o.optInt("album_count", 0).takeIf { it > 0 },
                songCount = o.optInt("song_count", 0).takeIf { it > 0 },
                fansCount = o.optLong("fans_count", 0L).takeIf { it > 0L },
            )
        }
        val credits = buildList {
            val arr = data.optJSONArray("credits") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val role = o.optString("role")
                val names = o.optJSONArray("names").stringList()
                if (role.isNotBlank() && names.isNotEmpty()) add(SongCreditRole(role, names))
            }
        }
        val awards = buildList {
            val arr = data.optJSONArray("awards") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val title = o.optString("title")
                if (title.isNotBlank()) add(EncyclopediaAward(title, o.optString("detail").takeIf { it.isNotBlank() }))
            }
        }
        val similar = buildList {
            val arr = data.optJSONArray("similar_songs") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                MusicParsing.song(o, platform)?.let(::add)
            }
        }
        val playlists = buildList {
            val arr = data.optJSONArray("related_playlists") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                val name = o.optString("name")
                if (id.isNotBlank() && name.isNotBlank()) add(
                    EncyclopediaPlaylist(
                        platform = platform,
                        id = id,
                        name = name,
                        cover = url(o.optString("cover")),
                        playCount = o.optLong("play_count", 0L),
                    ),
                )
            }
        }
        SongEncyclopedia(
            platform = platform,
            id = data.optString("id").ifBlank { song.id },
            title = data.optString("name").ifBlank { song.title },
            artists = artists,
            album = data.optString("album").ifBlank { song.album },
            albumId = data.optString("album_id"),
            albumCover = url(data.optString("album_cover")) ?: song.coverUrl,
            publishDate = data.optString("publish_date"),
            company = data.optString("company"),
            genres = data.optJSONArray("genres").stringList(),
            tags = data.optJSONArray("tags").stringList(),
            language = data.optString("language"),
            bpm = data.optInt("bpm", 0).takeIf { it > 0 },
            durationMs = data.optLong("duration_ms", 0L).takeIf { it > 0 } ?: song.durationMs,
            description = data.optString("description").takeIf { it.isNotBlank() },
            awards = awards,
            appearances = data.optJSONArray("appearances").stringList(),
            credits = credits,
            artist = artistObj,
            similarSongs = similar,
            relatedPlaylists = playlists,
        )
    }.getOrNull()

    private fun JSONArray?.stringList(): List<String> {
        this ?: return emptyList()
        return buildList {
            for (i in 0 until length()) {
                val s = optString(i).trim()
                if (s.isNotEmpty()) add(s)
            }
        }
    }

    /** 通用歌曲 JSON 解析出的纯字段（不依赖 android.net.Uri，方便本地单测）。 */
    internal data class SongFields(
        val id: String,
        val title: String,
        val artist: String,
        val album: String,
        val durationMs: Long,
        val coverUrl: String?,
        val sourceId: String?,
    )

    internal fun songFields(obj: JSONObject?, platform: OnlinePlatform): SongFields? {
        obj ?: return null
        val id = obj.optString("id").ifBlank {
            obj.optJSONObject("extra")?.optString("songmid").orEmpty()
        }
        if (id.isBlank()) return null

        val title = obj.optString("name").ifBlank { obj.optString("title") }
        val artist = obj.optString("artist").ifBlank { obj.optString("singer") }
        val album = obj.optString("album")
        val durationMs = obj.optLong("durationMs", 0L).takeIf { it > 0 }
            ?: obj.optLong("durationSec", 0L).takeIf { it > 0 }?.let { it * 1000L }
            ?: (obj.optLong("duration", 0L) * 1000L)
        val cover = obj.optString("cover").ifBlank { obj.optString("coverUrl") }
            .ifBlank { obj.optString("artworkUrl") }
            .ifBlank { obj.optString("cover_small") }
        return SongFields(
            id = id,
            title = title.ifBlank { "未命名歌曲" },
            artist = artist.ifBlank { "未知艺术家" },
            album = album,
            durationMs = durationMs,
            coverUrl = url(cover),
            sourceId = if (platform == OnlinePlatform.QQ) {
                obj.optJSONObject("extra")?.optString("song_id")?.takeIf { it.isNotBlank() }
                    ?: obj.optString("song_id").takeIf { it.isNotBlank() }
            } else {
                null
            },
        )
    }

    fun song(obj: JSONObject?, platform: OnlinePlatform): Song? {
        val fields = songFields(obj, platform) ?: return null
        return Song(
            id = fields.id,
            title = fields.title,
            artist = fields.artist,
            album = fields.album,
            durationMs = fields.durationMs,
            uri = android.net.Uri.EMPTY,
            albumArtUri = fields.coverUrl?.let { android.net.Uri.parse(it) },
            source = SongSource.ONLINE,
            platform = platform,
            coverUrl = fields.coverUrl,
            sourceId = fields.sourceId,
        )
    }

    fun playlist(obj: JSONObject?, platform: OnlinePlatform): OnlinePlaylist? {
        obj ?: return null
        val id = obj.optString("id")
        if (id.isBlank()) return null
        val cover = obj.optString("cover").ifBlank { obj.optString("picUrl") }
        return OnlinePlaylist(
            id = id,
            name = obj.optString("name").ifBlank { "未命名歌单" },
            coverUrl = url(cover),
            playCount = obj.optLong("play_count", 0L).takeIf { it > 0 }
                ?: obj.optLong("playCount", 0L),
            trackCount = obj.optInt("track_count", 0).takeIf { it > 0 }
                ?: obj.optInt("trackCount", 0),
            creator = obj.optString("creator"),
            platform = platform,
        )
    }

    fun url(value: String): String? = when {
        value.startsWith("https://") -> value
        value.startsWith("http://") -> "https://" + value.removePrefix("http://")
        else -> null
    }

    /**
     * 歌单元信息（名称 / 作者 / 封面 / 曲目数）。
     *
     * 两个平台的壳不一样：
     * - 网易云 `wy/api/playlist`：`data{name,cover,creator,track_count}`
     * - QQ `qq/api/playlist/detail`：`data{meta{name,cover,creator,track_count}, songs[]}`
     *
     * 取不到名字不算失败——导入照样能完成，界面用「导入的歌单」兜底。
     */
    fun playlistMeta(body: String, platform: OnlinePlatform): PlaylistMeta? = runCatching {
        val root = JSONObject(body).optJSONObject("data") ?: return@runCatching null
        val source = if (platform == OnlinePlatform.QQ) {
            root.optJSONObject("meta") ?: root
        } else {
            root
        }
        PlaylistMeta(
            name = source.optString("name").takeIf { it.isNotBlank() },
            creator = source.optString("creator").ifBlank { source.optString("creatorName") }
                .takeIf { it.isNotBlank() },
            coverUrl = url(
                source.optString("cover").ifBlank { source.optString("coverImgUrl") }
                    .ifBlank { source.optString("artworkUrl") }
            ),
            trackCount = source.optInt("track_count", 0).takeIf { it > 0 }
                ?: source.optInt("trackCount", 0),
        )
    }.getOrNull()

    fun lrc(raw: String): String {
        if (raw.isBlank()) return ""
        return raw.lineSequence().mapNotNull { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return@mapNotNull null
            val tags = TIME_TAG.findAll(trimmed).toList()
            when {
                tags.isEmpty() -> trimmed
                tags.size == 1 -> trimmed
                // 逐字格式（`[00:00.00]晴[00:00.16]天`）：原样保留，交给 LrcParser 解出 words。
                // 之前的写法会把后面的时间标签全删掉，逐字信息在这里就被抹平了。
                isWordTimed(trimmed, tags) -> trimmed
                else -> {
                    val text = TIME_TAG.replace(trimmed, "").replace(QRC_TUPLE, "").trim()
                    if (text.isEmpty()) null else tags.first().value + text
                }
            }
        }.joinToString("\n")
    }

    /** 最后一个时间标签之前是否已经出现文字（区分逐字行与「一句挂多个时间」）。 */
    private fun isWordTimed(line: String, tags: List<MatchResult>): Boolean {
        if (tags.size < 2) return false
        for (i in 0 until tags.size - 1) {
            val from = tags[i].range.last + 1
            val to = tags[i + 1].range.first
            if (from < to && line.substring(from, to).isNotBlank()) return true
        }
        return false
    }

    // ------------------------------------------------------------------
    // 波点（/bd）
    // ------------------------------------------------------------------

    /**
     * 新波点接口的歌曲列表：`data.items`（搜索/歌手作品）、`data.songs`（每日推荐）；
     * 旧 `/bd/api/search` 的 `data` 直接是数组，也兼容兜底。
     */
    internal fun bodianItems(body: String, arrayKey: String = "items"): List<JSONObject> = runCatching {
        val root = JSONObject(body)
        val array = root.optJSONObject("data")?.optJSONArray(arrayKey)
            ?: root.optJSONArray("data")
            ?: return@runCatching emptyList()
        (0 until array.length()).mapNotNull { array.optJSONObject(it) }
    }.getOrDefault(emptyList())

    fun bodianSongs(body: String, arrayKey: String = "items"): List<Song> =
        bodianItems(body, arrayKey).mapNotNull { song(it, OnlinePlatform.BODIAN) }

    /**
     * 各音源刷歌推荐流：`data.tracks`，字段统一成 Track（QQ/网易/汽水），
     * 酷狗仍是 hash + platformData，波点是 `artworkUrl` + `title`。
     * 全局 `code` 非 0/200 或没有 `tracks` 数组时返回 null，交给调用方跳过这一个音源。
     */
    fun personalizedFeed(body: String, platform: OnlinePlatform): PersonalizedFeedPage? = runCatching {
        val root = JSONObject(body)
        val code = if (root.has("code")) root.optInt("code", -1) else 200
        if (code != 0 && code != 200) return@runCatching null
        val data = root.optJSONObject("data") ?: return@runCatching null
        val array = data.optJSONArray("tracks") ?: return@runCatching null
        val tracks = (0 until array.length()).mapNotNull { index ->
            val obj = array.optJSONObject(index) ?: return@mapNotNull null
            when (platform) {
                OnlinePlatform.KUGOU, OnlinePlatform.KUGOU_CONCEPT -> kugouSong(obj, platform)
                else -> song(obj, platform)
            }
        }
        val next = data.optInt("next_session", 0)
        PersonalizedFeedPage(
            tracks = tracks,
            nextSession = if (next > 0) next else 1,
            hasMore = data.optBoolean("has_more", tracks.isNotEmpty()),
        )
    }.getOrNull()

    /**
     * `/bd/api/lyrics` → 逐字 LRC，没有逐字时退回整句 LRC。
     * 新波点的 `wordTimedLyrics` 与酷狗同为 KRC 行格式，复用 [kugouWordToLrc]；
     * 新接口原始响应还带一份 `lrcx`（`[mm:ss.xxx]<偏移,时长>字` 格式），
     * 作为 `originalLrc` / `lrc` 都缺失时的整句兜底，避免把有词的歌当无词。
     */
    fun bodianLyrics(body: String): String? = bodianLyricBundle(body)?.lrc

    fun bodianLyricBundle(body: String): OnlineLyrics? = runCatching {
        val data = JSONObject(body).optJSONObject("data") ?: return@runCatching null
        val word = data.optString("wordTimedLyrics")
        val converted = if (word.isNotBlank()) kugouWordToLrc(word) else ""
        val plain = listOf(
            data.optString("originalLrc"),
            data.optString("lrc"),
            lrcxToLrc(data.optString("lrcx")),
        ).firstOrNull { it.isNotBlank() }.orEmpty()
        val original = preferCompleteLyric(converted, plain) ?: return@runCatching null
        OnlineLyrics(
            lrc = original,
            translationLrc = data.optString("translationLrc").takeIf { it.isNotBlank() },
            romanLrc = data.optString("romanLrc").takeIf { it.isNotBlank() },
        )
    }.getOrNull()

    /**
     * `/qs/api/lyric` → 汽水歌词。
     * 后端会同时返回 `content`（正文）、`translationLrc`（外语翻译）和可选的
     * `romanLrc`；如果旧后端只带原始 `translations`（`{"cn":"[mm:ss.xx]..."}`），
     * 这里也直接解析，免得升级先后顺序不同导致翻译丢失。
     */
    fun qishuiLyricBundle(body: String): OnlineLyrics? = runCatching {
        val data = JSONObject(body).optJSONObject("data") ?: return@runCatching null
        val lrc = data.optString("content")
        if (lrc.isBlank()) return@runCatching null
        var translation = data.optString("translationLrc").takeIf { it.isNotBlank() }
        var roman = data.optString("romanLrc").takeIf { it.isNotBlank() }
        if (translation == null || roman == null) {
            val rawTranslations = data.opt("translations")
            val map = when (rawTranslations) {
                is JSONObject -> rawTranslations
                is String -> if (rawTranslations.isBlank()) null else runCatching { JSONObject(rawTranslations) }.getOrNull()
                else -> null
            }
            if (map != null) {
                if (translation == null) {
                    translation = listOf("cn", "zh", "zh-CN", "zh_cn", "zh-Hans", "zh-Hant")
                        .asSequence()
                        .map { map.optString(it) }
                        .firstOrNull { it.isNotBlank() }
                }
                if (roman == null) {
                    roman = listOf("roma", "roman", "romaji", "romanization", "pinyin")
                        .asSequence()
                        .map { map.optString(it) }
                        .firstOrNull { it.isNotBlank() }
                }
            }
        }
        OnlineLyrics(lrc = lrc, translationLrc = translation, romanLrc = roman)
    }.getOrNull()

    // ------------------------------------------------------------------
    // 酷狗（/kugou、/kg）
    // ------------------------------------------------------------------

    /**
     * 酷狗歌曲：`id` 存 `hash-album_audio_id-album_id`，播放与歌词都靠它还原参数；
     * `data` 下搜索是 `items`、每日推荐是 `songs`。
     */
    fun kugouSongs(body: String, platform: OnlinePlatform, arrayKey: String): List<Song> = runCatching {
        val array = JSONObject(body).optJSONObject("data")?.optJSONArray(arrayKey)
            ?: return@runCatching emptyList()
        (0 until array.length()).mapNotNull { index ->
            kugouSong(array.optJSONObject(index), platform)
        }
    }.getOrDefault(emptyList())

    internal fun kugouSongFields(obj: JSONObject?): SongFields? {
        obj ?: return null
        val platformData = obj.optJSONObject("platformData")
        val hash = obj.optString("remoteId").ifBlank { platformData?.optString("hash").orEmpty() }.trim()
        if (hash.isBlank()) return null
        val albumAudioId = platformData?.optString("album_audio_id").orEmpty().trim()
            .ifBlank { obj.optString("id").trim() }
        val albumId = platformData?.optString("album_id").orEmpty().trim()
            .ifBlank { obj.optString("albumId").trim() }
        val cover = obj.optString("artworkUrl").ifBlank { obj.optString("cover") }
            .ifBlank { obj.optString("coverUrl") }
        return SongFields(
            id = KugouTrackCodec.encode(hash, albumAudioId, albumId),
            title = obj.optString("title").ifBlank { obj.optString("name") }.ifBlank { "未命名歌曲" },
            artist = obj.optString("artist").ifBlank { "未知艺术家" },
            album = obj.optString("album"),
            durationMs = obj.optLong("durationMs", 0L),
            coverUrl = url(cover),
            sourceId = hash,
        )
    }

    fun kugouSong(obj: JSONObject?, platform: OnlinePlatform): Song? {
        val fields = kugouSongFields(obj) ?: return null
        return Song(
            id = fields.id,
            title = fields.title,
            artist = fields.artist,
            album = fields.album,
            durationMs = fields.durationMs,
            uri = android.net.Uri.EMPTY,
            albumArtUri = fields.coverUrl?.let { android.net.Uri.parse(it) },
            source = SongSource.ONLINE,
            platform = platform,
            coverUrl = fields.coverUrl,
            sourceId = fields.sourceId,
        )
    }

    /** 酷狗听歌识曲解析出来的纯字段（不碰 android.net.Uri，本地单测可直接验证）。 */
    data class KugouRecognizeTrack(
        val id: String,
        val title: String,
        val artist: String,
        val album: String,
        val durationMs: Long,
        val coverUrl: String?,
        val sourceId: String,
    )

    /**
     * 酷狗听歌识曲（`POST /kugou/api/recognize`）第一首命中 → 曲目字段。
     *
     * 响应 `data.hit` / `data.songs[]`：命中项里 hash 按音质分字段给，取第一个非空的当曲目 hash；
     * `mixsongid` 就是取链要的 album_audio_id，`album_id` 缺省时从 album[0].albumid 兜底。
     * `album` / `authors` 兼容数组与单个对象两种形态（上游两种都会给）。
     */
    fun kugouRecognizeTrack(body: String): KugouRecognizeTrack? = runCatching {
        val data = JSONObject(body).optJSONObject("data") ?: return@runCatching null
        if (!data.optBoolean("hit")) return@runCatching null
        val obj = data.optJSONArray("songs")?.optJSONObject(0) ?: return@runCatching null
        val hash = listOf("hash_128", "hash_320", "hash_flac", "hash_high", "hash_hit")
            .map { obj.optString(it).trim() }
            .firstOrNull { it.isNotBlank() }
            ?: return@runCatching null
        val album = firstObject(obj, "album")
        val albumId = obj.optString("album_id").trim()
            .ifBlank { album?.optString("albumid").orEmpty().trim() }
        val albumAudioId = obj.optString("mixsongid").trim()
        val cover = kugouCoverUrl(album?.optString("img").orEmpty())
        val rawDuration = obj.optLong("timelength_128", 0L).takeIf { it > 0L }
            ?: obj.optLong("timelength_320", 0L).coerceAtLeast(0L)
        KugouRecognizeTrack(
            id = KugouTrackCodec.encode(hash, albumAudioId, albumId),
            title = obj.optString("songname").trim().ifBlank { "未命名歌曲" },
            artist = kugouRecognizeArtist(obj),
            album = album?.optString("albumname").orEmpty().trim(),
            durationMs = kugouDurationMs(rawDuration),
            coverUrl = cover,
            sourceId = hash,
        )
    }.getOrNull()

    /** 酷狗听歌识曲第一首命中 → [Song]（KUGOU 曲目，id 带 hash/album_audio_id/album_id）。 */
    fun kugouRecognizeSong(body: String, platform: OnlinePlatform): Song? {
        val track = kugouRecognizeTrack(body) ?: return null
        return Song(
            id = track.id,
            title = track.title,
            artist = track.artist,
            album = track.album,
            durationMs = track.durationMs,
            uri = android.net.Uri.EMPTY,
            albumArtUri = track.coverUrl?.let { android.net.Uri.parse(it) },
            source = SongSource.ONLINE,
            platform = platform,
            coverUrl = track.coverUrl,
            sourceId = track.sourceId,
        )
    }

    /** `album` / `authors` 上游可能给数组也可能给单个对象：统一取第一个对象。 */
    private fun firstObject(obj: JSONObject, key: String): JSONObject? =
        obj.optJSONArray(key)?.optJSONObject(0) ?: obj.optJSONObject(key)

    /** 酷狗封面 img 里的 `{size}` 占位符换成 500（与后端取歌封面一致）；不是 http 地址则丢弃。 */
    private fun kugouCoverUrl(raw: String): String? {
        val filled = raw.trim().replace("{size}", "500")
        if (filled.isBlank()) return null
        return url(filled)
    }

    /** 识曲歌手：singername 优先，其次 author_name，再退 authors[]；多个用「、」连起来。 */
    private fun kugouRecognizeArtist(obj: JSONObject): String {
        val single = obj.optString("singername").trim().ifBlank { obj.optString("author_name").trim() }
        if (single.isNotBlank()) return single
        val names = obj.optJSONArray("authors")?.let { array ->
            (0 until array.length()).mapNotNull { index ->
                array.optJSONObject(index)?.optString("author_name").orEmpty().trim().takeIf { it.isNotBlank() }
            }
        } ?: listOfNotNull(
            obj.optJSONObject("authors")?.optString("author_name").orEmpty().trim().takeIf { it.isNotBlank() },
        )
        return names.joinToString("、").ifBlank { "未知艺术家" }
    }

    /** 识曲给的时长单位没写明（秒或毫秒都可能）：≥ 10000 按毫秒，否则按秒换算。 */
    private fun kugouDurationMs(raw: Long): Long = when {
        raw <= 0L -> 0L
        raw >= 10_000L -> raw
        else -> raw * 1000L
    }

    /** 酷狗逐字歌词一行：`[行开始ms,行时长ms]` + `<字偏移ms,字时长ms,0>字`。 */
    private val KUGOU_LINE = Regex("^\\[(\\d+),(\\d+)]")
    private val KUGOU_WORD = Regex("<(-?\\d+),(\\d+)(?:,-?\\d+)?>([^<\\[]*)")

    /**
     * 酷狗 `wordTimedLyrics` → App 能吃的逐字 LRC（`[00:00.000]晴[00:00.160]天`）。
     *
     * 时间同样是「行开始 + 字偏移」的绝对毫秒；空白词保留，否则英文会被粘成一个词。
     */
    fun kugouWordToLrc(raw: String): String {
        if (raw.isBlank()) return ""
        val out = StringBuilder()
        raw.lineSequence().forEach { line ->
            val trimmed = line.trim()
            val head = KUGOU_LINE.find(trimmed) ?: return@forEach
            val lineStart = head.groupValues[1].toLongOrNull() ?: return@forEach
            val body = trimmed.substring(head.range.last + 1)
            val words = StringBuilder()
            KUGOU_WORD.findAll(body).forEach { word ->
                val offset = word.groupValues[1].toLongOrNull() ?: 0L
                val text = word.groupValues[3]
                if (text.isNotEmpty()) words.append(lrcTime(lineStart + offset)).append(text)
            }
            if (words.isNotEmpty()) out.append(words).append('\n')
        }
        return out.toString().trimEnd('\n')
    }

    /** `/kugou/api/lyrics`、`/kg/api/lyrics` → 逐字 LRC，没有逐字（或逐字残缺）时退回整句 LRC。 */
    fun kugouLyrics(body: String): String? = kugouLyricBundle(body)?.lrc

    fun kugouLyricBundle(body: String): OnlineLyrics? = runCatching {
        val data = JSONObject(body).optJSONObject("data") ?: return@runCatching null
        val word = data.optString("wordTimedLyrics")
        val converted = if (word.isNotBlank()) kugouWordToLrc(word) else ""
        val original = preferCompleteLyric(converted, data.optString("originalLrc"))
            ?: return@runCatching null
        OnlineLyrics(
            lrc = original,
            translationLrc = data.optString("translationLrc").takeIf { it.isNotBlank() },
            romanLrc = data.optString("romanLrc").takeIf { it.isNotBlank() },
        )
    }.getOrNull()

    // ------------------------------------------------------------------
    // 网易云新接口（/wy/api/lyric/full、/wy/api/recommend/daily）
    // ------------------------------------------------------------------

    /** yrc 一行：`[行开始ms,行时长ms]`。 */
    private val YRC_LINE = Regex("^\\[(\\d+),(\\d+)]")

    /** yrc 里的一个字：`(字开始ms,字时长ms[,0])文字`。第三个数字是可选的，别写死。 */
    private val YRC_WORD = Regex("\\((\\d+),(\\d+)(?:,\\d+)?\\)([^()\\[]*)")

    /**
     * yrc → 逐字 LRC（`[00:28.950]故[00:29.200]事`）。
     *
     * 逐字歌词本来只有 QQ 音源有，网易云只给整句，所以歌词页一直不能对网易云做
     * 逐字扫光。后端 `/wy/api/lyric/full?word=1` 拿到了上游的 yrc，
     * 这里转成 App 已经能吃的那套逐字 LRC，后面 [com.am.music.data.lyrics.LrcParser]
     * 和扫光逻辑一行都不用改。
     *
     * 网易云 yrc 的括号里是**绝对毫秒**（和行头 `[行开始ms,行时长ms]` 同一时间基准），
     * 不是相对行首的偏移：`[26380,4210](26380,350,0)那(26730,300,0)年`。
     * 实测末行 `[280520,3570]` 结束在 284090ms，与返回音频 time=284096ms 完全对应。
     * 之前再叠加一次 lineStart 会把整首时间轴按行首时间整体推后，越往后越晚，
     * 歌词便和音频对不齐。这里只在首字时间早于行首时按相对格式补行首，兼容旧变体。
     * 对不上的行（没有行头、没有字）直接丢，宁可退回整句也不要给出错位的时间轴。
     */
    fun yrcToWordLrc(yrc: String): String {
        if (yrc.isBlank()) return ""
        val out = StringBuilder()
        yrc.lineSequence().forEach { raw ->
            val line = raw.trim()
            val head = YRC_LINE.find(line) ?: return@forEach
            val lineStart = head.groupValues[1].toLongOrNull() ?: return@forEach
            val body = line.substring(head.range.last + 1)
            val tokens = YRC_WORD.findAll(body).mapNotNull { word ->
                val time = word.groupValues[1].toLongOrNull() ?: return@mapNotNull null
                val text = word.groupValues[3]
                if (text.isBlank()) null else time to text
            }.toList()
            if (tokens.isEmpty()) return@forEach
            val relative = tokens.first().first < lineStart
            val base = if (relative) lineStart else 0L
            val words = StringBuilder()
            tokens.forEach { (time, text) ->
                words.append(lrcTime(base + time)).append(text)
            }
            if (words.isNotEmpty()) out.append(words).append('\n')
        }
        return out.toString().trimEnd('\n')
    }

    private fun lrcTime(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        return String.format(
            Locale.US,
            "[%02d:%02d.%03d]",
            safe / 60_000,
            (safe % 60_000) / 1000,
            safe % 1000,
        )
    }

    private val LRCX_LINE = Regex("^\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?](.*)$")
    private val LRCX_WORD = Regex("<[^>]*>")

    /**
     * 波点 `lrcx` → 整句 LRC。`lrcx` 是 `[mm:ss.xxx]<字偏移,字时长>字` 的逐字格式，
     * 这里只剥掉字级标签保留行级时间，作为 originalLrc / lrc 缺失时的最后兜底。
     */
    fun lrcxToLrc(raw: String): String {
        if (raw.isBlank()) return ""
        val out = StringBuilder()
        raw.lineSequence().forEach { line ->
            val trimmed = line.trim()
            val m = LRCX_LINE.find(trimmed) ?: return@forEach
            val minutes = m.groupValues[1].toLongOrNull() ?: return@forEach
            val seconds = m.groupValues[2].toLongOrNull() ?: return@forEach
            val fraction = when (val digits = m.groupValues[3]) {
                "" -> 0L
                else -> digits.toLongOrNull()?.times(
                    when (digits.length) {
                        1 -> 100L
                        2 -> 10L
                        else -> 1L
                    },
                ) ?: 0L
            }
            val text = LRCX_WORD.replace(m.groupValues[4], "").trim()
            if (text.isEmpty()) return@forEach
            out.append(lrcTime(minutes * 60_000L + seconds * 1_000L + fraction)).append(text).append('\n')
        }
        return out.toString().trimEnd('\n')
    }

    private fun lyricLineCount(text: String): Int =
        text.lineSequence().count { it.isNotBlank() }

    /**
     * 逐字时间轴与整句 LRC 二选一：逐字为空时用整句；逐字明显残缺（不到整句一半行数，
     * 例如只给了副歌的 yrc / wordTimedLyrics）时也退回整句，宁可整句显示也不要只显示几行。
     */
    private fun preferCompleteLyric(wordTimed: String, plain: String): String? {
        val word = wordTimed.trim()
        val plainText = plain.trim()
        if (word.isEmpty()) return plainText.ifEmpty { null }
        if (plainText.isNotEmpty()) {
            val wordLines = lyricLineCount(word)
            val plainLines = lyricLineCount(plainText)
            if (plainLines >= 4 && wordLines * 2 < plainLines) return plainText
        }
        return word
    }

    /**
     * `/wy/api/lyric/full` → 歌词文本。
     *
     * 有逐字就用转换后的逐字 LRC，没有就退回上游整句 LRC（`has_word=false` 是常态，
     * 老歌、纯音乐都可能没有）。两者都空时返回 null，让调用方回落旧接口。
     */
    fun neteaseLyricFull(body: String): String? = neteaseLyricBundle(body)?.lrc

    fun neteaseLyricBundle(body: String): OnlineLyrics? = runCatching {
        val data = JSONObject(body).optJSONObject("data") ?: return@runCatching null
        val lrc = data.optString("lrc")
        val yrc = data.optString("yrc")
        val original = if (data.optBoolean("has_word") && yrc.isNotBlank()) {
            val converted = yrcToWordLrc(yrc)
            preferCompleteLyric(converted, lrc)
        } else {
            lrc.takeIf { it.isNotBlank() }
        } ?: return@runCatching null
        OnlineLyrics(
            lrc = original,
            translationLrc = data.optString("tlyric").takeIf { it.isNotBlank() },
            romanLrc = data.optString("romalrc").takeIf { it.isNotBlank() },
        )
    }.getOrNull()

    /** `/wy/api/recommend/daily` → Song：data 就是 trackOut 数组，与搜索结果同一口径。 */
    fun neteaseDaily(body: String): List<Song> = runCatching {
        val array = JSONObject(body).optJSONArray("data") ?: return emptyList()
        (0 until array.length()).mapNotNull { index ->
            song(array.optJSONObject(index), OnlinePlatform.NETEASE)
        }
    }.getOrDefault(emptyList())

    // ------------------------------------------------------------------
    // QQ 新接口（/qq/api/similar、/qq/api/wiki）
    // ------------------------------------------------------------------

    /**
     * `/qq/api/similar?songid=` → Song 列表。
     *
     * 新接口回的是和搜索完全一样的歌曲对象（`id` 就是 songmid，`artist`/`album`/
     * `duration` 秒、`cover` 1500×1500），所以直接复用 [song]，不用再拼 albummid。
     * 旧接口那套 `{mid,singer,interval,albummid}` 的解析留在 [similarSong] 里做兜底。
     */
    fun qqSimilar(body: String): List<Song> = runCatching {
        val array = JSONObject(body).optJSONArray("data") ?: return emptyList()
        (0 until array.length()).mapNotNull { index ->
            song(array.optJSONObject(index), OnlinePlatform.QQ)
        }
    }.getOrDefault(emptyList())

    /**
     * `/qq/api/wiki?mid=` → 歌曲资料。
     *
     * 只有 `desc`（简介）、`album`（专辑）和可选的 `authors`（词/曲/制作）是稳定字段，
     * 其余随上游变；`wiki_url` 空表示这首没有独立词条，不影响这里出资料。
     */
    fun qqWikiFacts(data: JSONObject, song: Song): SongFacts {
        val rows = buildList {
            data.optString("album").takeIf { it.isNotBlank() }?.let { add("专辑" to it) }
            val authors = data.optJSONObject("authors")
            if (authors != null) {
                authors.keys().forEach { key ->
                    val value = authors.optString(key)
                    if (key.isNotBlank() && value.isNotBlank()) add(key to value)
                }
            }
        }
        return SongFacts(
            title = data.optString("name").ifBlank { song.title },
            rows = rows,
            desc = data.optString("desc").takeIf { it.isNotBlank() },
        )
    }

    /** 新百科拿到的内容是否值得展示（没名字没简介就等于空壳，交给旧接口）。 */
    fun qqWikiHasContent(body: String): Boolean = runCatching {
        val data = JSONObject(body).optJSONObject("data") ?: return false
        data.optString("desc").isNotBlank() || data.optString("name").isNotBlank()
    }.getOrDefault(false)

    // ------------------------------------------------------------------
    // 统一音质探测（/api/quality/probe）
    // ------------------------------------------------------------------

    /**
     * 跨音源真实音质探测：`data.results[0]` → 各档的实测码率与体积。
     *
     * 服务端已经把 QQ / 网易 / 波点 / 汽水四家的口径拉平，客户端不再自己算：
     * `available` 是「整首、码率达到门槛」，`playable` 是「能出声」，`trial` 是「只有试听」。
     * 单首失败时 `error` 非空，这里直接当没探到。
     */
    fun qualityReport(body: String): QualityReport? = runCatching {
        val root = JSONObject(body)
        val data = root.optJSONObject("data") ?: return null
        val result = data.optJSONArray("results")?.optJSONObject(0) ?: return null
        result.optString("error").takeIf { it.isNotBlank() }?.let { return null }

        val array = result.optJSONArray("qualities") ?: return null
        val tiers = (0 until array.length()).mapNotNull { index ->
            val obj = array.optJSONObject(index) ?: return@mapNotNull null
            val quality = obj.optString("quality")
            if (quality.isBlank()) return@mapNotNull null
            QualityTier(
                quality = quality,
                label = obj.optString("label").ifBlank { quality },
                ext = obj.optString("ext"),
                available = obj.optBoolean("available"),
                playable = obj.optBoolean("playable"),
                trial = obj.optBoolean("trial"),
                bitrate = obj.optInt("bitrate"),
                size = obj.optLong("size"),
                native = obj.optString("native").takeIf { it.isNotBlank() },
                note = obj.optString("note").takeIf { it.isNotBlank() },
            )
        }
        QualityReport(
            tiers = tiers,
            best = result.optString("best"),
            playable = result.optBoolean("playable", true),
            note = result.optString("note").takeIf { it.isNotBlank() },
        )
    }.getOrNull()

    /**
     * `/qq/api/song?mid=` → 数字 songid。
     *
     * 相似歌曲只认数字 id，而 Song.id 存的是 songmid；歌单/搜索里的曲目不一定带
     * `extra.song_id`，所以缺的时候用详情接口补一次，再拿它去查相似。
     */
    fun qqSongId(body: String): String? = runCatching {
        val data = JSONObject(body).optJSONObject("data") ?: return null
        data.optJSONObject("extra")?.optString("song_id")?.takeIf { it.isNotBlank() }
            ?: data.optString("song_id").takeIf { it.isNotBlank() }
    }.getOrNull()

    // ------------------------------------------------------------------
    // 歌曲高潮点（/qq|wy|kg|bd|qs/api/climax）
    // ------------------------------------------------------------------

    /**
     * 各音源统一返回 `{code:0|200, data:{startMs, endMs}}`。
     * 汽水只有起唱点时 `endMs` 缺省，记成 tentative，由进度条按保守长度呈现；
     * 其余没有合法起点或非 0/200 的响应一律当作没有高潮信息。
     */
    fun chorus(body: String): SongChorus? = runCatching {
        val root = JSONObject(body)
        val code = root.optInt("code", -1)
        if (code != 0 && code != 200) return@runCatching null
        val data = root.optJSONObject("data") ?: return@runCatching null
        val startMs = data.optLong("startMs", 0L)
        if (startMs <= 0L) return@runCatching null
        val endMs = data.optLong("endMs", 0L)
        SongChorus(
            main = if (endMs > startMs) {
                ChorusSpan(startMs = startMs, endMs = endMs)
            } else {
                ChorusSpan(startMs = startMs, tentative = true)
            },
        )
    }.getOrNull()
}
