package com.am.music.data.mc

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class McPredownloadStoreTest {

    @Test
    fun bookAndChapterRoundTripThroughPredownloadStore() {
        val dir = Files.createTempDirectory("mc-predownload-test").toFile()
        try {
            val store = McPredownloadStore(dir)
            val chapters = listOf(
                McChapter(id = "c1", title = "第一章 起点", volume = "第一卷", number = 1.0),
                McChapter(id = "c2", title = "第二章 付费", volume = "第一卷", number = 2.0, locked = true),
            )
            val book = McBook(
                sourceId = "shuquge",
                id = "book-1",
                kind = "novel",
                title = "测试小说",
                author = "作者甲",
                language = "zh",
                description = "简介",
                coverUrl = "https://example.com/cover.jpg",
                url = "https://example.com/book",
                status = "连载",
                tags = listOf("玄幻", "热血"),
                chapters = chapters,
            )
            store.putBook(book)
            assertEquals(book, store.readBook("shuquge", "book-1"))

            val content = McChapterContent(
                chapter = chapters.first(),
                text = "第一段\n第二段",
                pages = emptyList(),
            )
            store.putChapter("shuquge", "book-1", "c1", content)
            assertTrue(store.hasChapter("shuquge", "book-1", "c1"))
            assertFalse(store.hasChapter("shuquge", "book-1", "c2"))
            assertEquals(content, store.readChapter("shuquge", "book-1", "c1"))
            assertNull(store.readChapter("shuquge", "book-1", "c2"))
            assertTrue(store.bytes() > 0L)

            store.clear()
            assertEquals(0L, store.bytes())
            assertNull(store.readBook("shuquge", "book-1"))
            assertFalse(store.hasChapter("shuquge", "book-1", "c1"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun mangaPageContentRoundTrips() {
        val dir = Files.createTempDirectory("mc-predownload-manga-test").toFile()
        try {
            val store = McPredownloadStore(dir)
            val chapter = McChapter(id = "p1", title = "第一话", number = 1.0)
            val content = McChapterContent(
                chapter = chapter,
                text = "",
                pages = listOf(
                    McPage(index = 0, url = "https://img.example.com/1.jpg", referer = "https://example.com", filename = "1.jpg"),
                    McPage(index = 1, url = "https://img.example.com/2.jpg"),
                ),
            )
            store.putChapter("manga-src", "manga-1", "p1", content)
            assertEquals(content, store.readChapter("manga-src", "manga-1", "p1"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
