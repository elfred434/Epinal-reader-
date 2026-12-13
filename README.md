# Épinal Kotlin

Lecteur EPUB **Épinal**, réécriture **Kotlin native** du produit Flutter :
même identité produit, mêmes fonctionnalités documentées dans
`docs/FONCTIONNALITES.txt` (sections I à VII — la section VIII décrit le
site web companion, hors périmètre de cette application Android).

- Identifiant : `com.epinal.reader.kotlin` (installable **en parallèle** du
  produit `com.epinal.reader`, sans conflit de signature)
- Min SDK 24 (Android 7), target/compile SDK 35, JDK 17, Gradle 8.7, AGP 8.5.2

## Fonctionnalités couvertes

| Section du produit | État |
|---|---|
| I. Bibliothèque locale (import, doublons, recherche, filtres, catégories, vues, reprise, couvertures, suppression) | ✅ |
| II. Lecture EPUB (moteur epub.js, sommaire + recherche interne, position CFI, signets, surlignages, notes, taille, thèmes,5 modes, confort, lecture vocale) | ✅ |
| III. Apparence et catégories (clair/sombre/confort, gestion des catégories) | ✅ |
| IV. Mises à jour (vérification GitHub Releases, téléchargement, contrôle SHA-256, installateur système) | ✅ — canal `kotlin-v1.0.N` |
| V. Gestion avancée (ajouter la suite avec revue Garder/Remplacer, rétablir la version précédente, export EPUB, transfert de position par code `EPINAL1.…`) | ✅ |
| VI. Romans en ligne (catalogue, ajouter, télécharger (12 en parallèle, arrière-plan, notification, reprise), vérifier la suite, lecture en ligne) | ✅ |
| VII. Migration depuis l'ancienne version native | ➖ non applicable (nouvelle application sans prédécesseur natif ; l'import SAF couvre l'apport de fichiers) |
| VIII. Site NovelReader Web | ⬜ hors périmètre Kotlin |

## Architecture

```
core/   module JVM pur — logique testable sans Android :
        ReadingPositionCode (EPINAL1 + contrôle d'intégrité),
        BookDiff (comparaison d'éditions, extraits, choix, refus prudents),
        NovelApi (catalogue, chapitres, safeChapterHtml, buildOnlineEpub
        à identifiants stables), UpdateCheck (tags kotlin-v1.0.N, digest
        sha256), EpubFile (conteneur/OPF/spine/couverture), LibraryStore
        (JSON atomique), Hashes
app/    application Android — bibliothèque, lecture (WebView + serveur local
        + glue reader.js), passages, paramètres, catégories, romans en ligne,
        service de téléchargement au premier plan, revue de comparaison,
        mises à jour
```

Le moteur de lecture (`epub.js`, `jszip.min.js`, `epub_cfi_utils.js`) est
celui du viewer Flutter du produit (mêmes versions), pour des repères CFI
compatibles.

## Construire

```bash
# prérequis : JDK17, SDK Android (platforms;android-35, build-tools;35.0.0)
./gradlew :core:test            #39 tests unitaires
./gradlew :app:assembleDebug    # APK debug
./gradlew :app:assembleRelease  # APK release non signé
```

## CI

Le workflow `.github/workflows/ci.yml` tourne à chaque poussée sur `main` ou
`kotlin-app` : tests `core`, APK debug + release, artefacts téléchargeables.

## Emplacement du code et migration vers un dépôt dédié

Le code vit actuellement sur la **branche `kotlin-app`** du dépôt
`elfred434/Epinal-reader-` : le jeton d'accès disponible pour l'automatisation
n'autorise pas l'écriture sur d'autres dépôt. Un dépôt vide
`elfred434/Epinal-Kotlin` est prêt à l'emploi.

Pour migrer (après avoir ajouté `Epinal-Kotlin` à la sélection de
répositories du jeton fine-grained, ou avec un jeton classique) :

```bash
./scripts/push-to-epinal-kotlin.sh
```

Le script pousse l'historique sur `main` du dépôt dédié. Le canal de mises à
jour se règle en trois lignes dans `app/build.gradle.kts`
(`UPDATE_REPO_OWNER`, `UPDATE_REPO_NAME`, `UPDATE_TAG_PREFIX`).

## Mises à jour (canal de l'application)

- Tags : `kotlin-v1.0.N` (sans collision avec les tags `v1.0.N` du produit
  Flutter), asset `Epinal.apk`, empreinte `sha256:` exigée, URL stricte
  `github.com/<owner>/<repo>/releases/download/<tag>/Epinal.apk`.
- L'application vérifie à chaque démarrage et depuis Paramètres →
  Vérifier les mises à jour, contrôle l'empreinte puis ouvre l'installateur
  système (même identifiant et signature obligatoires pour l'installation
  par-dessus).

## Confidentialité

Données strictement locales (livres, annotations, catégories, positions).
Seules les fonctions explicites contactent le réseau : catalogue de romans
(`novel-readers-web.vercel.app`), GitHub Releases (mise à jour), ressources
externes éventuelles des EPUB ouverts dans la WebView.
