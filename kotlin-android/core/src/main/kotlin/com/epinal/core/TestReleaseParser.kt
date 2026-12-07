package com.epinal.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URI

/** Strict metadata selection for the test channel only. No downloads or installation here. */
data class TestRelease(val build:Int,val tag:String,val url:String,val sha256:String)
object TestReleaseParser {
    private val tag=Regex("^epinal-test-v([1-9][0-9]*)$")
    private const val assetName="Epinal-Romans-Test.apk"
    fun select(releases:JSONArray,installedBuild:Int):TestRelease? {
        if(installedBuild<0 || releases.length()>1000) throw IOException("Liste de versions invalide.")
        val candidates=mutableListOf<Pair<Int,JSONObject>>()
        for(i in 0 until releases.length()) {
            val item=releases.optJSONObject(i) ?: continue
            if(item.opt("draft")!=false || item.opt("prerelease")!=true) continue
            val m=tag.matchEntire(item.optString("tag_name")) ?: continue
            val number=m.groupValues[1].toIntOrNull() ?: throw IOException("Numéro de version test invalide.")
            candidates.add(number to item)
        }
        val newest=candidates.maxByOrNull {it.first} ?: return null
        if(candidates.count {it.first==newest.first}>1) throw IOException("Versions test ambiguës.")
        if(newest.first<=installedBuild) return null
        val release=newest.second;val releaseTag=release.getString("tag_name")
        val assets=release.optJSONArray("assets") ?: throw IOException("Liste des APK absente.")
        val matches=(0 until assets.length()).mapNotNull {assets.optJSONObject(it)}.filter {it.optString("name")==assetName}
        if(matches.size!=1) throw IOException("APK test absent ou ambigu.")
        val asset=matches.single();val url=asset.optString("browser_download_url")
        val uri=try {URI(url)} catch(e:Exception) {throw IOException("Adresse de téléchargement invalide.",e)}
        val expectedPath="/elfred434/Epinal-reader-/releases/download/$releaseTag/$assetName"
        if(uri.scheme!="https" || uri.host!="github.com" || uri.port!=-1 || uri.userInfo!=null || uri.rawQuery!=null || uri.rawFragment!=null || uri.rawPath!=expectedPath)
            throw IOException("Adresse de téléchargement incorrecte.")
        val digest=asset.optString("digest")
        if(!Regex("^sha256:[a-f0-9]{64}$").matches(digest)) throw IOException("Empreinte SHA-256 invalide.")
        return TestRelease(newest.first,releaseTag,url,digest.substring(7))
    }
}
