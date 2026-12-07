package com.epinal.core

import org.junit.Test
import java.nio.file.Files
import kotlin.test.*

class NovelJobStoreTest {
    @Test fun `stages output without overwriting a completed operation`() {
        val root = Files.createTempDirectory("epinal-kotlin-job").toFile()
        try {
            val store = NovelJobStore(root)
            val novel = Novel("roman","Titre","Auteur","",1)
            store.create(novel)
            assertEquals("queued",store.read()!!.getString("state"))
            assertFails { store.create(novel) }
            assertFails { store.saveResult(byteArrayOf(1,2)) }
            store.patch(mapOf("state" to "running"))
            store.saveResult(byteArrayOf(1,2))
            assertEquals("ready",store.read()!!.getString("state"))
            assertContentEquals(byteArrayOf(1,2),store.resultFile.readBytes())
            assertFails { store.create(novel) }
            assertFails { store.saveResult(byteArrayOf(3)) }
            assertContentEquals(byteArrayOf(1,2),store.resultFile.readBytes())
        } finally { root.deleteRecursively() }
    }
    @Test fun `completed file after a crash can be registered without overwriting`() {
        val root = Files.createTempDirectory("epinal-kotlin-recover").toFile()
        try {
            val store=NovelJobStore(root)
            store.create(Novel("roman","Titre","Auteur","",1))
            store.patch(mapOf("state" to "running"))
            store.resultFile.writeBytes(byteArrayOf(1,2))
            assertFails { store.saveResult(byteArrayOf(3)) }
            assertContentEquals(byteArrayOf(1,2),store.resultFile.readBytes())
            store.saveResult(byteArrayOf(1,2))
            assertEquals("ready",store.read()!!.getString("state"))
        } finally {root.deleteRecursively()}
    }

}
