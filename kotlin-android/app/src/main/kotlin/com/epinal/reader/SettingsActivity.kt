package com.epinal.reader

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class SettingsActivity:ThemedActivity() {
    private fun dp(n:Int)=(resources.displayMetrics.density*n).toInt()
    private fun button(label:String,action:()->Unit)=Button(this).apply {text=label;isAllCaps=false;setOnClickListener {action()}}
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        val root=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(16),dp(20),dp(16))}
        root.addView(button("← Bibliothèque") {finish()})
        root.addView(TextView(this).apply {text="Paramètres";textSize=24f})
        val current=Appearance.mode(this)
        val labels=arrayOf("Clair","Sombre","Confort visuel");val values=arrayOf("light","dark","comfort")
        root.addView(button("Apparence · ${labels[values.indexOf(current)]}") {
            AlertDialog.Builder(this).setTitle("Apparence").setSingleChoiceItems(labels,values.indexOf(current)) {dialog,index ->
                dialog.dismiss()
                if(values[index]!=current) {
                    if(Appearance.save(this,values[index])) recreate()
                    else Toast.makeText(this,"Enregistrement impossible.",Toast.LENGTH_LONG).show()
                }
            }.setNegativeButton("Annuler",null).show()
        })
        root.addView(button("Gérer les catégories") {startActivity(Intent(this,CategoriesActivity::class.java))})
        if(packageName=="com.epinal.reader.romanstest") root.addView(button("Vérifier les mises à jour test") {startActivity(Intent(this,TestUpdaterActivity::class.java))})
        @Suppress("DEPRECATION") val info=packageManager.getPackageInfo(packageName,0)
        root.addView(TextView(this).apply {text="Version : ${info.versionName ?: "—"}";setPadding(0,dp(18),0,0)})
        setContentView(ScrollView(this).apply {addView(root)})
    }
}
