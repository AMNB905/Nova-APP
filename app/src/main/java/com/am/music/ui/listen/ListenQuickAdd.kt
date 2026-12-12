package com.am.music.ui.listen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.am.music.AppContainer
import com.am.music.data.account.ListenRoom
import com.am.music.data.model.Song
import com.am.music.playback.PlaybackNotice
import kotlinx.coroutines.launch

/**
 * 当前房间（不在房间里就是 null）。
 *
 * 「不在一起听页面也想加歌」的入口到处都要判断这个，统一放一处，
 * 免得每个列表各写一遍 collect。
 */
@Composable
fun rememberListenRoom(container: AppContainer): ListenRoom? =
    container.accountManager.listenRoom.collectAsStateWithLifecycle().value

/**
 * 快捷加歌：把任意列表里选的歌塞进当前房间队列。
 *
 * 口径和「加歌」弹窗完全一致：先乐观挂到队尾（队列长度、空房第一首当场开播都立刻成立），
 * 再逐首打接口；有失败就重新拉一次房间真值，最后戳一次同步让空房间那首马上响。
 * 不在房间里返回 null，调用方据此决定要不要显示入口。
 */
@Composable
fun rememberListenQuickAdd(container: AppContainer): ((List<Song>) -> Unit)? {
    val room = rememberListenRoom(container) ?: return null
    val scope = rememberCoroutineScope()
    return remember(room.code, room.name, scope) {
        { songs: List<Song> ->
            if (songs.isNotEmpty()) {
                container.accountManager.optimisticQueueAppend(room.code, songs)
                PlaybackNotice.brief("已加入「${room.name}」队列 ${songs.size} 首")
                scope.launch {
                    var ok = 0
                    for (song in songs) {
                        if (runCatching { container.accountManager.listenAddSong(room.code, song) }.isSuccess) ok++
                    }
                    // 有失败的就按服务端真值重新对齐，别让乐观的队列留在那儿骗人
                    if (ok != songs.size) runCatching { container.accountManager.listenState(room.code) }
                    container.listenSync.pokeNow()
                }
            }
        }
    }
}
