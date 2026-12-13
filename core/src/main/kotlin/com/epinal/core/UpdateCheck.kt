package com.epinal.core

/**
 * Vérification des mises à jour sur GitHub Releases, inspirée de update.dart :
 * tag `v1.0.N` → build N, asset `Epinal.apk`, empreinte `sha256:<64 hex>`,
 * adresse de téléchargement strictement attendue. Une version <= la version
 * installée n'est pas une mise à jour.
 */
object UpdateCheck {
    const val REPO_OWNER = "elfred434"
    const val REPO_NAME = "Epinal-Kotlin"
    const val ASSET_NAME = "Epinal.apk"
    const val API_LATEST = "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/releases/latest"

    fun parseRelease(releaseJson: String, installedBuild: Int): AppUpdate? {
        val tag = Regex("\"tag_name\"\\s*:\\s*\"([^\"]+)\"").find(releaseJson)?.groupValues?.get(1)
            ?: throw IllegalArgumentException("Version GitHub non reconnue.")
        val match = Regex("^v1\\.0\\.(\\d+)$").find(tag)
            ?: throw IllegalArgumentException("Version GitHub non reconnue.")
        val build = match.groupValues[1].toInt()
        if (build <= installedBuild) return null
        val draft = Regex("\"draft\"\\s*:\\s*true").containsMatchIn(releaseJson)
        if (draft) return null
        val assets = Regex("\"assets\"\\s*:\\s*\\[").containsMatchIn(releaseJson)
        if (!assets) throw IllegalArgumentException("APK absent de la version publiée.")
        val url = Regex("\"browser_download_url\"\\s*:\\s*\"([^\"]*?/releases/download/[^\"]+)\"")
            .find(releaseJson)?.groupValues?.get(1)
            ?: throw IllegalArgumentException("APK absent de la version publiée.")
        val expected = "https://github.com/$REPO_OWNER/$REPO_NAME/releases/download/$tag/$ASSET_NAME"
        if (url != expected) throw IllegalArgumentException("Adresse de téléchargement incorrecte.")
        val digest = Regex("\"digest\"\\s*:\\s*\"(sha256:[a-f0-9]{64})\"").find(releaseJson)?.groupValues?.get(1)
            ?: throw IllegalArgumentException("Empreinte SHA-256 absente ou invalide.")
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
