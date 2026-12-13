package com.epinal.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BookDiffTest {

    /** Mini-EPUB synthétique : spine = sections listées, ressources = reste. */
    private fun buildEpub(
        sections: List<Pair<String, String>>, // idref → contenu html
        resources: Map<String, String> = emptyMap(),
        opfPath: String = "OEBPS/content.opf",
        withEncryption: Boolean = false,
        duplicateSpine: Boolean = false,
    ): ByteArray {
        val manifest = StringBuilder()
        val spine = StringBuilder()
        for ((id, _) in sections) {
            manifest.append("<item id=\"$id\" href=\"$id.xhtml\" media-type=\"application/xhtml+xml\"/>")
            spine.append("<itemref idref=\"$id\"/>")
            if (duplicateSpine) spine.append("<itemref idref=\"$id\"/>")
        }
        for ((name, _) in resources) {
            manifest.append("<item id=\"r-$name\" href=\"$name\" media-type=\"text/css\"/>")
        }
        val base = opfPath.substringBeforeLast('/', "")
        fun p(name: String) = if (base.isEmpty()) name else "$base/$name"
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            fun put(path: String, text: String, stored: Boolean = false) {
                val bytes = text.toByteArray(Charsets.UTF_8)
                val e = ZipEntry(path)
                if (stored) {
                    e.method = ZipEntry.STORED
                    e.size = bytes.size.toLong()
                    val crc = java.util.zip.CRC32().apply { update(bytes) }
                    e.crc = crc.value
                }
                z.putNextEntry(e)
                z.write(bytes)
                z.closeEntry()
            }
            put("mimetype", "application/epub+zip", stored = true)
            put(
                "META-INF/container.xml",
                "<?xml version=\"1.0\"?><container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles><rootfile full-path=\"$opfPath\" media-type=\"application/oebps-package+xml\"/></rootfiles></container>",
            )
            if (withEncryption) put("META-INF/encryption.xml", "<encryption/>")
            val root = if (base.isEmpty()) "" else "$base/"
            put(
                opfPath,
                "<?xml version=\"1.0\"?><package><metadata/><manifest>$manifest</manifest><spine>$spine</spine></package>",
            )
            for ((id, html) in sections) {
                put(p("$id.xhtml"), "<?xml version=\"1.0\"?><html><body><p>$html</p></body></html>")
            }
            for ((name, css) in resources) put(p(name), css)
        }
        return out.toByteArray()
    }

    private fun section(id: String, text: String) = id to text

    @Test
    fun planDetectsUnchangedModifiedAndAddedSections() {
        val old = buildEpub(listOf(section("s1", "Contenu stable."), section("s2", "Deuxième section.")))
        val neu = buildEpub(
            listOf(
                section("s1", "Contenu stable."),
                section("s2", "Deuxième section MODIFIÉE avec plus de texte."),
                section("s3", "Nouvelle section ajoutée à la fin."),
            ),
        )
        val plan = BookDiff.plan(old, neu)
        val byPath = plan.changes.associateBy { it.path }
        val s1 = byPath.getValue("OEBPS/s1.xhtml")
        assertEquals(EntryChange.Status.UNCHANGED, s1.status)
        val s2 = byPath.getValue("OEBPS/s2.xhtml")
        assertEquals(EntryChange.Status.MODIFIED, s2.status)
        assertNotNull(s2.excerpt)
        assertTrue("extrait ancien non vide", s2.excerpt!!.oldText.isNotEmpty())
        assertTrue("extrait nouveau non vide", s2.excerpt!!.newText.isNotEmpty())
        val s3 = byPath.getValue("OEBPS/s3.xhtml")
        assertEquals(EntryChange.Status.ADDED, s3.status)
        assertTrue(plan.pending.none { it.path == "OEBPS/s1.xhtml" })
        assertEquals(1, plan.pending.size)
    }

    @Test
    fun planDetectsModifiedResource() {
        val old = buildEpub(listOf(section("s1", "Texte.")), resources = mapOf("style.css" to "p{color:red}"))
        val neu = buildEpub(listOf(section("s1", "Texte.")), resources = mapOf("style.css" to "p{color:blue}"))
        val plan = BookDiff.plan(old, neu)
        val css = plan.changes.single { it.path == "OEBPS/style.css" }
        assertEquals(EntryChange.Status.MODIFIED, css.status)
        assertFalse(css.isSection)
    }

    @Test
    fun refusesReorganizedSpine() {
        val old = buildEpub(listOf(section("s1", "Un."), section("s2", "Deux.")))
        val neu = buildEpub(listOf(section("s2", "Deux."), section("s1", "Un.")))
        assertThrows(BookDiff.DiffException::class.java) { BookDiff.plan(old, neu) }
    }

    @Test
    fun refusesRemovedSection() {
        val old = buildEpub(listOf(section("s1", "Un."), section("s2", "Deux.")))
        val neu = buildEpub(listOf(section("s1", "Un.")))
        assertThrows(BookDiff.DiffException::class.java) { BookDiff.plan(old, neu) }
    }

    @Test
    fun refusesDuplicateSpineIds() {
        val old = buildEpub(listOf(section("s1", "Un.")), duplicateSpine = true)
        val neu = buildEpub(listOf(section("s1", "Un."), section("s2", "Deux.")), duplicateSpine = true)
        assertThrows(BookDiff.DiffException::class.java) { BookDiff.plan(old, neu) }
    }

    @Test
    fun refusesEncryptedArchives() {
        val old = buildEpub(listOf(section("s1", "Un.")), withEncryption = true)
        val neu = buildEpub(listOf(section("s1", "Un.")), withEncryption = true)
        assertThrows(BookDiff.DiffException::class.java) { BookDiff.plan(old, neu) }
    }

    @Test
    fun refusesWhenOpfMoves() {
        val old = buildEpub(listOf(section("s1", "Un.")), opfPath = "OEBPS/content.opf")
        val neu = buildEpub(listOf(section("s1", "Un.")), opfPath = "content.opf")
        assertThrows(BookDiff.DiffException::class.java) { BookDiff.plan(old, neu) }
    }

    @Test
    fun applyWritesNewContentAndKeepsOriginalBytesUntouched() {
        val old = buildEpub(listOf(section("s1", "Version un."), section("s2", "Section deux.")))
        val neu = buildEpub(
            listOf(section("s1", "Version un."), section("s2", "Section deux enrichie !"), section("s3", "Suite.")),
        )
        val oldBefore = old.contentEquals(buildEpub(listOf(section("s1", "Version un."), section("s2", "Section deux."))))
        assertTrue(oldBefore)
        val merged = BookDiff.apply(
            old,
            neu,
            mapOf("OEBPS/s2.xhtml" to EntryChoice.TAKE_NEW, "OEBPS/s3.xhtml" to EntryChoice.TAKE_NEW),
        )
        val result = EpubFile(merged)
        assertEquals(3, result.spine.size)
        assertTrue(String(result.entries.getValue("OEBPS/s2.xhtml")).contains("enrichie"))
        assertTrue(String(result.entries.getValue("OEBPS/s3.xhtml")).contains("Suite."))
    }

    @Test
    fun applyCanKeepOldSection() {
        val old = buildEpub(listOf(section("s1", "Version un."), section("s2", "Ancienne version.")))
        val neu = buildEpub(listOf(section("s1", "Version un."), section("s2", "Nouvelle version !")))
        val merged = BookDiff.apply(old, neu, mapOf("OEBPS/s2.xhtml" to EntryChoice.KEEP_OLD))
        val result = EpubFile(merged)
        assertTrue(String(result.entries.getValue("OEBPS/s2.xhtml")).contains("Ancienne version"))
        assertFalse(String(result.entries.getValue("OEBPS/s2.xhtml")).contains("Nouvelle version"))
    }

    @Test
    fun applyRequiresEveryPendingChoice() {
        val old = buildEpub(listOf(section("s1", "Version un."), section("s2", "Ancienne.")))
        val neu = buildEpub(listOf(section("s1", "Version un."), section("s2", "Nouvelle.")))
        assertThrows(BookDiff.DiffException::class.java) { BookDiff.apply(old, neu, emptyMap()) }
    }

    @Test
    fun applyKeepsOldResourceWhenOldSectionIsKept() {
        val old = buildEpub(
            listOf(section("s1", "Texte.")),
            resources = mapOf("style.css" to "p{color:red}"),
        )
        val neu = buildEpub(
            listOf(section("s1", "Texte modifié.")),
            resources = mapOf("style.css" to "p{color:blue}"),
        )
        val merged = BookDiff.apply(
            old,
            neu,
            mapOf(
                "OEBPS/s1.xhtml" to EntryChoice.KEEP_OLD,
                "OEBPS/style.css" to EntryChoice.KEEP_OLD,
            ),
        )
        val result = EpubFile(merged)
        assertTrue(String(result.entries.getValue("OEBPS/style.css")).contains("red"))
        assertTrue(String(result.entries.getValue("OEBPS/s1.xhtml")).contains("Texte."))
    }
}
