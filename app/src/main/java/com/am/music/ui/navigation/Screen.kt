package com.am.music.ui.navigation

sealed class Screen(val route: String) {
    /**
     * 真正拿去 navigate 的地址。
     * 绝大多数页面就是 [route]；带可选参数的页面（歌手搜索）在这里给一份「全默认」的写法，
     * 否则把带 `{q}` 占位的模板串交给导航器，参数会被当成字面量塞进去。
     */
    open val navRoute: String get() = route

    data object Local : Screen("local")
    data object Playlists : Screen("playlists")
    data object Online : Screen("online")
    data object Ranking : Screen("ranking")
    data object Player : Screen("player")
    data object LyricMv : Screen("lyric-mv")
    data object LyricCard : Screen("lyric-card")
    data object Queue : Screen("queue")
    data object Settings : Screen("settings")
    data object Account : Screen("account")
    /** 主页设置：资料 / 隐私 / 云同步 / 退出，统一收在这一页（0.7.81）。 */
    data object ProfileSettings : Screen("profile-settings")
    data object Friends : Screen("friends")
    data object ListenTogether : Screen("listen-together")
    /** 影视（AniCh 番剧）：首页 / 详情 / 播放。 */
    data object Video : Screen("video")
    data object VideoDetail : Screen("video/detail/{bangumiId}") {
        fun routeFor(bangumiId: Int) = "video/detail/$bangumiId"
    }
    data object VideoPlayer : Screen("video/play/{bangumiId}/{episode}") {
        fun routeFor(bangumiId: Int, episode: Int) = "video/play/$bangumiId/$episode"
    }
    /** 漫画小说：首页 / 书籍详情 / 阅读器（小说正文或漫画翻页）。 */
    data object Reading : Screen("reading")
    data object BookDetail : Screen("reading/book/{source}/{bookId}") {
        fun routeFor(source: String, bookId: String): String =
            "reading/book/${android.net.Uri.encode(source)}/${android.net.Uri.encode(bookId)}"
    }
    data object BookReader : Screen("reading/read/{source}/{bookId}/{chapterId}") {
        fun routeFor(source: String, bookId: String, chapterId: String): String =
            "reading/read/${android.net.Uri.encode(source)}/${android.net.Uri.encode(bookId)}/${android.net.Uri.encode(chapterId)}"
    }
    data object Recognize : Screen("recognize")
    data object Messages : Screen("messages")
    /** 他人主页：username 是唯一稳定的对外标识（uid 不暴露给客户端路由）。 */
    data object UserProfile : Screen("profile/{username}") {
        fun routeFor(username: String) = "profile/${android.net.Uri.encode(username)}"
    }
    data object Chat : Screen("chat/{username}") {
        fun routeFor(username: String) = "chat/${android.net.Uri.encode(username)}"
    }
    data object Favorites : Screen("favorites")
    data object Recent : Screen("recent")
    data object ListeningStats : Screen("listening-stats")
    /** 回忆坐标：单曲的首次播放、累计次数、红心时间、常听时段等。 */
    data object MemoryCoordinates : Screen("memory?key={key}") {
        override val navRoute: String get() = routeFor()
        fun routeFor(songKey: String = ""): String =
            "memory?key=${android.net.Uri.encode(songKey)}"
    }
    data object LyricsCache : Screen("lyrics-cache")
    data object PlaylistDetail : Screen("playlist/{playlistId}") {
        fun routeFor(playlistId: Long) = "playlist/$playlistId"
    }
    data object AddSongs : Screen("playlist/{playlistId}/add") {
        fun routeFor(playlistId: Long) = "playlist/$playlistId/add"
    }
    /**
     * 歌手主页：platform 是音源 key（qq / netease），artistId 是该源自己的歌手标识
     * （QQ 是 singer_mid 字符串，网易云是数字 id）。name 只为给首帧占位和
     * 「QQ 歌曲接口偶尔漏 artist」时兜底，不作为身份。
     */
    data object Artist : Screen("artist/{platform}/{artistId}?name={name}") {
        fun routeFor(platform: String, artistId: String, name: String): String =
            "artist/$platform/${android.net.Uri.encode(artistId)}?name=${android.net.Uri.encode(name)}"
    }
    /** 歌手搜索：从侧边栏进来 q 为空；点歌里的歌手名进来带着名字，能唯一定位就直接进主页。 */
    data object ArtistSearch : Screen("artist-search?q={q}&platform={platform}") {
        override val navRoute: String get() = routeFor()

        fun routeFor(q: String = "", platform: String = ""): String =
            "artist-search?q=${android.net.Uri.encode(q)}&platform=${android.net.Uri.encode(platform)}"
    }
}