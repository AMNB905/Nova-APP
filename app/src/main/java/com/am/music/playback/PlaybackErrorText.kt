package com.am.music.playback

import androidx.media3.common.PlaybackException
import androidx.media3.datasource.HttpDataSource

/**
 * 播放错误的文案组装：纯函数、无副作用，从 [PlaybackManager] 抽出来，
 * 便于单独测试，也让播放器主类少一点「怎么说人话」的负担。
 */

/** 把 [PlaybackException] 翻译成一句人能看懂的短句。 */
internal fun playbackErrorDetail(error: PlaybackException): String {
    val chain = generateSequence(error as Throwable?) { it.cause }.toList()
    chain.filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
        .firstOrNull()?.let { return "服务器返回 ${it.responseCode}" }
    return when (error.errorCode) {
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED -> "解码器启动失败"
        PlaybackException.ERROR_CODE_DECODING_FAILED -> "解码失败"
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED -> "音频文件损坏"
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED -> "音频格式读不出来"
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> "连不上音频服务器"
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "音频服务器超时"
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "音频地址无效"
        PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED -> "音频输出打不开"
        else -> chain.lastOrNull { !it.message.isNullOrBlank() }?.message?.take(40)
            ?: error.errorCodeName
    }
}

/**
 * 放弃时给用户的一句话，带上真实原因：用户报「放不出来」时，
 * 只有「网络不稳」这种笼统说法是查不下去的，写明错误细节一眼就知道查哪儿。
 */
internal fun giveUpMessage(reason: String, detail: String?): String {
    return if (detail.isNullOrBlank()) {
        "$reason，这首暂时放不出来，可以先听别的"
    } else {
        "$reason（$detail），这首暂时放不出来，可以先听别的"
    }
}
