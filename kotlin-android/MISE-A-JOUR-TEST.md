# Passage de la version test Flutter à Kotlin

Objectif : quand la réécriture sera suffisamment complète et validée, livrer une **mise à jour de l’application de test existante**, sans désinstallation et sans toucher à l’application stable. Ce passage n’est pas encore prêt. Le prototype `com.epinal.reader.kotlinprototype` ne peut pas mettre à jour la version test ni accéder automatiquement à ses données privées.

## Conditions techniques de l’APK de transition

- Conserver l’identifiant `com.epinal.reader.romanstest` et la **même clé de signature que la version test publiée**, dont l’empreinte SHA-256 du certificat est `ad9d5393558f86eff35202c52a65d21aab2eaf95c6a353fd60e18fef665395a1`. Ne jamais publier la clé privée.
- Choisir un `versionCode` supérieur à celui installé et à toutes les versions test publiées. Vérifier l’APK avec `apksigner` et `aapt` avant diffusion.
- Pour la découverte par le système de mise à jour Flutter actuel, publier une préversion GitHub non brouillon nommée par un tag `epinal-test-vN`, avec `N` strictement supérieur à la version installée, et un actif `Epinal-Romans-Test.apk` dont GitHub fournit le digest SHA-256. Le tag et le `versionCode` doivent correspondre. L’installation reste soumise à la confirmation et aux autorisations Android.
- Prévoir dans Kotlin un système de mise à jour propre au canal test pour les versions suivantes ; le mécanisme Flutter ne sera plus présent après le remplacement.
- Garder l’application stable `com.epinal.reader`, sa signature et son canal de publication totalement indépendants. Ne pas déclencher le workflow de publication stable.

Même identifiant, même signature et numéro croissant permettent à Android d’accepter la mise à jour **sous réserve des autres exigences de l’appareil**, et de conserver son stockage privé ; ils ne garantissent pas que Kotlin sache interpréter les données ni qu’Android autorise toute mise à jour particulière.

## Migration à concevoir et tester

1. Identifier et lire les fichiers et préférences de la version Flutter réellement installée : index `flutter.library.v2`, catégories, EPUB et couvertures, positions CFI, signets, surlignages, notes, paramètres, romans en ligne, progression, historique, téléchargements en cours, cache et résultats en attente. Vérifier les chemins réels sur appareil, pas seulement leur nom dans le code.
2. Ne rien supprimer ni écraser dans le stockage Flutter. Préparer une copie ou une nouvelle représentation séparée, vérifier ses fichiers et métadonnées, puis ne l’activer qu’après validation. La migration doit être reprise sans corruption après interruption et être répétable sans doublons. Prévoir un comportement explicite si l’espace manque ou si un livre est illisible.
3. Conserver les données non reconnues et les CFI originales. Leur conservation seule ne signifie pas que la lecture et les annotations sont restaurées : leur conversion ou leur utilisation doit être implémentée et vérifiée avant remplacement. Les livres en attente sans EPUB et les opérations interrompues doivent rester récupérables.
4. Prévoir une sauvegarde ou export vérifiable avant l’essai. Une réinstallation d’un APK Flutter plus ancien peut être refusée par Android à cause du `versionCode` ; ne pas promettre un retour arrière simple ni une désinstallation sans perte de données.

## Critères de sortie

- Parité fonctionnelle suffisante, notamment lecture, bibliothèque, annotations et téléchargements/reprise, avec tests de sécurité et compatibilité EPUB.
- Tests automatisés de migration, reprises après interruption et sauvegardes sur copies représentatives ; aucun test ne doit modifier de données réelles sans accord.
- Test sur appareils : installer la version test Flutter signée, y créer des données représentatives et des opérations, puis installer l’APK Kotlin signé **par-dessus** et contrôler les données et fonctionnalités. Tester aussi les erreurs et redémarrages.
- Vérifier le canal de mise à jour, le certificat, l’identifiant et les numéros de version sur l’APK final. Aucune publication de transition ni remplacement de la version test avant validation et décision de publication.

## Livraison prête — non publiée

Deux scripts préparent la livraison sans rien publier :

- `scripts/build-test-upgrade.sh <versionCode>` — construit l’APK de transition
  (`gradle :app:assembleRelease -PepinalTestUpgrade=<versionCode>`, donc
  applicationId `com.epinal.reader.romanstest`, `versionCode` ≥ 7), le signe avec
  le keystore de la version test (`EPINAL_TEST_KEYSTORE`,
  `EPINAL_TEST_KEYSTORE_PASSWORD`, `EPINAL_TEST_KEY_ALIAS` facultatif) puis le
  vérifie. La clé privée reste hors du dépôt.
- `scripts/verify-test-upgrade-apk.sh <apk> <versionCode>` — vérifie le
  certificat (SHA-256 `ad9d5393558f86eff35202c52a65d21aab2eaf95c6a353fd60e18fef665395a1`),
  l’applicationId, le `versionCode` et le `versionName` attendu
  `0.0.<versionCode>-kotlin-test`, et rappelle l’interdiction de publier avant
  décision.

État des validations (décembre 2026) :

- **Chemins réels confirmés** : le workflow d’émulateur installe et lance la
  vraie version test `epinal-test-v6` avant les tests et publie l’artefact
  `flutter-real-paths.txt` ; on y lit `app_flutter/books` et
  `shared_prefs/FlutterSharedPreferences.xml`, conformes aux hypothèses de
  migration Kotlin.
- **Migration sur corpus représentatif validée** en émulateur
  (`RepresentativeMigrationDeviceTest`) : index complet (CFI, progression,
  catégories, champs inconnus), annotations et sauvegardes d’édition par livre,
  catégories, romans en ligne (lu/sauvegardé/historique), paramètres du lecteur,
  livre en attente sans EPUB — originaux et préférences intacts, import complet,
  reprise sans doublon.
- **Robustesse et performances validées** en JVM et émulateur (voir
  `CARTOGRAPHIE-MIGRATION.md`, section « Derniers essais connus »).

Aucun APK de transition n’a encore été produit (keystore local requis) et
**rien n’est publié** : ne créer le tag `epinal-test-vN` ni l’actif
`Epinal-Romans-Test.apk` qu’après validation explicite et décision de
publication. L’installation reste soumise aux autorisations de l’appareil.
