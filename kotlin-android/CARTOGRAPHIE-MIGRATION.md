# Cartographie de migration Android Flutter → Kotlin

État au commit `49a9c7e` (à réévaluer à chaque changement). Cette carte distingue code présent, démonstration partielle et parité vérifiée. Une copie conservée n’est pas une fonctionnalité migrée. La cible est l’application **test**, jamais la stable.

## Périmètre et architecture

- `lib/` : 24 fichiers Dart applicatifs, interface, bibliothèque, lecture, catalogue, téléchargement, stockage et mise à jour. Les 24 sont couverts ci-dessous ; l’inventaire n’affirme pas que leurs comportements sont déjà portés.
- `third_party/flutter_epub_viewer/` : lecteur Flutter et interface avec EPUB.js, moteur JS et ressources. Le prototype réutilise le bundle EPUB.js/JSZip en WebView : Kotlin ne supprime pas automatiquement JavaScript. Les licences sont conservées. Compatibilité et isolement restent à auditer.
- `android/` : hôte Flutter, manifest, icônes, FileProvider, installation des mises à jour et service Android. À remplacer fonctionnellement par `kotlin-android/app`, pas à supprimer tant que la transition n’est pas prouvée.
- `assets/branding/` : identité visuelle et icônes. À reprendre avec tous les formats nécessaires.
- `test/` : 25 fichiers de tests Flutter/JS et fixtures ; transposer les assertions et ajouter des tests Android de bout en bout. Les tests Flutter restent la référence comportementale, pas une preuve pour Kotlin.
- `kotlin-android/core` : code métier JVM ; `app` : activités, WebView et service natif ; tests JVM, JS et instrumentés. Prototype indépendant, identifiant `com.epinal.reader.kotlinprototype` et stockage privé séparé.
- `novel-readers-web` : service externe et contrat API ; il ne fait pas partie de l’APK et n’est pas à réécrire en Kotlin pour migrer l’application. Respecter sa pagination, ses erreurs et limites de débit.
- `.github/workflows/` : `android.yml` publie la stable, `android-check.yml` le canal test Flutter, `kotlin-prototype.yml` compile/teste le prototype, `kotlin-device.yml` teste l’émulateur. Aucun workflow Kotlin ne publie actuellement une transition.

## Fichiers Flutter : responsabilités et état cible

