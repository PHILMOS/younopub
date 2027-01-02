# YouNoPub

Lecteur vidéo pour Android TV, téléphones et tablettes Android, pour un usage personnel. Il lit les vidéos YouTube sans publicité et sans compte Google.

## Fonctions

- Onglet Nouveautés : les dernières vidéos des chaînes suivies, ou de thèmes qui se cumulent (actualités, sport, cinéma…)
- Onglet Shorts : ceux des chaînes suivies ou des thèmes, en plein écran ; haut et bas (ou un glissement sur un téléphone) passent de l'un à l'autre. Ils ne vont pas dans l'historique
- Mes chaînes : une rangée de boutons pour passer d'une chaîne à l'autre, et le début de la description dans les vignettes
- Recherche de vidéos, de chaînes et de playlists, avec suggestions, dictée vocale si la TV la propose, et filtres (type, date, durée, popularité)
- Favoris : le cœur, pendant la lecture ou dans le menu d'une vidéo
- Playlists des chaînes et liste « À regarder »
- Import depuis YouTube : abonnements, « À regarder plus tard » et playlists
- Onglets Musique, Jeux, Bandes-annonces et Direct ; dans Musique, des styles qui se cumulent (house, techno, rap…)
- Chaînes suivies, historique et reprise de lecture, enregistrés sur l'appareil
- Lecture enchaînée : la vidéo suivante de la playlist, sinon une vidéo suggérée
- Sous-titres
- Saut automatique des sponsors, des intros, des génériques de fin et des « abonnez-vous » signalés par la communauté [SponsorBlock](https://sponsor.ajay.app)
- Qualité maximale réglable de 480p à 2160p, selon ce que la TV sait décoder
- Vitesse de lecture et chapitres
- Profils : un historique, des chaînes et des réglages pour chacun
- Depuis un téléphone : envoi d'une vidéo, télécommande, import depuis YouTube, sauvegarde et restauration
- Reprise des vidéos commencées depuis l'accueil de la TV
- Mises à jour depuis l'application

## Installer sur la TV

Avec l'application *Downloader* du Play Store de la TV : saisissez `github.com/philmos/younopub/raw/apk/younopub.apk`, puis autorisez Downloader à installer des applications inconnues.

Depuis un ordinateur, une fois le débogage réseau activé dans les options pour les développeurs de la TV :

```
adb connect IP_DE_LA_TV:5555
adb install -r younopub.apk
```

## Installer sur un téléphone Android

C'est la même application : elle choisit son affichage selon l'appareil. Ouvrez `github.com/philmos/younopub/raw/apk/younopub.apk` dans le navigateur du téléphone, puis autorisez-le à installer des applications inconnues. Il faut Android 6 ou plus.

- Les trois points d'une vidéo remplacent l'appui long sur OK.
- Tournez le téléphone, ou touchez le bouton plein écran, pour voir la vidéo en grand.
- Deux appuis à gauche ou à droite de la vidéo reculent ou avancent de 10 s ; au milieu, ils mettent en pause.
- « Importer et sauvegarder », dans le menu, lit l'export de Google Takeout et les sauvegardes, y compris celles faites depuis la TV.

## Piloter la TV depuis un téléphone

« Téléphone », dans le menu, affiche un QR code. Il ouvre une page servie par la TV, sur le même réseau :

- chercher une vidéo ou coller un lien, puis la lancer sur la TV ou la garder dans « À regarder » ;
- mettre en pause, avancer, ajouter la vidéo aux favoris avec le cœur, choisir un chapitre et gérer la file d'attente pendant la lecture ;
- importer les abonnements, « À regarder plus tard » et les playlists YouTube, à partir du fichier donné par [Google Takeout](https://takeout.google.com/takeout/custom/youtube) (seulement « abonnements » et « playlists ») ;
- sauvegarder tous les profils dans un fichier, ou les restaurer, par exemple sur une autre TV.

L'export ne donne que l'identifiant des vidéos : leur titre et leur durée sont demandés à YouTube quand elles s'affichent. Une vidéo supprimée ou privée devient « Vidéo indisponible ». Importer deux fois le même fichier ne crée pas de doublon.

La page ne répond que lorsque l'application est à l'écran. Son adresse contient une clé tirée au hasard : ne la donnez qu'aux personnes qui peuvent piloter la TV. La liaison n'est pas chiffrée, réservez-la à votre réseau.

Pour envoyer une vidéo depuis le menu « Partager » d'un iPhone, un raccourci peut ouvrir l'adresse de la page suivie de `?v=` et du lien.

## Accueil de la TV

Les vidéos commencées du profil choisi sont proposées à la ligne « Regarder la suite » d'Android TV. Sur Google TV, cette ligne peut être réservée aux partenaires de Google : elles n'y apparaissent alors pas.

## Mettre à jour

L'application cherche une nouvelle version à chaque ouverture, au plus tous les quarts d'heure. « Version », en bas du menu, devient alors « Mettre à jour » et passe en jaune. Son écran montre les nouveautés, télécharge la version et la remet à l'installateur d'Android, qui demande confirmation. L'historique, les chaînes suivies et les réglages sont conservés.

Android refuse une mise à jour signée avec une autre clé que la version installée. Les versions installées avant la 1.1 sont dans ce cas : désinstallez-les une dernière fois, l'historique et les chaînes suivies seront perdus.

## Publier une version

Dans `version.json`, augmentez `versionCode` et `versionName`, écrivez les nouveautés dans `notes` et placez la version précédente en haut de `history`. Une fois ce changement sur `main`, l'action « APK » compile l'application et la met sur la branche `apk`, où les TV la trouvent. Elle pose aussi le tag de la version, par exemple `1.8`.

L'action signe l'APK avec le secret `RELEASE_KEYSTORE` du dépôt (Settings > Secrets and variables > Actions), le contenu en base64 de `release.jks`. Sans lui, rien n'est publié. Gardez une copie de cette clé : si elle est perdue, il faudra désinstaller l'application pour passer à une version signée avec une autre.

## Compiler

Avec Android Studio, ouvrez le dossier avec une version récente (compatible AGP 9.5), puis Build > Build APK. En ligne de commande, avec un JDK 21 et le SDK Android :

```
./gradlew assembleRelease
```

L'APK se trouve dans `app/build/outputs/apk/release/`. Sans `release.jks` à la racine, elle est signée avec la clé de débogage de votre ordinateur. L'action « APK » compile aussi chaque envoi de code ; l'APK est alors dans la page de l'exécution (onglet Actions).

## Télécommande

| Touche | Effet |
| --- | --- |
| OK | Lire la vidéo ou ouvrir la chaîne |
| OK maintenu | Menu : ajouter aux favoris, suivre la chaîne, regarder plus tard, lire depuis le début, retirer de l'historique |
| Gauche / droite pendant la lecture | Reculer / avancer de 10 s |
| Gauche au bord de la grille | Ouvrir le menu |
| Retour | Masquer les commandes, revenir à l'écran précédent, puis ouvrir le menu ; dans le menu, quitter |

Un passage n'est sauté qu'une fois : revenez en arrière pour le regarder. Le bouton « Réglages » choisit les passages à sauter et désactive la lecture enchaînée, qui s'arrête aussi après cinq vidéos sans toucher à la télécommande.

## Quand la lecture ne marche plus

YouTube change souvent son fonctionnement. Le composant qui le suit est [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor/releases). Chaque jour, l'action « Extracteur » cherche sa dernière version, compile l'application avec elle et ouvre une pull request. Fusionnez-la pour publier la mise à jour, ou fermez-la pour ignorer cette version. Pour chercher tout de suite : onglet Actions > Extracteur > Run workflow.

Pour que la pull request s'ouvre toute seule, activez Settings > Actions > General > « Allow GitHub Actions to create and approve pull requests ». Sinon, l'action ouvre un ticket avec un lien pour la créer.

Pour le faire à la main, changez `extractorVersion` dans `app/build.gradle.kts`, puis augmentez la version dans `version.json`.

Pour voir le détail d'une erreur : `adb logcat -s YouNoPub`

## Organisation du code

| Fichier | Rôle |
| --- | --- |
| `Http.kt` | Client HTTP utilisé par NewPipeExtractor |
| `Feed.kt` | Recherche, sélections, chaînes, playlists, nouveautés |
| `SearchFilter.kt` | Filtres de la recherche |
| `Choices.kt` | Styles et thèmes cochés, masqués, et leur ordre |
| `Streams.kt` | Choix des pistes et requêtes vers les serveurs vidéo |
| `Sponsors.kt` | Passages à sauter |
| `PlayerActivity.kt` | Lecture, avec repli automatique sur une autre source |
| `MainActivity.kt` | Grille, onglets, recherche, menus, réglages |
| `SideMenu.kt` | Menu à gauche |
| `Touch.kt` | Choix entre l'interface de la TV et celle du téléphone |
| `TouchMenu.kt` | Tiroir du menu et barre du bas, sur un téléphone |
| `TouchPlayer.kt` | Rotation, gestes et suite sous la vidéo, sur un téléphone |
| `DataFiles.kt` | Import et sauvegarde avec les fichiers du téléphone |
| `Cards.kt` | Contenu d'une carte |
| `Store.kt` | Profils, historique, listes, réglages |
| `Backup.kt` | Fichier de sauvegarde |
| `Phone.kt` | Page du téléphone (`assets/phone.html`) et ses actions |
| `PhoneActivity.kt` | QR code |
| `Server.kt` | Petit serveur HTTP |
| `Takeout.kt` | Lecture de l'export Google Takeout |
| `Details.kt` | Titres des vidéos importées |
| `Summaries.kt` | Résumés dans les vignettes |
| `ChannelNews.kt` | Flux RSS des chaînes : résumés, et nouveautés au-delà de 20 chaînes suivies |
| `WatchNext.kt` | Vidéos commencées, sur l'accueil de la TV |
| `Updater.kt` | Recherche, téléchargement et installation des mises à jour |
| `UpdateActivity.kt` | Écran des nouveautés |
| `tools/publish.sh` | Publication d'une version sur la branche `apk` |
| `tools/extractor.sh` | Mise à jour de NewPipeExtractor, proposée en pull request |

## Limites et licence

Contourner les publicités est contraire aux conditions d'utilisation de YouTube. Ce projet n'est pas lié à YouTube ni à Google et ne peut pas être publié sur le Play Store.

Les passages sponsorisés viennent de [SponsorBlock](https://sponsor.ajay.app), dont les données sont sous licence [CC BY-NC-SA 4.0](https://creativecommons.org/licenses/by-nc-sa/4.0/). L'application n'envoie à ce service que le début d'une empreinte de l'identifiant de la vidéo.

Le code de ce dépôt est sous licence MIT (voir `LICENSE`). L'application compilée inclut NewPipeExtractor, sous licence GPL v3 : si vous distribuez l'APK, faites-le selon les termes de la GPL v3, code source compris.
