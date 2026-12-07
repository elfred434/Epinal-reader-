package com.epinal.reader

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.epinal.core.LegacyLibrary

/** A read-only shell. This is deliberately NOT the stable application. */
class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 40, 32, 24)
            setBackgroundColor(0xfff7f7f2.toInt())
        }
        val title = TextView(this).apply { text = "Épinal · Prototype Kotlin"; textSize = 24f }
        val notice = TextView(this).apply {
            text = "Version de développement incomplète. Ce prototype ne remplace pas Épinal et ne peut pas accéder à sa bibliothèque privée. Aucun livre n’est modifié."
            textSize = 16f
            setPadding(0, 24, 0, 24)
        }
        layout.addView(title); layout.addView(notice)
        val legacyPrefs = getSharedPreferences("FlutterSharedPreferences", MODE_PRIVATE)
        val raw = legacyPrefs.getString("flutter.library.v2", null)
        val label = TextView(this).apply {
            text = try {
                if (raw == null) "Aucune bibliothèque présente dans ce prototype isolé."
                else "Index de bibliothèque détecté : ${LegacyLibrary.parse(raw).size} livre(s). Lecture seule."
            } catch (_: Exception) { "Index illisible : les données originales restent intactes." }
            textSize = 15f
            gravity = Gravity.START
        }
        layout.addView(label)
        setContentView(ScrollView(this).apply { addView(layout) })
    }
}
