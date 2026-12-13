package com.epinal.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class UpdateCheckTest {
    private fun releaseJson(
        tag: String = "v1.0.7",
        url: String = "https://github.com/elfred434/Epinal-Kotlin/releases/download/v1.0.7/Epinal.apk",
        digest: String = "sha256:" + "c".repeat(64),
        draft: Boolean = false,
    ): String = """
        {
          "tag_name": "$tag",
          "draft": ${if (draft) "true" else "false"},
          "prerelease": false,
          "assets": [
            {
              "name": "Epinal.apk",
              "browser_download_url": "$url",
              "digest": "$digest"
            }
          ]
        }
    """.trimIndent()

    @Test
    fun parsesStableRelease() {
        val update = UpdateCheck.parseRelease(releaseJson(), installedBuild = 6)!!
        assertEquals(7, update.build)
        assertEquals("v1.0.7", update.version)
        assertEquals("c".repeat(64), update.digest)
        assertEquals(
            "https://github.com/elfred434/Epinal-Kotlin/releases/download/v1.0.7/Epinal.apk",
            update.asset,
        )
    }

    @Test
    fun noUpdateWhenInstalledIsNewerOrEqual() {
        assertNull(UpdateCheck.parseRelease(releaseJson(tag = "v1.0.7"), installedBuild = 7))
        assertNull(UpdateCheck.parseRelease(releaseJson(tag = "v1.0.5"), installedBuild = 7))
    }

    @Test
    fun unknownTagRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            UpdateCheck.parseRelease(releaseJson(tag = "v2.0.0"), installedBuild = 1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            UpdateCheck.parseRelease(releaseJson(tag = "epinal-test-v7"), installedBuild = 1)
        }
    }

    @Test
    fun wrongDownloadHostRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            UpdateCheck.parseRelease(
                releaseJson(url = "https://evil.example.com/Epinal.apk"),
                installedBuild = 1,
            )
        }
    }

    @Test
    fun missingOrBadDigestRejected() {
        val noDigest = releaseJson().replace(Regex("\"digest\"\\s*:\\s*\"[^\"]+\",?"), "")
        assertThrows(IllegalArgumentException::class.java) {
            UpdateCheck.parseRelease(noDigest, installedBuild = 1)
        }
        val badDigest = releaseJson(digest = "md5:" + "c".repeat(32))
        assertThrows(IllegalArgumentException::class.java) {
            UpdateCheck.parseRelease(badDigest, installedBuild = 1)
        }
    }

    @Test
    fun draftIsNotAnUpdate() {
        assertNull(UpdateCheck.parseRelease(releaseJson(draft = true), installedBuild = 1))
    }

    @Test
    fun verifyDigestChecks() {
        UpdateCheck.verifyDigest("ABCDEF" + "0".repeat(58), "abcdef" + "0".repeat(58))
        assertThrows(IllegalArgumentException::class.java) {
            UpdateCheck.verifyDigest("0".repeat(64), "1".repeat(64))
        }
    }
}
