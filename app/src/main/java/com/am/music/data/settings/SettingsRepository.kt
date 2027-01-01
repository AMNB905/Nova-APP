package com.am.music.data.settings

import android.content.Context
import com.am.music.data.playlist.PlaylistOrder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 音质档位，取值范围与后端 qq/api/url、wy/api/url 的 quality 参数一致：
 * auto / flac / 320 / 128 / aac。
 * 只保留四档，避免设置页堆砌选项——「简洁」优先。
 */
enum class AudioQuality(val value: String, val label: String, val note: String) {
    AUTO("auto", "自动", "音源给什么用什么，不行就降档"),
    LOSSLESS("flac", "无损", "FLAC 原声，体积与流量最大"),
    HIGH("320", "高品", "320K，音质与流量均衡"),
    STANDARD("128", "标准", "128K，最省流量");

    companion object {
        fun fromValue(value: String?): AudioQuality =
            entries.firstOrNull { it.value == value } ?: AUTO
    }
}

enum class ThemeMode(val label: String) {
    SYSTEM("跟随系统"),
    LIGHT("浅色"),
    DARK("深色");

    companion object {
        fun fromName(name: String?): ThemeMode =
            entries.firstOrNull { it.name == name } ?: SYSTEM
    }
}

/** 极简设置：只持久化真正影响体验的两项，其余走默认。 */
class SettingsRepository(context: Context) {

    private val prefs = context.getSharedPreferences("ammusic_settings", Context.MODE_PRIVATE)

    private val _quality = MutableStateFlow(
        AudioQuality.fromValue(prefs.getString(KEY_QUALITY, null))
    )
    val quality: StateFlow<AudioQuality> = _quality.asStateFlow()

    private val _themeMode = MutableStateFlow(
        ThemeMode.fromName(prefs.getString(KEY_THEME, null))
    )
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    /** App 主题色（ARGB）：0 = 默认黑白，不染任何颜色。 */
    private val _accentColor = MutableStateFlow(prefs.getInt(KEY_ACCENT, 0))
    val accentColor: StateFlow<Int> = _accentColor.asStateFlow()

    /**
     * 默认独占音频焦点：别人一出声（导航播报、来电、另一个音乐 App）本 App 自动让路。
     * 打开这一项就是「与其他应用同时播放」：请求焦点时不再是强制独占，两路声音可以并存。
     */
    private val _mixWithOthers = MutableStateFlow(prefs.getBoolean(KEY_MIX, false))
    val mixWithOthers: StateFlow<Boolean> = _mixWithOthers.asStateFlow()

    /** 歌单排序：true = 最新加入的歌曲排最上面（toggle 时整体按加入时间重排一次）。 */
    private val _playlistNewestFirst = MutableStateFlow(prefs.getBoolean(KEY_PLAYLIST_NEWEST_FIRST, false))
    val playlistNewestFirst: StateFlow<Boolean> = _playlistNewestFirst.asStateFlow()

    /** 我喜欢的「新加入在上 / 在下」：默认在上（旧行为就是按加入时间倒序展示）。 */
    private val _favoritesNewestFirst = MutableStateFlow(prefs.getBoolean(KEY_FAVORITES_NEWEST_FIRST, true))
    val favoritesNewestFirst: StateFlow<Boolean> = _favoritesNewestFirst.asStateFlow()

    /**
     * 0.7.33 省流模式：开启后不主动加载任何在线图片（封面/头像/横幅全部空着），
     * 本地文件图片不受影响；音频流照常。Coil 全局拦截器 + CoverCache 预热双闸。
     */
    private val _dataSaver = MutableStateFlow(prefs.getBoolean(KEY_DATA_SAVER, false))
    val dataSaver: StateFlow<Boolean> = _dataSaver.asStateFlow()

    /** 播放服务在建播放器时要同步读一次当前值。 */
    val mixWithOthersValue: Boolean
        get() = _mixWithOthers.value

    /**
     * 音效（均衡器 / 低音增强）。
     *
     * 存在这里而不是播放服务里：界面要能读到当前曲线画滑块，服务要能读到同一份去挂效果，
     * 中间靠这条 StateFlow 广播，改一次全链路立即生效（不用重启播放）。
     */
    private val _soundEffect = MutableStateFlow(
        SoundEffectProfile.restore(
            enabled = prefs.getBoolean(KEY_SOUND_ON, false),
            presetName = prefs.getString(KEY_SOUND_PRESET, null),
            custom = prefs.getString(KEY_SOUND_CUSTOM, null),
            bass = prefs.getInt(KEY_SOUND_BASS, 0),
        )
    )
    val soundEffect: StateFlow<SoundEffectProfile> = _soundEffect.asStateFlow()

