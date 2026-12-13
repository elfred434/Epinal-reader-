package com.epinal.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * Vérification des mises à jour sur GitHub Releases, inspirée de update.dart :
 * tags `kotlin-v1.0.N` (canal dédié à cette application, sans collision avec
 * les tags `v1.0.N` du produit Flutter), asset `Epinal.apk`, empreinte
 * `sha256:<64 hex>`, adresse de téléchargement strictement attendue. Une
 * version <= la version installée n'est pas une mise à jour.
 *
 * Le dépôt cible est paramétrable (BuildConfig côté application) pour permettre
 * une migration du code vers un dépôt dédié sans modifier ce module.
 */
object UpdateCheck {
    const val DEFAULT_OWNER = "elfred434"
    const val DEFAULT_REPO = "Epinal-reader-"
    const val DEFAULT_TAG_PREFIX = "kotlin-v"
    const val ASSET_NAME = "Epinal.apk"

    fun apiReleases(owner: String = DEFAULT_OWNER, repo: String = DEFAULT_REPO): String =
        "https://api.github.com/repos/$owner/$repo/releases?per_page=100"

    /** Tags acceptés : <prefix>1.0.N (ex. kotlin-v1.0.7). */
    fun tagRegex(prefix: String = DEFAULT_TAG_PREFIX): Regex =
        Regex("^" + Regex.escape(prefix) + "1\\.0\\.(\\d+)$")

    /**
     * @param listJson corps de l'endpoint « releases » (tableau JSON)
     * @return la plus récente des mises à jour supérieures à la version
     * installée, ou null. Les brouillons et les autres familles de tags sont
     * ignorés ; les releases malformées sont ignorées silencieusement sauf
     * quand une release valide candidate a un asset incorrect (erreur).
     */
    fun parseReleases(
        listJson: String,
        installedBuild: Int,
        owner: String = DEFAULT_OWNER,
        repo: String = DEFAULT_REPO,
        prefix: String = DEFAULT_TAG_PREFIX,
    ): AppUpdate? {
        val array = try {
            JSONArray(listJson)
        } catch (_: Exception) {
            throw IllegalArgumentException("Réponse GitHub illisible.")
        }
        val regex = tagRegex(prefix)
        var best: AppUpdate? = null
        for (i in 0 until array.length()) {
            val release = array.optJSONObject(i) ?: continue
            if (release.optBoolean("draft")) continue
            val tag = release.optString("tag_name")
            val match = regex.matchEntire(tag) ?: continue
            val build = match.groupValues[1].toIntOrNull() ?: continue
            if (build <= installedBuild) continue
            val update = parseCandidate(release, build, tag, owner, repo)
            if (best == null || update.build > best.build) best = update
        }
        return best
    }

    private fun parseCandidate(
        release: JSONObject,
        build: Int,
        tag: String,
        owner: String,
        repo: String,
    ): AppUpdate {
        val assets = release.optJSONArray("assets")
            ?: throw IllegalArgumentException("APK absent de la version publiée.")
        var found: JSONObject? = null
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            if (asset.optString("name") == ASSET_NAME) { found = asset; break }
        }
        val asset = found ?: throw IllegalArgumentException("APK absent de la version publiée.")
        val url = asset.optString("browser_download_url")
        val expected = "https://github.com/$owner/$repo/releases/download/$tag/$ASSET_NAME"
        if (url != expected) throw IllegalArgumentException("Adresse de téléchargement incorrecte.")
        val digest = asset.optString("digest")
        if (!Regex("^sha256:[a-f0-9]{64}$").matches(digest)) {
            throw IllegalArgumentException("Empreinte SHA-256 absente ou invalide.")
        }
        return AppUpdate(build, tag, url, digest.substring(7))
    }

    /** Contrôle du fichier téléchargé : empreinte attendue. */
    fun verifyDigest(fileSha256Hex: String, expected: String) {
        if (!Regex("^[a-f0-9]{64}$").matches(expected)) {
            throw IllegalArgumentException("Empreinte attendue invalide.")
        }
        if (!fileSha256Hex.equals(expected, ignoreCase = true)) {
            throw IllegalArgumentException("L’empreinte de l’APK ne correspond pas.")
        }
    }
}
