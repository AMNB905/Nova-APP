package com.am.music.data.cache

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ResponseTtlCacheTest {

    @Test
    fun memoryAndDiskCacheSurviveNewInstance() = runBlocking {
        val dir = createTempDir(prefix = "ttl-cache-test-")
        try {
            val cache = ResponseTtlCache(dir, version = "v1")
            val key = cache.key("/api/test", mapOf("b" to "2", "a" to "1"))
            assertEquals(key, cache.key("/api/test", mapOf("a" to "1", "b" to "2")))
            assertTrue(key != ResponseTtlCache(dir, version = "v2").key("/api/test", mapOf("a" to "1", "b" to "2")))
            cache.write(key, "{\"ok\":true}", System.currentTimeMillis() + 60_000)
            assertEquals("{\"ok\":true}", cache.read(key))

            // 新实例（模拟重启）只靠磁盘也能读回来
            val restarted = ResponseTtlCache(dir, version = "v1")
            assertEquals("{\"ok\":true}", restarted.read(key))
            assertTrue(restarted.bytes() > 0)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun expiredEntryIsNotReturned() = runBlocking {
        val dir = createTempDir(prefix = "ttl-cache-expire-")
        try {
            val cache = ResponseTtlCache(dir, version = "v1")
            val key = cache.key("/api/expired", emptyMap())
            cache.write(key, "old", 1_000L)
            assertNull(cache.read(key, 2_000L))
            assertNull(ResponseTtlCache(dir, version = "v1").read(key, 2_000L))
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun createTempDir(prefix: String): File =
        java.nio.file.Files.createTempDirectory(prefix).toFile()
}