    /** 播放服务/引擎同步读取当前音效配置。 */
    val soundEffectValue: SoundEffectProfile
        get() = _soundEffect.value

    /** 歌单页的自定义顺序（Coda LibraryPlaylistOrder）；空 = 默认的新歌单在前。 */
    private val _playlistOrder = MutableStateFlow(
        PlaylistOrder.decode(prefs.getString(KEY_PLAYLIST_ORDER, null))
    )
    val playlistOrder: StateFlow<List<Long>> = _playlistOrder.asStateFlow()

    /** 播放页封面是否走 3D（分层 + 传感器倾斜）。关掉就画平面封面。 */
    private val _cover3D = MutableStateFlow(prefs.getBoolean(KEY_COVER_3D, true))
    val cover3D: StateFlow<Boolean> = _cover3D.asStateFlow()

    /** 歌词页是否显示翻译副行（有翻译时才有内容，默认开启；关掉不改变主歌词版式）。 */
    private val _showLyricTranslation = MutableStateFlow(prefs.getBoolean(KEY_LYRIC_TRANSLATION, true))
    val showLyricTranslation: StateFlow<Boolean> = _showLyricTranslation.asStateFlow()

    /** 小说正文阅读字号（sp）：记忆上次选择，进出章节、重开 App 都沿用。 */
    private val _novelFontSize = MutableStateFlow(
        prefs.getFloat(KEY_NOVEL_FONT_SIZE, DEFAULT_NOVEL_FONT_SIZE)
            .coerceIn(MIN_NOVEL_FONT_SIZE, MAX_NOVEL_FONT_SIZE)
    )
    val novelFontSize: StateFlow<Float> = _novelFontSize.asStateFlow()

    /**
     * 歌单页「最近播放」入口是否显示。
     *
     * 有人把最近播放当隐私（不想让人一眼看到在听什么），也有人嫌它占一格；
     * 默认显示，关掉之后只是把入口从歌单页里摘掉，听歌记录本身照常累积，
     * 哪天想开回来还在。
     */
    private val _recentEntryVisible = MutableStateFlow(prefs.getBoolean(KEY_RECENT_ENTRY, true))
    val recentEntryVisible: StateFlow<Boolean> = _recentEntryVisible.asStateFlow()

    /**
     * 「保存到手机」的目录名（相对 Music/）。
     *
     * 只记相对路径：绝对路径在每台机器上都不同，用户也不需要看到 /storage/emulated/0 这种前缀。
     * 允许带 `/` 做子目录（如 `Nova/收藏`）。
     */
    private val _downloadFolder = MutableStateFlow(
        prefs.getString(KEY_DOWNLOAD_FOLDER, null)?.takeIf { it.isNotBlank() }
            ?: com.am.music.data.download.MediaExporter.DEFAULT_FOLDER,
    )
    val downloadFolder: StateFlow<String> = _downloadFolder.asStateFlow()

    fun setDownloadFolder(value: String) {
        val cleaned = com.am.music.data.download.MediaExporter.folderLabel(value)
        if (_downloadFolder.value == cleaned) return
        _downloadFolder.value = cleaned
        prefs.edit().putString(KEY_DOWNLOAD_FOLDER, cleaned).apply()
    }

    /**
     * 系统媒体岛（各家 ROM 的灵动岛/超级岛/媒体卡片）开关。
     *
     * false（默认）= 跟随系统：播放通知是标准 MediaStyle，系统想顶就顶。
     * true = 关闭：通知退化成普通前台通知（不带 MediaStyle、不挂 sessionToken），
     *        岛没有触发源，留给 App 自己实现；播放能力（MediaSession、蓝牙按键、
     *        锁屏卡片）不受影响。
     */
    private val _hideSystemMediaIsland = MutableStateFlow(prefs.getBoolean(KEY_HIDE_ISLAND, false))
    val hideSystemMediaIsland: StateFlow<Boolean> = _hideSystemMediaIsland.asStateFlow()

    /** 网络层等非 Composable 场景直接同步读取当前音质。 */
    val qualityValue: String
        get() = _quality.value.value

    fun setQuality(quality: AudioQuality) {
        if (_quality.value == quality) return
        _quality.value = quality
        prefs.edit().putString(KEY_QUALITY, quality.value).apply()
    }

    fun setThemeMode(mode: ThemeMode) {
        if (_themeMode.value == mode) return
        _themeMode.value = mode
        prefs.edit().putString(KEY_THEME, mode.name).apply()
    }

    fun setAccentColor(argb: Int) {
        if (_accentColor.value == argb) return
        _accentColor.value = argb
        prefs.edit().putInt(KEY_ACCENT, argb).apply()
    }

