package com.epinal.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import kotlin.test.*

class TestReleaseParserTest {
    private fun release(n:Int)=JSONObject().put("draft",false).put("prerelease",true).put("tag_name","epinal-test-v$n").put("assets",JSONArray().put(JSONObject()
        .put("name","Epinal-Romans-Test.apk").put("browser_download_url","https://github.com/elfred434/Epinal-reader-/releases/download/epinal-test-v$n/Epinal-Romans-Test.apk").put("digest","sha256:"+"a".repeat(64))))
    @Test fun `chooses most recent non draft test version only`() {
        val stable=JSONObject().put("draft",false).put("prerelease",false).put("tag_name","v1.0.999")
        val draft=release(20).put("draft",true)
        val versions=JSONArray().put(stable).put(draft).put(release(2)).put(release(10))
        assertEquals(10,TestReleaseParser.select(versions,1)!!.build)
        assertNull(TestReleaseParser.select(versions,10))
    }
    @Test fun `rejects malformed or ambiguous downloads`() {
        val bad=release(3)
        bad.getJSONArray("assets").getJSONObject(0).put("browser_download_url","https://github.com/elfred434/Epinal-reader-/releases/download/epinal-test-v3/Epinal-Romans-Test.apk?redirect=evil")
        assertFails {TestReleaseParser.select(JSONArray().put(bad),2)}
        assertFails {TestReleaseParser.select(JSONArray().put(release(3)).put(release(3)),2)}
        val missing=release(4);missing.getJSONArray("assets").getJSONObject(0).put("digest","sha256:bad")
        assertFails {TestReleaseParser.select(JSONArray().put(missing),0)}
    }
}