| Source | Fonctionnalités à préserver | État Kotlin |
|---|---|---|
| `main.dart` | bibliothèque, recherche, tri/affichage, ouverture, menus, couverture, dernière lecture, import, export, actions et thème | bibliothèque avec recherche, copies Flutter affichées, ouverture CFI, export EPUB/texte, mise à jour, retrait des livres natifs et des copies (sans toucher aux originaux), téléchargement des chapitres des livres en attente, couvertures natives (extraction à l’import, affichage, « Choisir une image de couverture », « Restaurer la couverture EPUB », suppression avec le livre) ; menu d’actions complet et couvertures personnalisées sur les copies conservées restent à porter |
| `storage.dart` | index livres, UUID, fichiers/couvertures, catégories, positions, annotations, suppression, romans en attente, édition précédente et journal de restauration | préparation automatique reprenable au premier lancement, bibliothèque native distincte ; suppression portée : livres natifs (fichier, index, positions/annotations, éditions, catégories, couverture) et copies Flutter (copie Kotlin retirée, tombstone côté Kotlin, originaux de la sauvegarde intacts) ; couvertures natives portées : `<id>.jpg` à côté de l’EPUB, champ `cover` dans l’index, extraction EPUB à l’import, choix (JPEG 80, grand côté 1200, EXIF) et restauration ; migration complète non validée |
| `book_picker.dart` | choix d’un livre pour opérations | parcours porté : « Mettre à jour le livre » sur chaque carte ouvre l’écran d’édition puis le sélecteur de fichier ; sélecteur de livre dédié non nécessaire |
| `book_export.dart` | nom sûr et export EPUB | export SAF des livres natifs et copies Flutter, avec contrôle d’empreinte ; tests d’interface complets à ajouter |
| `categories.dart` | créer, renommer, supprimer, affecter et filtrer les catégories | copie des catégories Flutter et classement séparé Kotlin : création, renommage, suppression et filtrage ; parcours testé sur émulateur, cas réels à poursuivre |
| `reader.dart` | lecture EPUB, CFI, progression, navigation, sélection, annotations, paramètres et interactions | lecteur minimal et lecteur EPUB.js CFI expérimental ; notes/signets originaux conservés, modification et suppression par surcouche Kotlin ; taille et thème repris des préférences Flutter puis modifiables ; recherche textuelle limitée dans le lecteur ; tests réels et parité incomplète |
| `reader_actions.dart` | menu des actions du lecteur | partiel |
| `reading_mode.dart` | horizontal LTR/RTL, vertical, défilement continu, livre animé, gestes | modes et gestes portés, dont animation de pli basée sur une capture temporaire ; validation sur appareils à poursuivre |
| `reading_mode_picker.dart` | choix du mode de lecture | sélection Kotlin et reprise du réglage Flutter ; tests Android et corpus à valider |
| `page_corner_painter.dart` | géométrie et dessin du coin de page | géométrie Kotlin testée ; dessin Android à valider visuellement |
| `page_flip_layer.dart` | capture et animation du tournage de page | calque Android animé en mémoire ; validation sur appareils à poursuivre |
| `table_of_contents.dart` | sommaire hiérarchique, recherche normalisée, sélection | sommaire expérimental et recherche normalisée ; parité et tests d’interface complets manquants |
| `settings_page.dart` | paramètres globaux et mises à jour | écran Kotlin avec apparence, catégories et accès aux mises à jour test ; tests Android à poursuivre |
| `position_transfer.dart` | code `EPINAL1`, empreinte de l’édition, CFI, progression, contrôle et application sans écrasement sur erreur | codec Kotlin, génération et application vérifiée depuis le lecteur CFI ; application testée sur émulateur, génération et cas réels à valider |
| `position_transfer_dialogs.dart` | génération, copie et saisie de code | interface Kotlin implémentée ; application testée sur émulateur, génération et cas réels à valider |
| `book_update.dart` | comparaison d’éditions, conflits, construction d’édition mise à jour | moteur Kotlin conservateur et éditions immuables avec restauration ; intégration Android et cas réels à valider |
| `book_update_review.dart` | revue et confirmation des conflits | revue Kotlin explicite ressource par ressource ; tests de bout en bout et parité à valider |
| `novel_online.dart` | API, validation, HTML sûr, génération EPUB, cache, limite de débit, retries et concurrence | client, EPUB, cache et téléchargement partiels ; tester équivalence réelle et cas limites |
| `novel_online_page.dart` | catalogue/recherche/filtres, favoris, détails, lecture de chapitre, historique, sauvegardes, livres en attente | catalogue avec filtres, catégories, chapitres et historique en Kotlin ; cache de lecture et parité à poursuivre |
| `novel_progress.dart` | chapitres lus, catégories/favoris, liste sauvegardée, historique, export/import de métadonnées | surcouche Kotlin amorcée depuis Flutter pour catégories, lectures, liste et historique ; export/import JSON avec fusion et validation à tester |
| `novel_text_export.dart` | export texte et lecture de chapitre local | conversion TXT et lecture de chapitre local ; repli hors ligne depuis les copies Flutter associées au roman ; autres cas à valider |
| `background_download.dart` | journal de tâche, exécution en arrière-plan, notification, cache, reprise et résultat | service Kotlin avec reprise, annulation et préparation des mises à jour de romans Flutter liés ; cas réels et parité à vérifier |
| `operation_page.dart` | suivi, reprise, annulation, finalisation, confirmation d’édition | suivi, reprise, annulation avec cache conservé, finalisation, revue des mises à jour téléchargées et retrait d’un résultat prêt ; autres cas à vérifier |
| `update.dart` | canal test/stable, contrôle versions, URL et SHA-256, téléchargement et installation | canal test en Kotlin : sélection, téléchargement borné, SHA-256, contrôle du package, version et certificat, installation soumise à Android ; tests d’installation réels et canal stable restent à valider |

## Données persistantes et invariants

Flutter Android utilise `FlutterSharedPreferences` avec préfixe natif `flutter.` et le répertoire documents `app_flutter` (à vérifier sur installations représentatives). Sauvegarder les préférences **avec leurs types**, ainsi que les fichiers, sans supposer que tous les appareils sont identiques.

