package com.epinal.core

import org.junit.Test
import java.io.IOException
import java.nio.file.Files
import kotlin.test.*

class OnlineEditionJobTest {
    private fun book(text:String,more:Boolean):ByteArray {
        val chapters=if(more) listOf(Chapter("1","Un"),Chapter("2","Deux")) else listOf(Chapter("1","Un"))
        return EpubBuilder.build(Novel("roman","Titre","","",chapters.size),CollectedNovel(chapters,mapOf("1" to listOf(text))+(if(more) mapOf("2" to listOf("Suite")) else emptyMap())))
    }
    @Test fun updateIsReviewedAndCrashAfterActivationCanBeFinishedSafely() {
        val dir=Files.createTempDirectory("online-edition-job").toFile()
        try {
            val base=dir.resolve("original.epub");val original=book("Avant",false);base.writeBytes(original)
            val hash=ReadingPositionCode.hashFile(base);val identity="native:$hash"
            val job=NovelJobStore(dir.resolve("job"));job.create(Novel("roman","Titre","","",2),refresh=true,updateIdentity=identity)
            val operation=job.read()!!.getString("operationId");val run=job.startRun()!!.first
            assertTrue(job.saveRun(run,book("Après",true)))
            assertFailsWith<IOException> {job.importReady(NativeLibrary(dir.resolve("other")))}
            val editions=EditionStore(dir.resolve("editions"));val review=EditionUpdates.compare(base,job.resultFile)
            assertFailsWith<IOException> {job.completeUpdate(identity,operation) {editions.wasApplied(identity,base,hash,operation)}}
            assertTrue(job.resultFile.exists());assertFalse(editions.wasApplied(identity,base,hash,operation))
            editions.apply(identity,base,hash,job.resultFile,review,review.conflicts.associate {it.path to false},EditionResume(null,0.0),operation)
            assertTrue(editions.wasApplied(identity,base,hash,operation));assertContentEquals(original,base.readBytes())
            // Simulate a crash after activation and before result cleanup.
            job.completeUpdate(identity,operation) {editions.wasApplied(identity,base,hash,operation)}
            assertNull(job.read());assertFalse(job.resultFile.exists());assertNotEquals(hash,editions.current(identity,base,hash).hash)
        } finally {dir.deleteRecursively()}
    }
}
