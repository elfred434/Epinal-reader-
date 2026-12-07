package com.epinal.core

import org.junit.Test
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.*

class LegacyDownloadCacheRecoveryTest {
    private fun digest(s:String)=MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString(""){"%02x".format(it.toInt() and 255)}
    @Test fun `recovers matching Flutter cache without touching original`() {
        val root=Files.createTempDirectory("epinal-cache-transfer").toFile()
        try {
            val source=root.resolve("app_flutter");val old=source.resolve("novel-downloads/roman");old.mkdirs()
            val chapters=listOf(Chapter("1","Premier"),Chapter("1.5","À / deux"))
            val flutterJson="""[[1,"Premier"],[1.5,"À / deux"]]"""
            assertEquals(digest(flutterJson),LegacyDownloadCacheRecovery.flutterManifest(chapters))
            old.resolve("manifest.json").writeText("""{"hash":"${digest(flutterJson)}","refresh":false}""")
            old.resolve("1.json").writeText("""["Texte sauvegardé"]""")
            val snapshot=LegacySnapshot.create(source,TypedPreferences.encode(emptyMap<String,Any>()),root.resolve("backup"))
            val destination=root.resolve("native-cache")
            assertEquals(1,LegacyDownloadCacheRecovery.recover(snapshot,"roman",chapters,false,destination))
            val cache=DownloadCache(destination);cache.prepare("roman",chapters,false)
            assertEquals(listOf("Texte sauvegardé"),cache.read("roman",chapters[0]));assertNull(cache.read("roman",chapters[1]))
            assertEquals("[\"Texte sauvegardé\"]",old.resolve("1.json").readText())
            assertEquals(1,LegacyDownloadCacheRecovery.recover(snapshot,"roman",chapters,false,destination))
            assertEquals(listOf("Texte sauvegardé"),cache.read("roman",chapters[0]))
            cache.save("roman",chapters[0],listOf("autre"))
            assertFails {LegacyDownloadCacheRecovery.recover(snapshot,"roman",chapters,false,destination)}
            assertEquals(listOf("autre"),cache.read("roman",chapters[0]))
        } finally {root.deleteRecursively()}
    }
    @Test fun `changed list is rejected before any cache is installed`() {
        val root=Files.createTempDirectory("epinal-cache-mismatch").toFile()
        try {
            val source=root.resolve("app_flutter");val old=source.resolve("novel-downloads/roman");old.mkdirs()
            old.resolve("manifest.json").writeText("""{"hash":"wrong","refresh":false}""")
            old.resolve("1.json").writeText("""["source"]""")
            val snapshot=LegacySnapshot.create(source,TypedPreferences.encode(emptyMap<String,Any>()),root.resolve("backup"))
            val destination=root.resolve("native-cache")
            assertFails {LegacyDownloadCacheRecovery.recover(snapshot,"roman",listOf(Chapter("1","Un")),false,destination)}
            assertFalse(destination.resolve("roman").exists());assertEquals("[\"source\"]",old.resolve("1.json").readText())
        } finally {root.deleteRecursively()}
    }
}
