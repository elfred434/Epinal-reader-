package com.epinal.reader

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.epinal.core.LegacyBookImporter
import com.epinal.core.LegacySnapshot
import com.epinal.core.NovelJobStore
import com.epinal.core.TypedPreferences
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class PendingChapterDownloadDeviceTest {
    @Test
    fun preparesPendingDownloadWithoutTouchingFlutterData() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val snapshots = File(ctx.filesDir, "legacy-snapshots")
        val target = File(ctx.filesDir, "legacy-import")
        val ops = File(ctx.filesDir, "native-operations")
        assertFalse(snapshots.exists()); assertFalse(target.exists()); assertFalse(ops.exists())
        val source = File(ctx.cacheDir, "pending-dl-${UUID.randomUUID()}")
        try {
            val books = File(source, "books"); assertTrue(books.mkdirs())
            val book = org.json.JSONObject().put("id", "legacy-1").put("title", "Roman en attente").put("author", "Auteur")
                .put("onlineSlug", "roman").put("onlinePending", true)
                .put("onlineDescription", "Description").put("onlineChapterCount", 7)
                .put("onlineCoverUrl", "https://example.test/cover.jpg")
            val prefs = TypedPreferences.encode(mapOf("flutter.library.v2" to org.json.JSONArray().put(book).toString()))
            val snap = LegacySnapshot.create(source, prefs, snapshots)
            LegacyBookImporter.importCopies(snap, target)
            val prefsBefore = File(snap, "preferences.json").readBytes()
            val first = PendingChapterDownload.prepare(ctx, "legacy-1")
            assertTrue(first.created)
            val job = NovelJobStore(ops).read()!!
            assertEquals("queued", job.getString("state"))
            assertEquals("legacy-1", job.getString("legacyBookId"))
            assertEquals("roman", job.getString("slug"))
            assertEquals("Description", job.getString("description"))
            val second = PendingChapterDownload.prepare(ctx, "legacy-1")
            assertFalse(second.created)
            assertArrayEquals(prefsBefore, File(snap, "preferences.json").readBytes())
            LegacySnapshot.verify(snap)
            // Preparation never starts the service; the operation stays resumable from Opérations.
            assertFalse(NovelDownloadService.active.get())
        } finally {
            snapshots.deleteRecursively(); target.deleteRecursively(); ops.deleteRecursively(); source.deleteRecursively()
        }
    }
}
