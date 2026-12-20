package com.am.music.ui.player.lyricmv

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricMvModelsTest {

    private fun manifestEffects(): JSONArray = JSONArray().apply {
        put(
            JSONObject()
                .put("id", "classic")
                .put("label", "Luminous")
                .put("labelZh", "流光")
                .put("group", "motion")
                .put("groupZh", "动效")
                .put("description", "经典流光")
                .put("size", 23000)
                .put("sha256", "aaa")
                .put("preview", "https://music.xiaorou.top/mv/previews/classic.jpg")
                .put("cached", true)
                .put("loaded", true)
                .put("active", true)
                .put("status", "loaded"),
        )
        put(
            JSONObject()
                .put("id", "hanabi")
                .put("label", "Fireworks")
                .put("labelZh", "花火")
                .put("group", "scene")
                .put("groupZh", "场景")
                .put("description", "烟花绽放")
                .put("size", 25000)
                .put("sha256", "bbb")
                .put("preview", "https://music.xiaorou.top/mv/previews/hanabi.jpg")
                .put("cached", false)
                .put("loaded", false)
                .put("active", false)
                .put("status", "idle"),
        )
    }

    @Test
    fun readyEventPopulatesEffectsAndMetadata() {
        val event = JSONObject()
            .put("type", "ready")
            .put("effect", "classic")
            .put("manifestVersion", "2.0.0")
            .put("effects", manifestEffects())
            .put(
                "state",
                JSONObject()
                    .put("cachedCount", 1)
                    .put("offlineMirror", false)
                    .put("persistent", true),
            )
        val state = LyricMvUiState().applyEvent(event)
        assertTrue(state.ready)
        assertEquals("classic", state.activeId)
        assertEquals("2.0.0", state.manifestVersion)
        assertEquals(2, state.effects.size)
        assertEquals("花火", state.effects[1].labelZh)
        assertEquals("https://music.xiaorou.top/mv/previews/hanabi.jpg", state.effects[1].previewUrl)
        assertEquals(1, state.cachedCount)
        assertTrue(state.persistent)
    }

    @Test
    fun effectStatusProgressAndLoadedUpdatesCache() {
        var state = LyricMvUiState(
            ready = true,
            activeId = "classic",
            effects = parseMvEffects(manifestEffects()),
        )
        state = state.applyEvent(
            JSONObject()
                .put("type", "effect-status")
                .put("effect", "hanabi")
                .put("status", "downloading")
                .put("progress", 0.5),
        )
        val downloading = state.effects.first { it.id == "hanabi" }
        assertTrue(downloading.busy)
        assertFalse(downloading.cached)
        assertEquals(0.5f, downloading.progress!!, 0.001f)

        state = state.applyEvent(
            JSONObject().put("type", "effect-status").put("effect", "hanabi").put("status", "loading"),
        )
        assertTrue(state.effects.first { it.id == "hanabi" }.cached)
        assertNull(state.effects.first { it.id == "hanabi" }.progress)

        state = state.applyEvent(
            JSONObject().put("type", "effect-loaded").put("effect", "hanabi"),
        )
        assertEquals("hanabi", state.activeId)
        val hanabi = state.effects.first { it.id == "hanabi" }
        assertTrue(hanabi.active)
        assertTrue(hanabi.loaded)
        assertEquals("loaded", hanabi.status)
        assertFalse(state.effects.first { it.id == "classic" }.active)
        assertEquals(2, state.cachedCount)
    }

    @Test
    fun snapshotMarksOutdatedAndTotalsBytes() {
        val effects = JSONArray().apply {
            put(JSONObject().put("id", "classic").put("labelZh", "流光").put("size", 23000).put("cached", true).put("status", "cached").put("active", true))
            put(JSONObject().put("id", "hanabi").put("labelZh", "花火").put("size", 25000).put("cached", true).put("status", "cached"))
            put(JSONObject().put("id", "still").put("labelZh", "静止").put("size", 19000).put("cached", false).put("status", "idle"))
        }
        val cached = JSONObject()
            .put("persistent", true)
            .put(
                "items",
                JSONArray()
                    .put(JSONObject().put("id", "classic").put("size", 23000).put("outdated", false))
                    .put(JSONObject().put("id", "hanabi").put("size", 25000).put("outdated", true)),
            )
        val state = LyricMvUiState(ready = true, activeId = "classic").applyEvent(
            JSONObject()
                .put("type", "nova-snapshot")
                .put("effects", effects)
                .put("cached", cached)
                .put(
                    "state",
                    JSONObject()
                        .put("effect", "classic")
                        .put("manifestVersion", "2.1.0")
                        .put("offlineMirror", true)
                        .put("persistent", true),
                ),
        )
        assertEquals("2.1.0", state.manifestVersion)
        assertTrue(state.offlineMirror)
        assertFalse(state.effects.first { it.id == "classic" }.outdated)
        assertTrue(state.effects.first { it.id == "hanabi" }.outdated)
        assertEquals(1, state.cachedCount)
        assertEquals(48000L, state.cachedBytes)
    }

    @Test
    fun downloadAndRemoveUpdateCacheCounters() {
        var state = LyricMvUiState(
            ready = true,
            activeId = "classic",
            effects = parseMvEffects(manifestEffects()),
            cachedCount = 1,
            cachedBytes = 23000,
        )
        state = state.applyEvent(JSONObject().put("type", "effect-downloaded").put("effect", "hanabi"))
        assertEquals(2, state.cachedCount)
        assertEquals(48000L, state.cachedBytes)
        assertTrue(state.effects.first { it.id == "hanabi" }.cached)

        state = state.applyEvent(JSONObject().put("type", "effect-removed").put("effect", "hanabi"))
        assertEquals(1, state.cachedCount)
        assertEquals(23000L, state.cachedBytes)
        assertFalse(state.effects.first { it.id == "hanabi" }.cached)
        assertEquals("idle", state.effects.first { it.id == "hanabi" }.status)
    }

    @Test
    fun clearCacheResetsAllCachesAndKeepsActiveLoading() {
        var state = LyricMvUiState(
            ready = true,
            activeId = "classic",
            effects = parseMvEffects(manifestEffects()),
            cachedCount = 1,
            cachedBytes = 23000,
        )
        state = state.applyEvent(JSONObject().put("type", "cache-cleared"))
        assertEquals(0, state.cachedCount)
        assertEquals(0L, state.cachedBytes)
        assertTrue(state.effects.none { it.cached || it.loaded })
        assertEquals("loading", state.effects.first { it.id == "classic" }.status)
        assertEquals("idle", state.effects.first { it.id == "hanabi" }.status)
    }

    @Test
    fun configJsonCarriesNativeClockMetadata() {
        val json = JSONObject(
            buildLyricMvConfigJson(
                title = "晴天",
                artist = "周杰伦",
                album = "叶惠美",
                lyrics = "[00:01.000]故事的小黄花\n[00:02.000]从出生那年就飘着",
                durationMs = 269_000L,
                coverDataUrl = "data:image/jpeg;base64,AAAA",
            ),
        )
        assertEquals("晴天", json.getString("title"))
        assertEquals("周杰伦", json.getString("artist"))
        assertTrue(json.getString("lyrics").contains("故事的小黄花"))
        assertEquals(269.0, json.getDouble("duration"), 0.001)
        assertEquals("data:image/jpeg;base64,AAAA", json.getString("cover"))
        assertFalse(json.getBoolean("showMeta"))
        assertFalse(json.getBoolean("showTranslation"))
        assertFalse(json.getBoolean("showProgress"))
        assertFalse(json.getBoolean("transparent"))
        assertFalse(json.has("audio"))

        val empty = JSONObject(
            buildLyricMvConfigJson("", "", "", "", 0L, null),
        )
        assertEquals("未知歌曲", empty.getString("title"))
        assertEquals("未知歌手", empty.getString("artist"))
        assertEquals("", empty.getString("lyrics"))
        assertEquals(JSONObject.NULL, empty.get("duration"))
        assertEquals(JSONObject.NULL, empty.get("cover"))
    }

    @Test
    fun startUrlAndRenderSizeAreBounded() {
        val url = buildLyricMvStartUrl("luminous", 648, 1440)
        assertTrue(url.startsWith("https://appassets.androidplatform.net/lyric-mv/player.html?"))
        assertTrue(url.contains("effect=classic"))
        assertTrue(url.contains("width=648&height=1440"))
        assertTrue(url.contains("manifest=https%3A%2F%2Fmusic.xiaorou.top%2Fmv%2Fmanifest.json"))

        val portrait = fitLyricMvRenderSize(1080, 2400)
        assertEquals(648 to 1440, portrait)
        val landscape = fitLyricMvRenderSize(2400, 1080)
        assertEquals(1440 to 648, landscape)
        val small = fitLyricMvRenderSize(500, 800)
        assertEquals(500 to 800, small)
        listOf(portrait, landscape, small).forEach { (w, h) ->
            assertEquals(0, w % 2)
            assertEquals(0, h % 2)
            assertTrue(maxOf(w, h) <= 1440)
            assertTrue(w >= 320 && h >= 320)
        }
    }

    @Test
    fun canonicalAliasesMatchLegacyNames() {
        assertEquals("classic", canonicalEffectId("luminous"))
        assertEquals("cadenza", canonicalEffectId("cadenze"))
        assertEquals("hanabi", canonicalEffectId(" hanabi "))
        assertEquals("", canonicalEffectId(null))
    }
}