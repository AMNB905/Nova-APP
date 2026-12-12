package com.am.music.data.local

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile

/**
 * 往音频文件里写标题 / 歌手 / 专辑 / 封面。
 *
 * 为什么不引第三方库：项目全程 `--offline` 构建，多一个依赖就多一份下不下来的风险；
 * 而这里真正要写的只有两个容器（MP3 的 ID3v2.3、FLAC 的 Vorbis Comment），
 * 格式都是公开的字节布局，自己写反而更可控——尤其是「整块替换、不破坏音频帧」这件事，
 * 交给大库反而要看它心情。
 *
 * M4A 的 ilst 结构复杂（box 嵌套 + 需重算 moov 内偏移），这里不碰：
 * 这类文件导出时只写 MediaStore 的标题/歌手/专辑列，系统音乐 App 照样能看到。
 */
object AudioTagWriter {

    data class Tags(
        val title: String,
        val artist: String,
        val album: String,
        val cover: ByteArray? = null,
    )

    /** 写标签到 [output]；容器不认识时返回 false，调用方退化成「原样复制」。 */
    fun write(input: File, output: File, tags: Tags): Boolean {
        if (!input.exists() || input.length() < 16) return false
        val head = ByteArray(12)
        RandomAccessFile(input, "r").use { raf ->
            raf.seek(0)
            if (raf.read(head) < 12) return false
        }
        return runCatching {
            when {
                head[0] == 'I'.code.toByte() && head[1] == 'D'.code.toByte() && head[2] == '3'.code.toByte() ->
                    writeMp3(input, output, tags)

                head[0] == 0xFF.toByte() && (head[1].toInt() and 0xE0) == 0xE0 ->
                    writeMp3(input, output, tags)

                isFlac(head) -> writeFlac(input, output, tags)

                else -> false
            }
        }.getOrDefault(false)
    }

    // ------------------------------------------------------------------ MP3

    /**
     * 先把原有的 ID3v2（开头）和 ID3v1（末尾 128 字节）切掉，再在最前面写一份干净的 ID3v2.3。
     * 保留旧标签会出现「两个 TIT2，播放器各读一个」的鬼故事。
     */
    private fun writeMp3(input: File, output: File, tags: Tags): Boolean {
        var start = 0L
        var end = input.length()

        RandomAccessFile(input, "r").use { raf ->
            val header = ByteArray(10)
            raf.seek(0)
            if (raf.read(header) == 10 &&
                header[0] == 'I'.code.toByte() && header[1] == 'D'.code.toByte() && header[2] == '3'.code.toByte()
            ) {
                val size = syncSafe(header, 6)
                // 扩展头 / 实验标志时还要多跳一段，宁可多跳也别把音频帧切坏
                val extra = if (header[5].toInt() and 0x10 != 0) 10L else 0L
                start = 10L + size + extra
            }
            val tail = ByteArray(3)
            if (end > 128) {
                raf.seek(end - 128)
                raf.read(tail)
                if (tail[0] == 'T'.code.toByte() && tail[1] == 'A'.code.toByte() && tail[2] == 'G'.code.toByte()) {
                    end -= 128
                }
            }
        }
        if (start >= end) return false

        val tag = buildId3(tags)
        FileOutputStream(output).use { out ->
            out.write(tag)
            copyRange(input, start, end, out)
        }
        return output.length() > tag.size
    }

    private fun buildId3(tags: Tags): ByteArray {
        val frames = ByteArrayOutputStream()
        frames.write(textFrame("TIT2", tags.title))
        frames.write(textFrame("TPE1", tags.artist))
        frames.write(textFrame("TALB", tags.album))
        tags.cover?.takeIf { it.isNotEmpty() }?.let { frames.write(apicFrame(it)) }

        val body = frames.toByteArray()
        // 留 1KB 余量：以后想补别的帧不用整段重排
        val padding = 1024
        val size = body.size + padding
        val out = ByteArrayOutputStream()
        out.write("ID3".toByteArray(Charsets.ISO_8859_1))
        out.write(3) // v2.3
        out.write(0) // revision
        out.write(0) // flags
        out.write(syncSafeBytes(size))
        out.write(body)
        out.write(ByteArray(padding))
        return out.toByteArray()
    }

    /** v2.3 的文本帧：一律用 UTF-16（带 BOM），中文才不会乱码。 */
    private fun textFrame(id: String, value: String): ByteArray {
        if (value.isBlank()) return ByteArray(0)
        val payload = ByteArrayOutputStream()
        payload.write(1)
        payload.write(0xFF)
        payload.write(0xFE)
        payload.write(value.toByteArray(Charsets.UTF_16LE))
        payload.write(0)
        payload.write(0)
        return frame(id, payload.toByteArray())
    }

    /** 封面帧：图片类型 3 = 封面正面。 */
    private fun apicFrame(cover: ByteArray): ByteArray {
        val mime = if (cover.size > 4 && cover[0] == 0x89.toByte() && cover[1] == 'P'.code.toByte()) {
            "image/png"
        } else {
            "image/jpeg"
        }
        val payload = ByteArrayOutputStream()
        payload.write(0) // ISO-8859-1
        payload.write(mime.toByteArray(Charsets.ISO_8859_1))
        payload.write(0)
        payload.write(3) // front cover
        payload.write(0) // 空描述
        payload.write(cover)
        return frame("APIC", payload.toByteArray())
    }

    private fun frame(id: String, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(id.toByteArray(Charsets.ISO_8859_1))
        val size = payload.size
        out.write((size ushr 24) and 0xFF)
        out.write((size ushr 16) and 0xFF)
        out.write((size ushr 8) and 0xFF)
        out.write(size and 0xFF)
        out.write(0)
        out.write(0)
        out.write(payload)
        return out.toByteArray()
    }

