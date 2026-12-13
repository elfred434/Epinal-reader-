package com.epinal.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class UpdateCheckTest {
    private fun releaseJson(
        tag: String = "kotlin-v1.0.7",
        url: String? = null,
        digest: String = "sha256:" + "c".repeat(64),
        draft: Boolean = false,
    ): String {
        val finalUrl = url
            ?: "https://github.com/elfred434/Epinal-reader-/releases/download/$tag/Epinal.apk"
        return """
        {
          "tag_name": "$tag",
          "draft": ${if (draft) "true" else "false"},
          "prerelease": false,
          "assets": [
            {
              "name": "Epinal.apk",
              "browser_download_url": "$finalUrl",
              "digest": "$digest"
            }
          ]
        }
    """.trimIndent()
    }

    private fun listJson(vararg releases: String): String =
        releases.joinToString(",", "[", "]")

    @Test
    fun picksHighestNewerKotlinRelease() {
        val body = listJson(
            releaseJson(tag = "kotlin-v1.0.3"),
            releaseJson(tag = "kotlin-v1.0.7"),
            releaseJson(tag = "kotlin-v1.0.5"),
        )
        val update = UpdateCheck.parseReleases(body, installedBuild = 4)!!
        assertEquals(7, update.build)
        assertEquals("kotlin-v1.0.7", update.version)
        assertEquals("c".repeat(64), update.digest)
        assertEquals(
            "https://github.com/elfred434/Epinal-reader-/releases/download/kotlin-v1.0.7/Epinal.apk",
            update.asset,
        )
    }

    @Test
    fun ignoresOtherTagFamiliesAndOlderBuilds() {
        // Tags du produit Flutter et versions <= installée : pas de mise à jour.
        val body = listJson(
            releaseJson(tag = "v1.0.30"),
            releaseJson(tag = "epinal-test-v6"),
            releaseJson(tag = "kotlin-v1.0.5"),
        )
        assertNull(UpdateCheck.parseReleases(body, installedBuild = 5))
        assertNull(UpdateCheck.parseReleases(listJson(releaseJson(tag = "kotlin-v1.0.4")), installedBuild = 7))
    }

    @Test
    fun draftsIgnored() {
        assertNull(UpdateCheck.parseReleases(listJson(releaseJson(draft = true)), installedBuild = 1))
    }

    @Test
    fun wrongDownloadHostRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            UpdateCheck.parseReleases(
                listJson(releaseJson(url = "https://evil.example.com/Epinal.apk")),
                installedBuild = 1,
            )
        }
    }

    @Test
    fun missingOrBadDigestRejected() {
        val noDigest = listJson(releaseJson().replace(Regex("\"digest\"\\s*:\\s*\"[^\"]+\",?"), ""))
        assertThrows(IllegalArgumentException::class.java) {
            UpdateCheck.parseReleases(noDigest, installedBuild = 1)
        }
        val badDigest = listJson(releaseJson(digest = "md5:" + "c".repeat(32)))
        assertThrows(IllegalArgumentException::class.java) {
            UpdateCheck.parseReleases(badDigest, installedBuild = 1)
        }
    }

    @Test
    fun unknownTagFamilyMeansNoUpdate() {
        assertNull(UpdateCheck.parseReleases(listJson(releaseJson(tag = "v2.0.0")), installedBuild = 1))
    }

    @Test
    fun verifyDigestChecks() {
        UpdateCheck.verifyDigest("ABCDEF" + "0".repeat(58), "abcdef" + "0".repeat(58))
        assertThrows(IllegalArgumentException::class.java) {
            UpdateCheck.verifyDigest("0".repeat(64), "1".repeat(64))
        }
    }
}
