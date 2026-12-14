package com.villamediana.sound.cast

import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.net.InetAddress

/** The little server the TV reads songs from: only with the secret, in byte ranges, nothing else. */
class LanServerTest {
    private val song = ByteArray(300_000) { (it % 251).toByte() }
    private val server = LanServer(InetAddress.getLoopbackAddress()) { path ->
        if (path == listOf("f", "1")) LanBody("audio/mp4") { from -> LanBody.Opened(ByteArrayInputStream(song, from.toInt(), song.size - from.toInt()), song.size - from) }
        else null
    }.start()
    private val http = OkHttpClient()

    @After fun stop() = server.stop()

    private fun get(url: String, range: String? = null, head: Boolean = false) = http.newCall(
        Request.Builder().url(url).apply { range?.let { header("Range", it) }; if (head) head() }.build(),
    ).execute()

    @Test
    fun theWholeSong() {
        get(server.url("f/1")).use {
            assertEquals(200, it.code)
            assertEquals("audio/mp4", it.header("Content-Type"))
            assertEquals("bytes", it.header("Accept-Ranges"))
            assertArrayEquals(song, it.body!!.bytes())
        }
    }

    @Test
    fun aRange_andFromAByteToTheEnd() {
        get(server.url("f/1"), "bytes=1000-1999").use {
            assertEquals(206, it.code)
            assertEquals("bytes 1000-1999/300000", it.header("Content-Range"))
            assertArrayEquals(song.copyOfRange(1000, 2000), it.body!!.bytes())
        }
        get(server.url("f/1"), "bytes=299990-").use {
            assertEquals(206, it.code)
            assertEquals("bytes 299990-299999/300000", it.header("Content-Range"))
            assertEquals(10, it.body!!.bytes().size)
        }
    }

    @Test
    fun head_saysTheSizeWithoutTheSong() {
        get(server.url("f/1"), head = true).use {
            assertEquals(200, it.code)
            assertEquals("300000", it.header("Content-Length"))
        }
    }

    @Test
    fun withoutTheSecret_orSomethingElse_nothing() {
        val other = server.url("f/1").replace(server.token, "0".repeat(32))
        get(other).use { assertEquals(404, it.code) }
        get(server.url("f/2")).use { assertEquals(404, it.code) }
        get(server.url("../etc/passwd")).use { assertEquals(404, it.code) }
    }

    @Test
    fun ranges() {
        assertEquals(5L to null, LanServer.parseRange("bytes=5-"))
        assertEquals(5L to 9L, LanServer.parseRange("bytes=5-9"))
        assertNull(LanServer.parseRange("bytes=-500"))
        assertNull(LanServer.parseRange("bytes=9-5"))
        assertNull(LanServer.parseRange("bytes=0-1,5-6"))
    }
}
