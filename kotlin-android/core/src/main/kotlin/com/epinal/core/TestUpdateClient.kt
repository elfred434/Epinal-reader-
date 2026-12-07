package com.epinal.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import java.util.UUID

/** Unauthenticated HTTPS only: never forwards credentials to redirected asset hosts. */
data class UpdateHttpResponse(val status:Int,val location:String?,val contentType:String,val body:InputStream):AutoCloseable {
    override fun close()=body.close()
}
fun interface UpdateTransport { fun get(url:URI):UpdateHttpResponse }
class UpdateHttpsTransport:UpdateTransport {
    override fun get(url:URI):UpdateHttpResponse {
        val conn=url.toURL().openConnection() as HttpURLConnection
        conn.instanceFollowRedirects=false;conn.connectTimeout=20_000;conn.readTimeout=45_000
        conn.setRequestProperty("Accept","application/vnd.github+json, application/octet-stream")
        conn.setRequestProperty("User-Agent","Epinal-Android-Test")
        try {
            val status=conn.responseCode
            val input=if(status in 200..299) conn.inputStream else conn.errorStream ?: java.io.ByteArrayInputStream(ByteArray(0))
            return UpdateHttpResponse(status,conn.getHeaderField("Location"),conn.contentType.orEmpty(),object:java.io.FilterInputStream(input) {
                override fun close() {try {super.close()} finally {conn.disconnect()}}
            })
        } catch(e:Exception) {conn.disconnect();throw e}
    }
}
class TestUpdateClient(private val transport:UpdateTransport=UpdateHttpsTransport()) {
    companion object {
        private val api=URI("https://api.github.com/repos/elfred434/Epinal-reader-/releases?per_page=100")
        private val allowedAssetHosts=setOf("github.com","release-assets.githubusercontent.com","objects.githubusercontent.com")
        private const val maxApk=200L*1024*1024
        private fun hex(data:ByteArray)=data.joinToString(""){"%02x".format(it.toInt() and 255)}
        private fun safeAsset(uri:URI) {
            if(uri.scheme!="https" || uri.host !in allowedAssetHosts || uri.userInfo!=null || uri.port !in listOf(-1,443) || uri.fragment!=null)
                throw IOException("Redirection de téléchargement non autorisée.")
        }
        private fun verifyDescriptor(release:TestRelease) {
            if(release.build<1) throw IOException("Version invalide.")
            val asset=JSONObject().put("name","Epinal-Romans-Test.apk").put("browser_download_url",release.url).put("digest","sha256:${release.sha256}")
            val row=JSONObject().put("draft",false).put("prerelease",true).put("tag_name",release.tag).put("assets",JSONArray().put(asset))
            if(TestReleaseParser.select(JSONArray().put(row),release.build-1)!=release) throw IOException("Métadonnées de mise à jour incohérentes.")
        }
    }
    fun check(installed:Int):TestRelease? = transport.get(api).use { response ->
        if(response.status==404) return null
        if(response.status!=200 || !response.contentType.contains("json",true)) throw IOException("Liste des mises à jour indisponible.")
        val out=java.io.ByteArrayOutputStream();val buffer=ByteArray(8192);var size=0
        while(true) {val n=response.body.read(buffer);if(n<0)break;size+=n;if(size>2*1024*1024) throw IOException("Réponse trop volumineuse.");out.write(buffer,0,n)}
        try { TestReleaseParser.select(JSONArray(out.toString("UTF-8")),installed) } catch(e:IOException) {throw e} catch(e:Exception) {throw IOException("Liste des mises à jour invalide.",e)}
    }
    /** Result is a private staged file. Android must still verify package, version and certificate. */
    fun download(release:TestRelease,root:File):File {
        verifyDescriptor(release)
        if(!root.exists() && !root.mkdirs()) throw IOException("Dossier de mise à jour inaccessible.")
        val dest=File(root,"update-${release.build}-${release.sha256}.apk")
        if(dest.exists()) {
            if(!dest.isFile || dest.length() !in 1..maxApk || ReadingPositionCode.hashFile(dest)!=release.sha256) throw IOException("Fichier de mise à jour existant invalide ; aucun remplacement effectué.")
            return dest
        }
        val tmp=File(root,".update-${UUID.randomUUID()}.part")
        try {
            var uri=URI(release.url);var redirects=0
            while(true) {
                safeAsset(uri)
                val response=transport.get(uri)
                val next=response.use {
                    if(it.status in setOf(301,302,303,307,308)) {
                        if(++redirects>5) throw IOException("Trop de redirections.")
                        val location=it.location ?: throw IOException("Redirection invalide.")
                        try {uri.resolve(location)} catch(e:Exception) {throw IOException("Redirection invalide.",e)}
                    } else {
                        if(it.status!=200) throw IOException("Téléchargement de l’APK impossible (${it.status}).")
                        val digest=MessageDigest.getInstance("SHA-256");var size=0L
                        FileOutputStream(tmp).use { out ->
                            val buffer=ByteArray(8192)
                            while(true) {val n=it.body.read(buffer);if(n<0)break;size+=n;if(size>maxApk)throw IOException("APK trop volumineux.");digest.update(buffer,0,n);out.write(buffer,0,n)}
                            out.flush();out.fd.sync()
                        }
                        if(size==0L || hex(digest.digest())!=release.sha256) throw IOException("Empreinte de l’APK incorrecte.")
                        null
                    }
                }
                if(next==null) break else uri=next
            }
            if(dest.exists() || !tmp.renameTo(dest)) throw IOException("Enregistrement de l’APK impossible.")
            return dest
        } finally {tmp.delete()}
    }
}
