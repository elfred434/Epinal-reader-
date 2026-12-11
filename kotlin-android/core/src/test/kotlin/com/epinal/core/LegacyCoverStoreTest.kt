package com.epinal.core

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LegacyCoverStoreTest {
    @Test
    fun overlaysLiveBesideTheSnapshotAndNeverRewriteIt() {
        val root = Files.createTempDirectory("legacy-cover-store").toFile()
        try {
            val target = File(root, "legacy-import").apply { mkdirs() }
            val snapshot = File(root, "snapshot/app_flutter/books").apply { mkdirs() }
            val id = "4f3f4a8c-b90d-4d0e-8a1f-000000000001"
            val original = "couverture originale".toByteArray()
            val originalFile = File(snapshot, "$id.jpg").apply { writeBytes(original) }
            val chosen = byteArrayOf(0x11, 0x22, 0x33)

            assertEquals(LegacyCoverStore.CoverState.SNAPSHOT, LegacyCoverStore.state(target, id, true))
            assertEquals(LegacyCoverStore.CoverState.NONE, LegacyCoverStore.state(target, id, false))

            LegacyCoverStore.set(target, id, chosen)
            assertEquals(LegacyCoverStore.CoverState.OVERLAY, LegacyCoverStore.state(target, id, true))
            assertTrue(LegacyCoverStore.hasOverlay(target, id))
            assertContentEquals(chosen, LegacyCoverStore.coverFile(target, id).readBytes())

            LegacyCoverStore.clear(target, id)
            assertEquals(LegacyCoverStore.CoverState.NONE, LegacyCoverStore.state(target, id, true))
            assertFalse(LegacyCoverStore.hasOverlay(target, id))
            assertTrue(LegacyCoverStore.markerFile(target, id).isFile)

            LegacyCoverStore.remove(target, id)
            assertFalse(LegacyCoverStore.markerFile(target, id).exists())

            // The verified snapshot is byte-identical after every operation.
            assertContentEquals(original, originalFile.readBytes())
            assertTrue(originalFile.isFile)
        } finally { root.deleteRecursively() }
    }

    @Test
    fun restoreFromTheCopyExtractsTheEpubCoverOrMarksNone() {
        val root = Files.createTempDirectory("legacy-cover-store-epub").toFile()
        try {
            val target = File(root, "legacy-import").apply { mkdirs() }
            val withCover = File(root, "with-cover.epub")
            withCover.writeBytes(javaClass.classLoader!!.getResourceAsStream("fixtures/with_cover.epub")!!.readBytes())
            val withoutCover = File(root, "without-cover.epub")
            withoutCover.writeBytes(
                EpubBuilder.build(
                    Novel("roman", "Sans image", "Auteur", "", 1),
                    CollectedNovel(listOf(Chapter("1", "Un")), mapOf("1" to listOf("Texte du chapitre")))
                )
            )

            assertTrue(LegacyCoverStore.restoreFromEpub(target, "book-restore", withCover))
            assertEquals(LegacyCoverStore.CoverState.OVERLAY, LegacyCoverStore.state(target, "book-restore", false))

            assertFalse(LegacyCoverStore.restoreFromEpub(target, "book-restore", withoutCover))
            assertEquals(LegacyCoverStore.CoverState.NONE, LegacyCoverStore.state(target, "book-restore", true))
        } finally { root.deleteRecursively() }
    }
}
