package com.am.music.ui.player.lyricmv

import com.am.music.data.model.LyricLine
import com.am.music.data.model.LyricWord
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricMvModelsTest {
    private fun sampleManifest(): String = """
        {
          "name": "folia-visualizer-web",
          "version": "1.0.0",
          "revision": "2026-12-20.1",
          "base": {
            "id": "base",
            "url": "https://music.xiaorou.top/visualizer-web/nova/packs/base-abc.zip",
            "size": 2659086,
            "sha256": "${"a".repeat(64)}",
            "files": ["index.html", "coomi-bridge.js"]
          },
          "modes": [
            {
              "id": "lumiere", "label": "Lumiere", "labelZh": "绘光",
              "group": "light", "groupZh": "光影", "description": "光束",
              "order": 25,
              "url": "https://music.xiaorou.top/visualizer-web/nova/packs/mode-lumiere-b.zip",
              "size": 327000, "sha256": "${"b".repeat(64)}",
              "files": ["assets/Visualizer-Lumiere.js", "assets/pixi.js"],
              "preview": "https://music.xiaorou.top/visualizer-web/nova/previews/lumiere.jpg"
            },
            {
              "id": "classic", "label": "Luminous", "labelZh": "Luminous",
              "group": "classic", "groupZh": "经典", "description": "辉光",
              "order": 30,
              "url": "https://music.xiaorou.top/visualizer-web/nova/packs/mode-classic-a.zip",
              "size": 8300, "sha256": "${"c".repeat(64)}",
              "files": ["assets/Visualizer-Classic.js"],
              "preview": "https://music.xiaorou.top/visualizer-web/nova/previews/classic.jpg"
            }
          ]
        }
    """.trimIndent()

    @Test
    fun parseManifestSortsModesAndReadsPacks() {
        val manifest = parseMvManifest(sampleManifest())
        assertNotNull(manifest)
        manifest!!
        assertEquals("2026-12-20.1", manifest.revision)
        assertEquals("base", manifest.base.id)
        assertEquals(2, manifest.base.files.size)
        assertEquals(2, manifest.modes.size)
        assertEquals(listOf("lumiere", "classic"), manifest.modes.map { it.id })
        assertEquals("绘光", manifest.mode("lumiere")?.labelZh)
        assertEquals("光影", manifest.mode("lumiere")?.groupZh)
        assertEquals(327000L, manifest.mode("lumiere")?.pack?.size)
        assertTrue(manifest.mode("lumiere")!!.pack.files.contains("assets/pixi.js"))
    }

    @Test
    fun parseManifestRejectsWrongNameOrBadPack() {
        assertNull(parseMvManifest("not-json"))
        assertNull(parseMvManifest(sampleManifest().replace("folia-visualizer-web", "other")))
        assertNull(
            parseMvManifest(
                sampleManifest().replace(
                    "https://music.xiaorou.top/visualizer-web/nova/packs/base-abc.zip",
                    "/local/base.zip",
                ),
            ),
        )
        assertNull(
            parseMvManifest(
                sampleManifest().replace(
                    "\"files\": [\"index.html\", \"coomi-bridge.js\"]",
                    "\"files\": [\"../secret\"]",
                ),
            ),
        )
    }

    @Test
    fun safeRelativePathRejectsTraversalAndHidden() {
        assertTrue(isSafeMvRelPath("assets/main-abc.js"))
        assertTrue(isSafeMvRelPath("index.html"))
        assertFalse(isSafeMvRelPath("../secret.txt"))
        assertFalse(isSafeMvRelPath("assets/../secret.txt"))
        assertFalse(isSafeMvRelPath("/etc/passwd"))
        assertFalse(isSafeMvRelPath("assets\\main.js"))
        assertFalse(isSafeMvRelPath(".hidden"))
        assertFalse(isSafeMvRelPath("nova/packs/.x.zip"))
    }

    @Test
    fun effectBuildReflectsInstalledActiveAndDownloadStates() {
        val manifest = parseMvManifest(sampleManifest())!!
        val baseSha = manifest.base.sha256
        val classicSha = manifest.mode("classic")!!.pack.sha256
        val lumiereSha = manifest.mode("lumiere")!!.pack.sha256

        val initial = buildMvEffectBuild(manifest, emptyMap(), "classic", false, emptyMap())
        assertEquals(0, initial.cachedCount)
        assertEquals(listOf("lumiere", "classic"), initial.effects.map { it.id })
        assertTrue(initial.effects.none { it.cached })
        assertTrue(initial.effects.first { it.id == "classic" }.active)
        assertEquals("idle", initial.effects.first { it.id == "classic" }.status)

        val ready = buildMvEffectBuild(
            manifest,
            mapOf("base" to baseSha, "classic" to classicSha),
            "classic",
            true,
            emptyMap(),
        )
        assertEquals(1, ready.cachedCount)
        assertEquals(manifest.base.size + manifest.mode("classic")!!.pack.size, ready.cachedBytes)
        val classic = ready.effects.first { it.id == "classic" }
        assertTrue(classic.cached)
        assertTrue(classic.active)
        assertTrue(classic.loaded)
        assertEquals("loaded", classic.status)
        val lumiere = ready.effects.first { it.id == "lumiere" }
        assertFalse(lumiere.cached)
        assertFalse(lumiere.active)

        val downloading = buildMvEffectBuild(
            manifest,
            mapOf("base" to baseSha, "classic" to classicSha),
            "lumiere",
            false,
            mapOf("lumiere" to MvRuntimeState("downloading", 0.42f)),
        )
        val target = downloading.effects.first { it.id == "lumiere" }
        assertTrue(target.active)
        assertFalse(target.cached)
        assertEquals("downloading", target.status)
        assertEquals(0.42f, target.progress)
        assertEquals("cached", downloading.effects.first { it.id == "classic" }.status)

        val failed = buildMvEffectBuild(
            manifest,
            emptyMap(),
            "lumiere",
            false,
            mapOf("lumiere" to MvRuntimeState("error", error = "下载失败")),
        )
        assertEquals("error", failed.effects.first { it.id == "lumiere" }.status)
        assertEquals("下载失败", failed.effects.first { it.id == "lumiere" }.error)
        assertEquals(64, lumiereSha.length)
    }

    @Test
    fun lyricLinesAndConfigMatchFoliaShape() {
        val lines = listOf(
            LyricLine(timeMs = 1000L, text = "夜航星海 穿过风", words = emptyList()),
            LyricLine(timeMs = 4200L, text = "hello world", words = emptyList()),
        )
        val array = buildFoliaLyricLines(lines)
        assertEquals(2, array.length())
        val first = array.getJSONObject(0)
        assertEquals(1.0, first.getDouble("startTime"), 0.001)
        assertEquals(4.2, first.getDouble("endTime"), 0.001)
        assertEquals("夜航星海 穿过风", first.getString("fullText"))
        val words = first.getJSONArray("words")
        assertTrue(words.length() >= 4)
        assertEquals(1.0, words.getJSONObject(0).getDouble("startTime"), 0.001)
        assertTrue(words.getJSONObject(words.length() - 1).getDouble("endTime") <= 4.2 + 0.01)

        val config = JSONObject(
            buildFoliaConfigJson(
                songId = "song-1",
                title = "夜航星海",
                artist = "Nova",
                album = "Test",
                lines = lines,
                durationMs = 15_000L,
                coverUrl = "https://appassets.androidplatform.net/visualizer-web/__nova_cover__.jpg?v=1",
                modeId = "lumiere",
            ),
        )
        assertEquals("lumiere", config.getString("visualizerMode"))
        assertEquals(15.0, config.getDouble("duration"), 0.001)
        assertEquals("夜航星海", config.getJSONObject("song").getString("name"))
        assertEquals("Nova", config.getString("songArtist"))
        assertEquals(2, config.getJSONObject("lyrics").getJSONArray("lines").length())
        assertEquals(
            "https://appassets.androidplatform.net/visualizer-web/__nova_cover__.jpg?v=1",
            config.getString("coverUrl"),
        )
        assertEquals("rgba(96,165,250,1)", config.getJSONObject("theme").getString("accentColor"))
        assertTrue(config.getBoolean("isPlayerChromeHidden"))
    }

    @Test
    fun lyricLinesUseSourceWordTimingsWhenPresent() {
        val line = LyricLine(
            timeMs = 2000L,
            text = "春风十里",
            words = listOf(
                LyricWord(2000L, "春"),
                LyricWord(2400L, "风"),
                LyricWord(2800L, "十"),
                LyricWord(3200L, "里"),
            ),
        )
        val array = buildFoliaLyricLines(listOf(line, LyricLine(6000L, "下一句")))
        val words = array.getJSONObject(0).getJSONArray("words")
        assertEquals(4, words.length())
        assertEquals(2.0, words.getJSONObject(0).getDouble("startTime"), 0.001)
        assertEquals(2.4, words.getJSONObject(0).getDouble("endTime"), 0.001)
        assertEquals(6.0, words.getJSONObject(3).getDouble("endTime"), 0.001)
    }

    @Test
    fun aliasesAndSyntheticAudioStayInRange() {
        assertEquals("classic", canonicalEffectId("luminous"))
        assertEquals("cadenza", canonicalEffectId("cadenze"))
        assertEquals("sonnet", canonicalEffectId("sonnet"))
        // 从 folia-major 官网仓库补齐的 5 个原版内置效果及其中文回退名称
        assertEquals(
            mapOf(
                "tune" to "调谐",
                "hanabi" to "花火",
                "machi" to "町景",
                "nebbia" to "雾笺",
                "metaphor" to "隐喻",
            ),
            listOf("tune", "hanabi", "machi", "nebbia", "metaphor").associateWith { effectLabelFallback(it) },
        )
        for (sample in 0..200) {
            val frame = buildSyntheticAudio(sample * 0.07)
            assertTrue(frame.power in 0f..1f)
            assertEquals(64, frame.spectrum.size)
            assertTrue(frame.spectrum.all { it in 0..255 })
            assertTrue(frame.bass in 0..255 && frame.treble in 0..255)
        }
    }

    @Test
    fun effectBuildCarriesPersistentPreviewPathsAndSafeNames() {
        val manifest = parseMvManifest(sampleManifest())!!
        val previews = mapOf("classic" to "/data/lyric-mv-previews/classic.jpg")
        val build = buildMvEffectBuild(
            manifest,
            emptyMap(),
            "classic",
            false,
            emptyMap(),
            previewPaths = previews,
        )
        assertEquals(
            "/data/lyric-mv-previews/classic.jpg",
            build.effects.first { it.id == "classic" }.previewPath,
        )
        assertEquals("", build.effects.first { it.id == "lumiere" }.previewPath)
        assertEquals("classic.jpg", mvPreviewFileName("classic"))
        assertEquals("a_b_c.jpg", mvPreviewFileName("a/b c"))
        assertEquals("preview.jpg", mvPreviewFileName("  "))
    }
}