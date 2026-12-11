package com.am.music.ui.navigation

sealed class Screen(val route: String) {
    data object Local : Screen("local")
    data object Playlists : Screen("playlists")
    data object Online : Screen("online")
    data object Ranking : Screen("ranking")
    data object Player : Screen("player")
    data object Queue : Screen("queue")
    data object Settings : Screen("settings")
    data object Account : Screen("account")
    /** 主页设置：资料 / 隐私 / 云同步 / 退出，统一收在这一页（0.7.81）。 */
    data object ProfileSettings : Screen("profile-settings")
    data object Friends : Screen("friends")
    data object ListenTogether : Screen("listen-together")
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
    data object LyricsCache : Screen("lyrics-cache")
    data object PlaylistDetail : Screen("playlist/{playlistId}") {
        fun routeFor(playlistId: Long) = "playlist/$playlistId"
    }
    data object AddSongs : Screen("playlist/{playlistId}/add") {
        fun routeFor(playlistId: Long) = "playlist/$playlistId/add"
    }
}