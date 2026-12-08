package com.epinal.reader

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.FileProvider
import com.epinal.core.ReadingPositionCode
import com.epinal.core.TestRelease
import com.epinal.core.TestUpdateClient
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors

/** Test channel only; Android's installer always asks the user for confirmation. */
class TestUpdaterActivity:ThemedActivity() {
    private val io=Executors.newSingleThreadExecutor()
    private lateinit var status:TextView
    private lateinit var check:Button
    private var busy=false
    private var downloaded:Pair<TestRelease,File>?=null
    private fun dp(n:Int)=(resources.displayMetrics.density*n).toInt()
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        if(packageName!="com.epinal.reader.romanstest") {finish();return}
        val root=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(20),dp(20),dp(20))}
        root.addView(Button(this).apply {text="← Bibliothèque";isAllCaps=false;setOnClickListener {finish()}})
        root.addView(TextView(this).apply {text="Mises à jour · canal test";textSize=24f})
        root.addView(TextView(this).apply {text="Seules les préversions du canal test sont proposées. La version stable reste indépendante."})
        status=TextView(this).apply {text="Vérifiez les nouvelles versions.";setPadding(0,dp(20),0,dp(20))};root.addView(status)
        check=Button(this).apply {text="Vérifier";isAllCaps=false;setOnClickListener {checkForUpdate()}};root.addView(check)
        setContentView(root)
    }
    private fun installedBuild():Int {
        @Suppress("DEPRECATION") val p=packageManager.getPackageInfo(packageName,0)
        val version=if(Build.VERSION.SDK_INT>=28) p.longVersionCode else @Suppress("DEPRECATION") p.versionCode.toLong()
        if(version<0 || version>Int.MAX_VALUE) throw IllegalStateException("Version installée invalide.")
        return version.toInt()
    }
    private fun checkForUpdate() {
        if(busy) return
        val ready=downloaded
        if(ready!=null) {install(ready.first,ready.second);return}
        busy=true;check.isEnabled=false;status.text="Vérification…"
        io.execute {
            try {
                val release=TestUpdateClient().check(installedBuild())
                runOnUiThread {
                    if(isFinishing || isDestroyed) return@runOnUiThread
                    busy=false;check.isEnabled=true
                    if(release==null) status.text="Aucune mise à jour test disponible."
                    else {
                        status.text="Version test ${release.build} disponible."
                        AlertDialog.Builder(this).setTitle("Télécharger la version test ${release.build} ?")
                            .setMessage("L’APK sera vérifié avant de demander son installation. Vos données restent dans l’application de test.")
                            .setNegativeButton("Annuler",null).setPositiveButton("Télécharger") {_,_->download(release)}.show()
                    }
                }
            } catch(e:Exception) {runOnUiThread {if(!isFinishing && !isDestroyed) {busy=false;check.isEnabled=true;status.text="Vérification impossible : ${e.message}"}}}
        }
    }
    private fun download(release:TestRelease) {
        if(busy) return
        busy=true;check.isEnabled=false;status.text="Téléchargement et vérification…"
        io.execute {
            try {
                val file=TestUpdateClient().download(release,File(cacheDir,"updates"))
                verifyApk(release,file)
                runOnUiThread {if(!isFinishing && !isDestroyed) {busy=false;check.isEnabled=true;check.text="Installer la mise à jour";downloaded=release to file;status.text="APK vérifié : version ${release.build}."}}
            } catch(e:Exception) {runOnUiThread {if(!isFinishing && !isDestroyed) {busy=false;check.isEnabled=true;status.text="Téléchargement impossible : ${e.message}"}}}
        }
    }
    @Suppress("DEPRECATION")
    private fun verifyApk(release:TestRelease,file:File) {
        if(!file.isFile || ReadingPositionCode.hashFile(file)!=release.sha256) throw IllegalStateException("Empreinte APK incorrecte.")
        val flags=if(Build.VERSION.SDK_INT>=28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val archive=packageManager.getPackageArchiveInfo(file.absolutePath,flags) ?: throw IllegalStateException("APK illisible.")
        val version=if(Build.VERSION.SDK_INT>=28) archive.longVersionCode else archive.versionCode.toLong()
        if(archive.packageName!="com.epinal.reader.romanstest" || version!=release.build.toLong() || version<=installedBuild()) throw IllegalStateException("Identité ou version APK incorrecte.")
        val signatures=if(Build.VERSION.SDK_INT>=28) archive.signingInfo?.apkContentsSigners else archive.signatures
        if(signatures==null || signatures.size!=1) throw IllegalStateException("Signature APK invalide.")
        val digest=MessageDigest.getInstance("SHA-256").digest(signatures.single().toByteArray()).joinToString(""){"%02x".format(it.toInt() and 255)}
        if(digest!="ad9d5393558f86eff35202c52a65d21aab2eaf95c6a353fd60e18fef665395a1") throw IllegalStateException("Certificat APK incorrect.")
    }
    private fun install(release:TestRelease,file:File) {
        if(Build.VERSION.SDK_INT>=26 && !packageManager.canRequestPackageInstalls()) {
            status.text="Autorisez l’installation depuis cette application, puis revenez et appuyez sur Installer."
            try {startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:$packageName")))}
            catch(e:Exception) {status.text="Autorisation d’installation indisponible : ${e.message}"}
            return
        }
        busy=true;check.isEnabled=false;status.text="Nouvelle vérification de l’APK…"
        io.execute {
            try {
                verifyApk(release,file)
                runOnUiThread {
                    if(isFinishing || isDestroyed) return@runOnUiThread
                    busy=false;check.isEnabled=true
                    try {
                        val uri=FileProvider.getUriForFile(this,"$packageName.updates",file)
                        startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                        status.text="Confirmez la mise à jour dans l’installateur Android."
                    } catch(e:Exception) {status.text="Installation impossible : ${e.message}"}
                }
            } catch(e:Exception) {runOnUiThread {if(!isFinishing && !isDestroyed) {busy=false;check.isEnabled=true;downloaded=null;check.text="Vérifier";status.text="APK refusé : ${e.message}"}}}
        }
    }
    override fun onDestroy() {io.shutdown();super.onDestroy()}
}
