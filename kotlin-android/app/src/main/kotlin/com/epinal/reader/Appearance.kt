package com.epinal.reader

import android.app.Activity
import android.content.Context
import android.os.Bundle

object Appearance {
    private val modes=setOf("light","dark","comfort")
    fun mode(context:Context):String {
        val saved=context.getSharedPreferences("kotlin-reader-appearance",Context.MODE_PRIVATE).all["appMode"] as? String
        val flutter=context.getSharedPreferences("FlutterSharedPreferences",Context.MODE_PRIVATE).all["flutter.app.appearance"] as? String
        return (saved ?: flutter).takeIf {it in modes} ?: "light"
    }
    fun save(context:Context,mode:String):Boolean {
        require(mode in modes)
        val theme=when(mode) {"dark"->2;"comfort"->3;else->0}
        return context.getSharedPreferences("kotlin-reader-appearance",Context.MODE_PRIVATE).edit().putString("appMode",mode).putInt("theme",theme).commit()
    }
    fun surface(context:Context)=when(mode(context)) {"dark"->0xff151c18.toInt();"comfort"->0xffeee9d8.toInt();else->0xfff7f7f2.toInt()}
    fun card(context:Context)=when(mode(context)) {"dark"->0xff253129.toInt();"comfort"->0xfff7f1df.toInt();else->0xffffffff.toInt()}
    fun text(context:Context)=if(mode(context)=="dark") 0xffe4e9e1.toInt() else 0xff1d2b22.toInt()
    fun secondary(context:Context)=if(mode(context)=="dark") 0xffb2c8ad.toInt() else 0xff526d55.toInt()
    fun theme(context:Context)=when(mode(context)) {"dark"->R.style.AppTheme_Dark;"comfort"->R.style.AppTheme_Comfort;else->R.style.AppTheme}
}

/** Apply a changed preference when returning from settings, before inflating views. */
open class ThemedActivity:Activity() {
    private var appliedMode="light"
    override fun onCreate(savedInstanceState:Bundle?) {
        appliedMode=Appearance.mode(this);setTheme(Appearance.theme(this));super.onCreate(savedInstanceState)
    }
    override fun onResume() {
        super.onResume()
        if(appliedMode!=Appearance.mode(this)) recreate()
    }
}