    fun setMixWithOthers(value: Boolean) {
        if (_mixWithOthers.value == value) return
        _mixWithOthers.value = value
        prefs.edit().putBoolean(KEY_MIX, value).apply()
    }

    fun setHideSystemMediaIsland(value: Boolean) {
        if (_hideSystemMediaIsland.value == value) return
        _hideSystemMediaIsland.value = value
        prefs.edit().putBoolean(KEY_HIDE_ISLAND, value).apply()
    }

    fun setFavoritesNewestFirst(value: Boolean) {
        _favoritesNewestFirst.value = value
        prefs.edit().putBoolean(KEY_FAVORITES_NEWEST_FIRST, value).apply()
    }

    fun setPlaylistNewestFirst(value: Boolean) {
        _playlistNewestFirst.value = value
        prefs.edit().putBoolean(KEY_PLAYLIST_NEWEST_FIRST, value).apply()
    }

    fun setDataSaver(value: Boolean) {
        _dataSaver.value = value
        prefs.edit().putBoolean(KEY_DATA_SAVER, value).apply()
    }

    fun setShowLyricTranslation(value: Boolean) {
        if (_showLyricTranslation.value == value) return
        _showLyricTranslation.value = value
        prefs.edit().putBoolean(KEY_LYRIC_TRANSLATION, value).apply()
    }

    /** 传 null 恢复默认顺序（新歌单在前）。 */
    fun setPlaylistOrder(ids: List<Long>?) {
        val next = ids.orEmpty()
        if (_playlistOrder.value == next) return
        _playlistOrder.value = next
        prefs.edit().putString(KEY_PLAYLIST_ORDER, PlaylistOrder.encode(next)).apply()
    }

    fun setCover3D(value: Boolean) {
        if (_cover3D.value == value) return
        _cover3D.value = value
        prefs.edit().putBoolean(KEY_COVER_3D, value).apply()
    }

    fun setRecentEntryVisible(value: Boolean) {
        if (_recentEntryVisible.value == value) return
        _recentEntryVisible.value = value
        prefs.edit().putBoolean(KEY_RECENT_ENTRY, value).apply()
    }

    fun setNovelFontSize(value: Float) {
        val next = value.coerceIn(MIN_NOVEL_FONT_SIZE, MAX_NOVEL_FONT_SIZE)
        if (_novelFontSize.value == next) return
        _novelFontSize.value = next
        prefs.edit().putFloat(KEY_NOVEL_FONT_SIZE, next).apply()
    }

    fun setSoundEffect(profile: SoundEffectProfile) {
        if (_soundEffect.value == profile) return
        previewSoundEffect(profile)
        prefs.edit()
            .putBoolean(KEY_SOUND_ON, profile.enabled)
            .putString(KEY_SOUND_PRESET, profile.preset.name)
            .putString(KEY_SOUND_CUSTOM, profile.custom.joinToString(","))
            .putInt(KEY_SOUND_BASS, profile.bassBoost)
            .apply()
    }

    /**
     * 只推给引擎试听，不落盘。
     *
     * 拖曲线时每帧都会调，每帧写一次 SharedPreferences 会掉帧；松手再 [setSoundEffect] 落盘。
     */
    fun previewSoundEffect(profile: SoundEffectProfile) {
        if (_soundEffect.value == profile) return
        _soundEffect.value = profile
    }

    private companion object {
        const val KEY_QUALITY = "audio_quality"
        const val KEY_THEME = "theme_mode"
        const val KEY_MIX = "mix_with_others"
        const val KEY_HIDE_ISLAND = "hide_system_media_island"
        const val KEY_PLAYLIST_NEWEST_FIRST = "playlist_newest_first"
        const val KEY_FAVORITES_NEWEST_FIRST = "favorites_newest_first"
        const val KEY_DATA_SAVER = "data_saver"
        const val KEY_ACCENT = "theme_accent"
        const val KEY_PLAYLIST_ORDER = "library_playlist_order"
        const val KEY_COVER_3D = "player_cover_3d"
        const val KEY_LYRIC_TRANSLATION = "lyric_translation_visible"
        const val KEY_RECENT_ENTRY = "recent_entry_visible"
        const val KEY_SOUND_ON = "sound_effect_enabled"
        const val KEY_SOUND_PRESET = "sound_effect_preset"
        const val KEY_SOUND_CUSTOM = "sound_effect_custom"
        const val KEY_SOUND_BASS = "sound_effect_bass"
        const val KEY_DOWNLOAD_FOLDER = "download_folder"
        const val KEY_NOVEL_FONT_SIZE = "novel_font_size"
        const val DEFAULT_NOVEL_FONT_SIZE = 18f
        const val MIN_NOVEL_FONT_SIZE = 14f
        const val MAX_NOVEL_FONT_SIZE = 30f
    }
}
