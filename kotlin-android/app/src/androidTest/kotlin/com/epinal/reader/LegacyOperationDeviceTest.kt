package com.epinal.reader

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.epinal.core.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Runs on a real Android filesystem without touching prototype or Flutter data. */
@RunWith(AndroidJUnit4::class)
class LegacyOperationDeviceTest {
    @Test fun unfinishedNewNovelReusesVerifiedFlutterChapterOnAndroid() {
        val ctx=ApplicationProvider.getApplicationContext<Context>()
        val root=File(ctx.cacheDir,"operation-fixture-${UUID.randomUUID()}")
        try {
            val src=File(root,"flutter")
            val job=File(src,"novel-operations");assertTrue(job.mkdirs())
            File(job,"status.json").writeText(JSONObject().put("slug","roman").put("title","Titre").put("author","Auteur").put("chapterCount",2).put("state","running").put("refresh",false).put("restart",false).toString())
            val cache=File(src,"novel-downloads/roman");assertTrue(cache.mkdirs())
            File(cache,"manifest.json").writeText(JSONObject().put("hash","a942d28d9ac9f4b20cb946a87cdb77a76669c4edbb363b26b3654df635d4e2a9").put("refresh",false).toString())
            val chapter=File(cache,"1.json");chapter.writeText("[\"Sauvegardé\"]")
            val snap=LegacySnapshot.create(src,TypedPreferences.encode(emptyMap<String,Any>()),File(root,"backup"))
            val dest=File(root,"native-downloads");val store=NovelJobStore(File(root,"native-operations"))
            var calls=0
            val list=listOf(Chapter("1","Un"),Chapter("2","Deux"))
            val api=object:NovelSource {
                override fun chapters(slug:String)=list
                override fun content(slug:String,chapter:Chapter):List<String> { calls++; return listOf("Chapitre ${chapter.number}") }
            }
            LegacyOperationRecovery.prepare(snap,dest,store,api)
            assertEquals("queued",store.read()!!.getString("state"))
            val collected=NovelDownloader(api,DownloadCache(dest),parallel=1,intervalMillis=0).collect("roman",false) {false}
            assertEquals(listOf("Sauvegardé"),collected.content["1"])
            assertEquals(1,calls)
            assertEquals("[\"Sauvegardé\"]",chapter.readText())
            LegacyOperationRecovery.prepare(snap,dest,store,api)
            assertEquals("queued",store.read()!!.getString("state"))
        } finally {root.deleteRecursively()}
    }
}