- Index `flutter.library.v2` : identifiant, titre, auteur, couverture, CFI, progression, catégories, métadonnées roman, `onlinePending`, champs inconnus ; conserver les identités et champs inconnus.
- `app_flutter/books/<id>.epub` et `<id>.jpg`, `<id>.previous.epub`, fichiers de préparation, sauvegardes d’édition. N’écraser ni fichier actuel ni édition précédente ; vérifier intégrité et interruptions.
- `flutter.marks.<id>`, `flutter.highlights.<id>`, `flutter.locations.<id>`, `flutter.edition.backup.<id>` : garder les valeurs originales et prouver l’ancrage CFI sur la même édition ; les positions nouvelles ne doivent pas écraser les données d’origine en cas d’échec.
- `flutter.categories.v1`, `flutter.library.grid`, `flutter.library.lastOpened`, `flutter.reader.font`, `flutter.reader.theme`, `flutter.reader.mode`, `flutter.app.appearance`, autres paramètres et clés inconnues : préserver types et valeurs.
- `flutter.novelreader.book.<slug>`, `flutter.novelreader.read.<slug>`, `flutter.novelreader.category.<slug>`, `flutter.novelreader.saved.v1`, `flutter.novelreader.history.v1` : préserver liens, catégories, lectures, favoris et historique.
- `app_flutter/novel-downloads/<slug>/manifest.json` et chapitres JSON ; `novel-reading-cache/` distinct ; `novel-operations/status.json` et `result.epub`. Garder les caches et résultats même si incomplets, différents ou illisibles ; ne pas supprimer/recommencer automatiquement.
- Préférences et répertoires inconnus : copier sans interprétation, ne pas les éliminer. Un export ZIP externe de la copie vérifiée est proposé ; conserver le fichier en lieu privé. La restauration intégrée du ZIP n’est pas encore disponible.

## Tests nécessaires avant livraison de test

1. Comparer systématiquement les fonctions ci-dessus, modèles, migrations et cas d’erreur avec les tests Flutter. Ajouter tests JVM, instrumentés, tests d’interface et corpus EPUB (encodages, CFI, sommaires, images, CSS, obfuscation, fichiers malformés et malveillants).
2. Vérifier sauvegarde/restauration et reprise après interruption à chaque étape, espace insuffisant, sources altérées, doublons, annotations et éditions antérieures ; aucun effacement automatique.
3. Installer une vraie version test Flutter signée, créer une bibliothèque représentative et des opérations, puis installer l’APK Kotlin signé **par-dessus**. Vérifier chemins, données, lecture, téléchargements, notifications et reprise, sans désinstallation. Essayer plusieurs versions Android et un téléphone physique.
4. Contrôler `applicationId` `com.epinal.reader.romanstest`, certificat SHA-256 `ad9d5393558f86eff35202c52a65d21aab2eaf95c6a353fd60e18fef665395a1`, `versionCode` supérieur et signature APK ; puis tester le mécanisme de mise à jour Kotlin. Respecter le tag et l’actif attendus par l’updater Flutter. Ne jamais divulguer la clé.
5. Publier uniquement sur le canal test lorsque les points précédents sont satisfaits. Ne pas pousser le prototype incomplet sur `main` ni déclencher la publication stable.

## Derniers essais connus

Au commit `49a9c7e` (couvertures natives après `9a32116`/`49a9c7e` ; cartographie `01ea086`) : compilation/tests JVM https://github.com/elfred434/Epinal-reader-/actions/runs/48651654117 et tests Android sur émulateur https://github.com/elfred434/Epinal-reader-/actions/runs/48651654128 réussis, incluant l’import avec couverture, le choix et la restauration, le retrait avec couverture et les tests JVM dédiés ; cartographie `01ea086` : run 48648509587. Au commit `41a2780` (fonctionnalités `0af0ea5` puis `b6854d0`) : compilation/tests JVM https://github.com/elfred434/Epinal-reader-/actions/runs/48647309013 et tests Android sur émulateur https://github.com/elfred434/Epinal-reader-/actions/runs/48647311511 réussis, incluant le téléchargement des chapitres des livres en attente, le retrait des livres natifs et des copies, et la conservation des originaux Flutter. Le contrôle Android du retrait sur `b6854d0` : run 48645339401. Au commit `5c83524`, mise à jour signée Flutter test v6 → Kotlin v8 : run 48132648444 ; l’essai installe par-dessus, prépare les copies automatiquement, ouvre le lecteur et retrouve une note sur une fixture synthétique, tout en contrôlant les originaux. Ces essais ne prouvent ni parité complète, ni absence de régression sur les données réelles, ni parcours réel de l’updater.
