package com.epinal.reader

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.epinal.core.LegacySnapshot
import com.epinal.core.LegacySnapshotExport
import com.epinal.core.TypedPreferences
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.zip.ZipInputStream

@RunWith(AndroidJUnit4::class)
class LegacySnapshotExportDeviceTest {
    @Test fun exportOnAndroidIsPortableAndLeavesSourceUnchanged() {
        val ctx=ApplicationProvider.getApplicationContext<Context>()
        val root=File(ctx.cacheDir,"backup-fixture-${UUID.randomUUID()}")
        try {
            val src=File(root,"flutter/books");assertTrue(src.mkdirs())
            File(src,"test.epub").writeText("epub original")
            val prefs=TypedPreferences.encode(mapOf("flutter.library.v2" to "[]","flutter.reader.font" to 18))
            val snapshot=LegacySnapshot.create(src.parentFile!!,prefs,File(root,"snapshot"))
            val zip=File(root,"export.zip")
            zip.outputStream().use {LegacySnapshotExport.write(snapshot,it)}
            val restored=File(root,"restored");assertTrue(restored.mkdirs())
            ZipInputStream(zip.inputStream()).use { input ->
                while(true) {
                    val e=input.nextEntry ?: break
                    assertFalse(e.name.startsWith("/"));assertFalse(e.name.split('/').contains(".."))
                    val file=File(restored,e.name);file.parentFile?.mkdirs();file.outputStream().use {input.copyTo(it)};input.closeEntry()
                }
            }
            LegacySnapshot.verify(restored)
            assertEquals(prefs,File(restored,"preferences.json").readText())
            assertEquals("epub original",File(src,"test.epub").readText())
        } finally {root.deleteRecursively()}
    }
}
