package com.am.music.data.online

import com.am.music.data.security.Secrets

/**
 * 接口路径短 ID → 真实路径。
 *
 * 路径表加密在 [Secrets] 里（dex 中不出现明文路径），各端点客户端统一从这里取，
 * 不再各自碰路径表。
 */
internal fun apiPath(id: String): String = Secrets.path(id)
