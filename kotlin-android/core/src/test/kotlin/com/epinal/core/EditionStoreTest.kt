package com.epinal.core

import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.*

class EditionStoreTest {
    private fun book(first:String,extra:Boolean):ByteArray {
        val chapters=if(extra) listOf(Chapter("1","Un"),Chapter("2","Deux")) else listOf(Chapter("1","Un"))
        return EpubBuilder.build(Novel("edition","Roman","Auteur","",chapters.size),CollectedNovel(chapters,mapOf("1" to listOf(first))+(if(extra) mapOf("2" to listOf("Suite")) else emptyMap())))
    }
    @Test fun `interrupted activation is safe and previous edition is restorable`() {
        val dir=Files.createTempDirectory("epinal-edition-store").toFile()
        try {
            val base=dir.resolve("base.epub");val incoming=dir.resolve("incoming.epub")
            val original=book("Ancien",false);base.writeBytes(original);incoming.writeBytes(book("Corrigé",true))
            val hash=ReadingPositionCode.hashFile(base);val id="legacy:original-book";val store=EditionStore(dir.resolve("overlay"))
            val review=EditionUpdates.compare(base,incoming);val decisions=review.conflicts.associate {it.path to false}
            val saved=EditionResume("epubcfi(/6/2!/4/2:3)",0.3)
            assertFailsWith<IllegalStateException> {store.apply(id,base,hash,incoming,review,decisions,saved) {throw IllegalStateException("interruption")}}
            assertEquals(hash,store.current(id,base,hash).hash);assertContentEquals(original,base.readBytes())
            val changed=store.apply(id,base,hash,incoming,review,decisions,saved)
            assertNotEquals(hash,changed.hash);assertTrue(changed.hasPrevious)
            assertTrue(EpubArchive(changed.file).resource("OEBPS/chapter-1.xhtml").toString(Charsets.UTF_8).contains("Corrigé"))
            assertFailsWith<IllegalStateException> {store.restore(id,base,hash) {throw IllegalStateException("interruption")}}
            assertEquals(changed.hash,store.current(id,base,hash).hash)
            val restored=store.restore(id,base,hash)
            assertEquals(hash,restored.hash);assertFalse(restored.hasPrevious);assertEquals(saved,restored.pendingResume)
            assertEquals(saved,store.current(id,base,hash).pendingResume)
            assertFailsWith<java.io.IOException> {store.acknowledgeResume(id,base,hash,changed.hash)}
            assertNull(store.acknowledgeResume(id,base,hash,hash).pendingResume)
            assertContentEquals(original,base.readBytes())
        } finally {dir.deleteRecursively()}
    }
    @Test fun `refuses stale reviews and corrupted base without altering the pointer`() {
        val dir=Files.createTempDirectory("epinal-edition-store-stale").toFile()
        try {
            val base=dir.resolve("base.epub");val incoming=dir.resolve("incoming.epub");base.writeBytes(book("Avant",false));incoming.writeBytes(book("Après",true))
            val bytes=base.readBytes();val hash=ReadingPositionCode.hashFile(base);val store=EditionStore(dir.resolve("overlay"));val id="native:$hash"
            val review=EditionUpdates.compare(base,incoming);val choices=review.conflicts.associate {it.path to true}
            incoming.writeBytes(book("Modifiée",true))
            assertFailsWith<java.io.IOException> {store.apply(id,base,hash,incoming,review,choices,EditionResume(null,0.0))}
            assertEquals(hash,store.current(id,base,hash).hash)
            base.writeBytes(byteArrayOf(1,2,3))
            assertFailsWith<java.io.IOException> {store.current(id,base,hash)}
            base.writeBytes(bytes);assertEquals(hash,store.current(id,base,hash).hash)
        } finally {dir.deleteRecursively()}
    }

    @Test fun `remove drops journal and orphaned overlays but keeps shared editions`() {
        val dir=Files.createTempDirectory("epinal-edition-remove").toFile()
        try {
            val base=dir.resolve("base.epub");val incoming=dir.resolve("incoming.epub")
            base.writeBytes(book("Avant",false));incoming.writeBytes(book("Après",true))
            val hash=ReadingPositionCode.hashFile(base);val store=EditionStore(dir.resolve("overlay"))
            val review=EditionUpdates.compare(base,incoming);val choices=review.conflicts.associate {it.path to true}
            val id1="native:$hash";val id2="legacy:other-book"
            val applied1=store.apply(id1,base,hash,incoming,review,choices,EditionResume(null,0.0))
            val applied2=store.apply(id2,base,hash,incoming,review,choices,EditionResume(null,0.0))
            assertEquals(applied1.hash,applied2.hash)
            val overlay=dir.resolve("overlay/books/${applied1.hash}.epub");assertTrue(overlay.isFile)
            assertEquals(0,store.remove(id1))
            assertTrue(overlay.isFile,"Shared overlay must survive while another record references it")
            assertEquals(applied2.hash,store.current(id2,base,hash).hash)
            assertEquals(1,store.remove(id2))
            assertFalse(overlay.isFile)
            assertEquals(0,store.remove(id2))
            assertContentEquals(book("Avant",false),base.readBytes())
            assertEquals(hash,store.current(id1,base,hash).hash)
        } finally {dir.deleteRecursively()}
    }
    @Test fun `concurrent applies keep every edition isolated`() {
        val dir=Files.createTempDirectory("epinal-edition-concurrent").toFile()
        try {
            val store=EditionStore(dir.resolve("overlay"))
            val ids=(1..3).map{"legacy:perfbook$it"}
            val bases=(1..3).map{i->dir.resolve("base$i.epub").also{it.writeBytes(book("Base $i",false))}}
            val incomings=(1..3).map{i->dir.resolve("incoming$i.epub").also{it.writeBytes(book("Édition $i",true))}}
            val hashes=bases.map{ReadingPositionCode.hashFile(it)}
            val reviews=(0..2).map{i->EditionUpdates.compare(bases[i],incomings[i])}
            val choices=reviews.map{r->r.conflicts.associate{it.path to false}}
            val gate=CyclicBarrier(3)
            val pool=Executors.newFixedThreadPool(3)
            try {
                val futures=(0..2).map{i->pool.submit(Callable {
                    gate.await(10,TimeUnit.SECONDS)
                    store.apply(ids[i],bases[i],hashes[i],incomings[i],reviews[i],choices[i],EditionResume(null,0.0))
                })}
                val views=futures.map{it.get(30,TimeUnit.SECONDS)}
                (0..2).forEach{i->
                    val current=store.current(ids[i],bases[i],hashes[i])
                    assertNotEquals(hashes[i],current.hash)
                    assertTrue(EpubArchive(current.file).resource("OEBPS/chapter-1.xhtml").toString(Charsets.UTF_8).contains("Édition ${i+1}"))
                    assertTrue(dir.resolve("overlay/books/${views[i].hash}.epub").isFile,"Overlay $i absent")
                    assertContentEquals(book("Base ${i+1}",false),bases[i].readBytes(),"Base $i modifiée")
                }
            } finally {pool.shutdownNow()}
        } finally {dir.deleteRecursively()}
    }
}
