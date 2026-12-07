package com.epinal.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import java.net.URI
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.*

class TestUpdateClientTest {
    private fun sha(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt() and 255)}
    private fun response(code:Int,body:String="",location:String?=null,type:String="application/json")=UpdateHttpResponse(code,location,type,body.byteInputStream())
    private fun release(bytes:ByteArray)=TestRelease(9,"epinal-test-v9","https://github.com/elfred434/Epinal-reader-/releases/download/epinal-test-v9/Epinal-Romans-Test.apk",sha(bytes))
    @Test fun `selects test release and follows only allowed asset redirect`() {
        val bytes="fake APK payload".toByteArray();val update=release(bytes)
        val asset=JSONObject().put("name","Epinal-Romans-Test.apk").put("browser_download_url",update.url).put("digest","sha256:${update.sha256}")
        val json=JSONArray().put(JSONObject().put("draft",false).put("prerelease",true).put("tag_name",update.tag).put("assets",JSONArray().put(asset))).toString()
        val seen=mutableListOf<URI>()
        val transport=UpdateTransport {url->seen.add(url);when(url.host) {
            "api.github.com" -> response(200,json)
            "github.com" -> response(302,location="https://release-assets.githubusercontent.com/temp?signature=abc")
            "release-assets.githubusercontent.com" -> UpdateHttpResponse(200,null,"application/octet-stream",bytes.inputStream())
            else -> error("untrusted host")
        }}
        val root=Files.createTempDirectory("epinal-update").toFile()
        try {
            val client=TestUpdateClient(transport);assertEquals(update,client.check(8))
            assertContentEquals(bytes,client.download(update,root).readBytes())
            assertContentEquals(bytes,client.download(update,root).readBytes())
            assertEquals(3,seen.size)
        } finally {root.deleteRecursively()}
    }
    @Test fun `rejects malicious redirect and checksum mismatch without leaving partial file`() {
        val root=Files.createTempDirectory("epinal-update-bad").toFile()
        try {
            val release=release("correct".toByteArray())
            assertFails {TestUpdateClient(UpdateTransport {response(302,location="https://example.com/malware")}).download(release,root)}
            assertFails {TestUpdateClient(UpdateTransport {response(200,"different")}).download(release,root)}
            assertTrue(root.listFiles()!!.isEmpty())
            assertFails {TestUpdateClient(UpdateTransport {error("should not send")}).download(release.copy(url="https://evil.example/file"),root)}
        } finally {root.deleteRecursively()}
    }
}
