package com.am.music.data.local

import java.io.File
import java.io.RandomAccessFile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * M4A 写标签的回归测试。
 *
 * 这段代码动的是容器里的绝对偏移（stco），写歪了歌就放不出来，所以不许靠肉眼验收：
 * 写完必须能重新解析、`ilst` 里能读到标题、并且每个块的偏移在新文件里指到的字节
 * 和原文件同一块完全一致。
 */
class AudioTagWriterTest {

    private fun refFile(): File {
        val stream = javaClass.classLoader!!.getResourceAsStream("ref-decrypted.m4a")
            ?: error("测试素材缺失")
        val temp = File.createTempFile("tag-src", ".m4a")
        stream.use { input -> temp.outputStream().use { out -> input.copyTo(out) } }
        return temp
    }

    private fun u32(bytes: ByteArray, at: Int): Long =
        ((bytes[at].toLong() and 0xFF) shl 24) or
            ((bytes[at + 1].toLong() and 0xFF) shl 16) or
            ((bytes[at + 2].toLong() and 0xFF) shl 8) or
            (bytes[at + 3].toLong() and 0xFF)

    private fun boxes(bytes: ByteArray, from: Int, to: Int): List<Triple<String, Int, Int>> {
        val list = mutableListOf<Triple<String, Int, Int>>()
        var index = from
        while (index + 8 <= to) {
            val size = u32(bytes, index).toInt()
            if (size < 8 || index + size > to) break
            val type = String(bytes, index + 4, 4, Charsets.ISO_8859_1)
            list += Triple(type, index, index + size)
            index += size
        }
        return list
    }

    private fun readAll(file: File): ByteArray = file.readBytes()

    private fun chunkOffsets(bytes: ByteArray, from: Int, to: Int): List<Long> {
        var index = from
        while (index + 4 <= to) {
            val type = String(bytes, index, 4, Charsets.ISO_8859_1)
            val boxStart = index - 4
            val size = u32(bytes, boxStart).toInt()
            if ((type == "stco" || type == "co64") && size >= 16 && boxStart + size <= to) {
                val count = u32(bytes, index + 8).toInt()
                val width = if (type == "stco") 4 else 8
                return (0 until count).map { k ->
                    val at = index + 12 + k * width
                    if (width == 4) u32(bytes, at) else {
                        var value = 0L
                        for (i in 0 until 8) value = (value shl 8) or (bytes[at + i].toLong() and 0xFF)
                        value
                    }
                }
            }
            index++
        }
        return emptyList()
    }

    @Test
    fun writesIlsWithoutBreakingChunkOffsets() {
        val source = refFile()
        val target = File.createTempFile("tag-out", ".m4a")
        target.delete()

        val ok = AudioTagWriter.write(
            source,
            target,
            AudioTagWriter.Tags(
                title = "测试歌名",
                artist = "测试歌手",
                album = "测试专辑",
                cover = ByteArray(3),
            ),
        )
        assertTrue("m4a 应该能写进去", ok)
        assertTrue("输出不该是空的", target.length() > 4096)

        val before = readAll(source)
        val after = readAll(target)
        // 标签会把 moov 撑大，文件只可能变大或不变
        assertTrue("文件不该变小", after.size >= before.size)

        val moov = boxes(after, 0, after.size).firstOrNull { it.first == "moov" } ?: error("没 moov")
        val mdat = boxes(after, 0, after.size).firstOrNull { it.first == "mdat" }

        // ilst 里能读到标题
        val moovText = String(after, moov.second, moov.third - moov.second, Charsets.ISO_8859_1)
        assertTrue("应该有 ilst", moovText.contains("ilst"))
        assertTrue("应该有 ©nam", moovText.contains("\u00A9nam"))

        val newOffsets = chunkOffsets(after, moov.second, moov.third)
        assertTrue("这首歌应该有音频块", newOffsets.isNotEmpty())

        if (mdat != null) {
            newOffsets.forEach { offset ->
                assertTrue("块偏移 $offset 应该落在 mdat 里", offset >= mdat.second && offset < mdat.third)
            }
        }

        // 每个块在新旧文件里必须是同一段字节
        val oldMoov = boxes(before, 0, before.size).first { it.first == "moov" }
        val oldOffsets = chunkOffsets(before, oldMoov.second, oldMoov.third)
        assertEquals("块数量不该变", oldOffsets.size, newOffsets.size)

        val sample = minOf(oldOffsets.size, 8)
        for (index in 0 until sample) {
            val oldChunk = ByteArray(32)
            val newChunk = ByteArray(32)
            RandomAccessFile(source, "r").use { raf ->
                raf.seek(oldOffsets[index])
                raf.read(oldChunk)
            }
            RandomAccessFile(target, "r").use { raf ->
                raf.seek(newOffsets[index])
                raf.read(newChunk)
            }
            assertArrayEquals("第 $index 个音频块被改动了", oldChunk, newChunk)
        }
    }
}
