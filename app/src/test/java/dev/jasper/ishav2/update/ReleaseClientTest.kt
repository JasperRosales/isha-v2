package dev.jasper.ishav2.update

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.security.MessageDigest

class ReleaseClientTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val apk = ByteArray(300_000) { it.toByte() }
    private val hash = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
    private val release = AppRelease("0.11.0", "https://example.com/isha.apk", hash, apk.size.toLong())
    private var requests = 0

    private fun client(code: Int = 200, body: ByteArray = apk) = ReleaseClient(
        OkHttpClient.Builder().addInterceptor { chain ->
            requests++
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(code).message("").body(body.toResponseBody()).build()
        }.build()
    )

    @Test
    fun comparesVersionsByNumber() {
        assertTrue(ReleaseClient.isNewer("0.10.0", "0.9.0"))
        assertTrue(ReleaseClient.isNewer("1.0", "0.99.9"))
        assertTrue(ReleaseClient.isNewer("0.10.1", "0.10"))
        assertFalse(ReleaseClient.isNewer("0.10.0", "0.10.0"))
        assertFalse(ReleaseClient.isNewer("0.9.0", "0.10.0"))
    }

    @Test
    fun readsTheApkFromARelease() {
        val body = """{"tag_name":"v0.11.0","assets":[
            {"name":"notes.txt","size":1,"digest":"sha256:00","browser_download_url":"https://example.com/notes.txt"},
            {"name":"isha-v2-0.11.0.apk","size":300000,"digest":"sha256:$hash","browser_download_url":"https://example.com/isha.apk"}]}"""
        assertEquals(release, ReleaseClient.parse(body))
    }

    @Test
    fun refusesAReleaseWithoutAnApkOrChecksum() {
        assertThrows(IOException::class.java) { ReleaseClient.parse("""{"tag_name":"v1","assets":[]}""") }
        assertThrows(IOException::class.java) {
            ReleaseClient.parse("""{"tag_name":"v1","assets":[{"name":"isha.apk","digest":null}]}""")
        }
    }

    @Test
    fun downloadsOnceAndReportsProgress() {
        val target = File(folder.root, "isha.apk")
        val seen = mutableListOf<Int>()
        client().download(release, target) { seen += it }
        assertArrayEquals(apk, target.readBytes())
        assertEquals(100, seen.last())
        client().download(release, target) {}
        assertEquals(1, requests)
    }

    @Test
    fun neverKeepsADamagedOrFailedDownload() {
        val target = File(folder.root, "isha.apk")
        assertThrows(IOException::class.java) { client(body = apk.copyOf(1000)).download(release, target) {} }
        assertThrows(IOException::class.java) { client(code = 404).download(release, target) {} }
        assertEquals(emptyList<String>(), folder.root.list()!!.toList())
    }
}
