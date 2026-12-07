# Épinal Kotlin — réécriture en cours

Ce projet Android est distinct de l’application Flutter stable. Il est **incomplet** et ne doit pas être utilisé pour remplacer l’application principale. Son identifiant est `com.epinal.reader.kotlinprototype`, avec stockage isolé. Aucun transfert automatique de données entre les deux applications n’est possible avec cet identifiant.

## Implémenté à ce stade

- Projet Android sans Flutter, interface native Kotlin expérimentale : import EPUB privé, liste et recherche, lecteur WebView rudimentaire et consultation du catalogue en ligne.
- Lecture prudente de l’index `library.v2` de l’application Flutter (identifiants, titre, catégories, position CFI et métadonnées de romans). Les champs inconnus restent conservés dans leur JSON ; aucun fichier de l’utilisateur n’est modifié.
- Client Novel Readers HTTPS à origine fixe, validation des identifiants, limites de réponses, refus des données partielles et gestion des erreurs temporaires.
- Moteur de collecte parallèle (12 chapitres maximum), limitation de cadence, nouvelles tentatives et cache atomique séparé du cache Flutter.
- Service Android natif prototype avec notification, reprise et fichier de résultat privé ; raccordé à l’interface expérimentale pour les nouveaux livres ; il n’est pas encore validé sur appareil. Une seule opération est prise en charge.
- Construction d’un EPUB en mémoire avec assainissement des chapitres ; aucune édition n’est appliquée à la bibliothèque. La compatibilité complète avec les EPUB créés par Flutter et le lecteur reste à valider.
- Finalisation manuelle d’un nouveau livre téléchargé, avec reprise en cas d’interruption et vérification d’un doublon : non validée sur appareil.
- Copie de sécurité expérimentale des fichiers Flutter et des préférences typées, avec vérification et sans écrasement ; diagnostic des EPUB manquants, en attente ou non pris en charge. Export ZIP externe de la sauvegarde vérifiée. Import expérimental de copies EPUB vers un stockage séparé avec journal des identités et reprise après interruption ; les copies importées apparaissent aussi dans la bibliothèque. Un écran expérimental est proposé seulement si des préférences Flutter sont présentes dans le stockage de cette application. L’import reste séparé ; un aperçu lit les copies et montre les notes en texte brut sans les ancrer. Les positions et annotations ne sont pas converties et la migration n’est pas complète. Aucun test sur appareil.
- Second lecteur expérimental EPUB.js : ouverture des livres natifs et essai de restauration de CFI et surlignages Flutter, ajout local de notes et signets, sans modifier la copie d’origine. Un test sur émulateur Android 15 vérifie un EPUB synthétique, une position, un surlignage et le blocage d’un script embarqué ; pas de validation sur téléphone ni d’audit complet.
- Préparation expérimentale d’une opération Flutter de téléchargement d’un nouveau roman ou d’un roman sans chapitres : copie du cache après contrôle du manifeste et de la liste récupérée, ou copie d’un résultat prêt. Reprise manuelle depuis Opérations. Les mises à jour de livres existants avec EPUB ne sont pas migrées et les cas réels ne sont pas encore validés sur téléphone.
- Mise à jour du canal test : téléchargement borné, contrôle du SHA-256, du package et du certificat, puis confirmation par l’installateur Android ; test de bout en bout encore nécessaire.
- Tests JVM du code natif, du pont JavaScript et sur émulateur ; workflows isolés sans publication.

## Non implémenté ou non validé

- Lecteur EPUB complet, couverture, export, recherche dans le texte, navigation complète, tous les modes, signets, notes et surlignages. L’import et le lecteur rudimentaire ne prennent en charge qu’un sous-ensemble des EPUB ; section et position de défilement approximatives sont enregistrées séparément des CFI. Scripts désactivés et requêtes WebView filtrées, mais pas encore d’audit de sécurité complet ni de tests sur appareil.
- Conversion ou restitution des positions et annotations EPUB.js/CFI ; elles restent **préservées brutes** et ne sont pas encore exploitables.
- Écrans de catalogue complet, lecture en ligne, suivi avancé des téléchargements, validation du service Android et de ses notifications, intégration complète de la génération EPUB, comparaison et confirmation des mises à jour, paramètres et mises à jour de l’application.
- Migration réelle des données Flutter, tests de mise à jour sur appareil, signature stable et publication. Ne jamais écrire ni effacer les données originales avant validation complète.

La cible de transition est une mise à jour de la version **test** `com.epinal.reader.romanstest`, pas de la version stable. Le prototype actuel reste isolé ; il ne constitue pas cette mise à jour. Voir [CARTOGRAPHIE-MIGRATION.md](CARTOGRAPHIE-MIGRATION.md) pour l’inventaire détaillé et [MISE-A-JOUR-TEST.md](MISE-A-JOUR-TEST.md) pour les conditions de signature, de canal, de migration et de validation. La version stable reste indépendante.

## Vérification

Avec JDK 17, Gradle 8.10.2 et Android SDK 35 :

```sh
cd kotlin-android
gradle :core:test :app:assembleDebug
```

Le workflow `kotlin-prototype.yml` ne publie pas de release ; l’APK debug n’est qu’un artefact de développement.
