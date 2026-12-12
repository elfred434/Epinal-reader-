package com.epinal.reader

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.epinal.core.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Performance baselines: cold open of a book and page-turn latency on the CI
 * emulator. Budgets are deliberately generous — they exist to catch
 * catastrophic regressions (multi-second stalls, deadlocks), not micro-drift.
 * Actual numbers are logged as PERF_METRIC lines.
 */
@RunWith(AndroidJUnit4::class)
class PerformanceDeviceTest {
    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()

    @Test
    fun bookOpeningAndPageTurnsStayWithinBudget() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val root = File(ctx.filesDir, "native-library")
        val reader = ctx.getSharedPreferences("experimental-cfi-reader", Context.MODE_PRIVATE)
        val appearance = ctx.getSharedPreferences("kotlin-reader-appearance", Context.MODE_PRIVATE)
        val flutter = ctx.getSharedPreferences("FlutterSharedPreferences", Context.MODE_PRIVATE)
        var key = ""
        try {
            assertTrue(flutter.edit().putString("flutter.reader.mode", "rightToLeft").commit())
            // A chapter long enough to span several pages, so every turn must advance.
            val paragraphs = (0 until 240).map { "Paragraphe $it — texte du lecteur Épinal suffisamment long pour remplir plusieurs pages successives." }
            val chapters = listOf(Chapter("1", "Premier"), Chapter("2", "Second"))
            val bytes = EpubBuilder.build(
                Novel("perf", "Livre performance", "Auteur", "", 2),
                CollectedNovel(chapters, mapOf("1" to paragraphs, "2" to listOf("Second chapitre court")))
            )
            val lib = NativeLibrary(root)
            val book = lib.import(bytes.inputStream())
            key = "native.${book.id}"
            val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            val width = device.displayWidth
            val height = device.displayHeight

            val startAll = SystemClock.uptimeMillis()
            ActivityScenario.launch<CfiReaderActivity>(
                Intent(ctx, CfiReaderActivity::class.java).putExtra("bookId", book.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ).use { scenario ->
                fun awaitReady() {
                    val deadline = SystemClock.uptimeMillis() + 90000
                    var screen = ""
                    while (SystemClock.uptimeMillis() < deadline) {
                        scenario.onActivity { a -> screen = views(a.window.decorView).filterIsInstance<TextView>().joinToString(" | ") { it.text.toString() } }
                        if (screen.contains("expérimental · ouvert")) return
                        if (screen.contains("Ouverture impossible")) break
                        SystemClock.sleep(250)
                    }
                    fail("Lecteur indisponible : $screen")
                }
                awaitReady()
                val startupMs = SystemClock.uptimeMillis() - startAll

                fun pageText(): String {
                    var result = ""
                    val latch = CountDownLatch(1)
                    scenario.onActivity { a ->
                        views(a.window.decorView).filterIsInstance<WebView>().single().evaluateJavascript(
                            "Array.from(document.querySelectorAll('iframe')).map(x=>{try{return x.contentDocument.body.innerText}catch(e){return ''}}).join(' | ')"
                        ) { v -> result = v.orEmpty(); latch.countDown() }
                    }
                    assertTrue("Lecture de la page impossible", latch.await(20, TimeUnit.SECONDS))
                    return result
                }

                val turns = mutableListOf<Long>()
                repeat(5) { index ->
                    val before = pageText()
                    assertTrue("La page initiale est vide", before.isNotBlank())
                    val turnStart = SystemClock.uptimeMillis()
                    // Right-to-left mode: the finger moves right to advance to the next page.
                    device.swipe(width * 25 / 100, height * 55 / 100, width * 75 / 100, height * 55 / 100, 24)
                    val deadline = SystemClock.uptimeMillis() + 8000
                    var after = before
                    while (SystemClock.uptimeMillis() < deadline && after == before) {
                        SystemClock.sleep(150)
                        after = pageText()
                    }
                    val turnMs = SystemClock.uptimeMillis() - turnStart
                    assertNotEquals("Le tour de page ${index + 1} n'a pas avancé", before, after)
                    assertTrue("Tour de page ${index + 1} trop lent : ${turnMs}ms", turnMs < 8000)
                    turns += turnMs
                }

                val usedMb = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / (1024 * 1024)
                val summary = "startup_ms=$startupMs turns_ms=$turns heap_used_mb=$usedMb"
                Log.i("EpinalPerf", summary)
                println("PERF_METRIC $summary")
                assertTrue("Ouverture de livre trop lente : ${startupMs}ms", startupMs < 45000)
            }
        } finally {
            root.deleteRecursively()
            appearance.edit().clear().commit()
            flutter.edit().clear().commit()
            reader.all.keys.filter { it.startsWith(key) }.forEach { reader.edit().remove(it).commit() }
        }
    }
}