    // ----------------------------------------------------------------- FLAC

    private fun isFlac(head: ByteArray): Boolean =
        head[0] == 'f'.code.toByte() && head[1] == 'L'.code.toByte() &&
            head[2] == 'a'.code.toByte() && head[3] == 'C'.code.toByte()

    /**
     * FLAC 的元数据块是一串「4 字节头 + 内容」，STREAMINFO 必须在最前面。
     * 这里保留其余块（seektable / application / cuesheet），丢掉旧的注释、封面和填充，
     * 换上新的 Vorbis Comment、PICTURE 和一段填充，然后原样接上音频帧。
     */
    private fun writeFlac(input: File, output: File, tags: Tags): Boolean {
        val kept = mutableListOf<Pair<Int, ByteArray>>()
        var audioStart: Long

        RandomAccessFile(input, "r").use { raf ->
            raf.seek(4)
            var last = false
            while (!last) {
                val header = ByteArray(4)
                if (raf.read(header) < 4) return false
                last = header[0].toInt() and 0x80 != 0
                val type = header[0].toInt() and 0x7F
                val length = ((header[1].toInt() and 0xFF) shl 16) or
                    ((header[2].toInt() and 0xFF) shl 8) or (header[3].toInt() and 0xFF)
                val data = ByteArray(length)
                var read = 0
                while (read < length) {
                    val n = raf.read(data, read, length - read)
                    if (n <= 0) return false
                    read += n
                }
                if (type != 4 && type != 6 && type != 1) kept += type to data
            }
            audioStart = raf.filePointer
        }

        val comment = vorbisComment(tags)
        val picture = tags.cover?.takeIf { it.isNotEmpty() }?.let { flacPicture(it) }
        val blocks = kept.toMutableList()
        blocks += 4 to comment
        if (picture != null) blocks += 6 to picture
        blocks += 1 to ByteArray(4096) // padding：以后改标签不必重排

        FileOutputStream(output).use { out ->
            out.write("fLaC".toByteArray(Charsets.ISO_8859_1))
            blocks.forEachIndexed { index, (type, data) ->
                val lastFlag = if (index == blocks.lastIndex) 0x80 else 0
                out.write(lastFlag or type)
                out.write((data.size ushr 16) and 0xFF)
                out.write((data.size ushr 8) and 0xFF)
                out.write(data.size and 0xFF)
                out.write(data)
            }
            copyRange(input, audioStart, input.length(), out)
        }
        return true
    }

    private fun vorbisComment(tags: Tags): ByteArray {
        val out = ByteArrayOutputStream()
        val vendor = "Nova".toByteArray(Charsets.UTF_8)
        out.writeLE(vendor.size)
        out.write(vendor)
        val fields = listOf(
            "TITLE=${tags.title}",
            "ARTIST=${tags.artist}",
            "ALBUM=${tags.album}",
        ).filter { !it.substringAfter('=').isBlank() }
        out.writeLE(fields.size)
        fields.forEach { field ->
            val bytes = field.toByteArray(Charsets.UTF_8)
            out.writeLE(bytes.size)
            out.write(bytes)
        }
        return out.toByteArray()
    }

    private fun flacPicture(cover: ByteArray): ByteArray {
        val mime = if (cover.size > 4 && cover[0] == 0x89.toByte()) "image/png" else "image/jpeg"
        val out = ByteArrayOutputStream()
        out.writeBE(3) // front cover
        val mimeBytes = mime.toByteArray(Charsets.US_ASCII)
        out.writeBE(mimeBytes.size)
        out.write(mimeBytes)
        out.writeBE(0) // 空描述
        out.writeBE(0) // width：解码器会自己读
        out.writeBE(0)
        out.writeBE(0)
        out.writeBE(0)
        out.writeBE(cover.size)
        out.write(cover)
        return out.toByteArray()
    }

    // ------------------------------------------------------------------ 工具

    private fun ByteArrayOutputStream.writeLE(value: Int) {
        write(value and 0xFF)
        write((value ushr 8) and 0xFF)
        write((value ushr 16) and 0xFF)
        write((value ushr 24) and 0xFF)
    }

    private fun ByteArrayOutputStream.writeBE(value: Int) {
        write((value ushr 24) and 0xFF)
        write((value ushr 16) and 0xFF)
        write((value ushr 8) and 0xFF)
        write(value and 0xFF)
    }

    /** ID3 头里的长度是 7 位一字节的「同步安全整数」。 */
    private fun syncSafe(header: ByteArray, offset: Int): Int =
        ((header[offset].toInt() and 0x7F) shl 21) or
            ((header[offset + 1].toInt() and 0x7F) shl 14) or
            ((header[offset + 2].toInt() and 0x7F) shl 7) or
            (header[offset + 3].toInt() and 0x7F)

    private fun syncSafeBytes(size: Int): ByteArray = byteArrayOf(
        ((size ushr 21) and 0x7F).toByte(),
        ((size ushr 14) and 0x7F).toByte(),
        ((size ushr 7) and 0x7F).toByte(),
        (size and 0x7F).toByte(),
    )

    private fun copyRange(input: File, from: Long, to: Long, out: FileOutputStream) {
        RandomAccessFile(input, "r").use { raf ->
            raf.seek(from)
            val buffer = ByteArray(128 * 1024)
            var position = from
            while (position < to) {
                val want = minOf(buffer.size.toLong(), to - position).toInt()
                val read = raf.read(buffer, 0, want)
                if (read <= 0) break
                out.write(buffer, 0, read)
                position += read
            }
        }
    }
}
