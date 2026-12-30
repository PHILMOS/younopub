# YouNoPub

Lecteur vidéo pour Android TV, pour un usage personnel. Il lit les vidéos YouTube sans publicité et sans compte Google.

## Fonctions

- Recherche de vidéos et de chaînes
- Onglets Musique, Jeux, Bandes-annonces et Direct
- Chaînes suivies, enregistrées sur l'appareil
- Historique et reprise de lecture
- Qualité maximale réglable de 480p à 2160p, selon ce que la TV sait décoder

## Obtenir l'APK

**Avec GitHub, sans rien installer.** L'action « APK » compile l'application à chaque envoi de code ; téléchargez ensuite `YouNoPub` dans la page de l'exécution (onglet Actions).

**Avec Android Studio.** Ouvrez le dossier avec une version récente (compatible AGP 9.5), puis Build > Build APK. En ligne de commande, avec un JDK 21 et le SDK Android :

```
./gradlew assembleDebug
```

L'APK se trouve dans `app/build/outputs/apk/debug/`.

## Installer sur la TV

1. Sur la TV, ouvrez les informations système et appuyez 7 fois sur le numéro de build.
2. Dans les options pour les développeurs, activez le débogage USB ou réseau.
3. Depuis l'ordinateur :

```
adb connect IP_DE_LA_TV:5555
adb install -r app-debug.apk
```

Une APK compilée par GitHub est signée avec une clé différente à chaque fois : désinstallez l'ancienne version avant d'installer la nouvelle. L'historique et les chaînes suivies sont alors perdus. Compiler toujours sur le même ordinateur évite ce problème.

## Télécommande

| Touche | Effet |
| --- | --- |
| OK | Lire la vidéo ou ouvrir la chaîne |
| OK maintenu | Menu : suivre la chaîne, lire depuis le début, retirer de l'historique |
| Gauche / droite pendant la lecture | Reculer / avancer de 10 s |
| Retour | Masquer les commandes, puis revenir à l'écran précédent |

## Quand la lecture ne marche plus

YouTube change souvent son fonctionnement. Dans `app/build.gradle.kts`, remplacez `extractorVersion` par la [dernière version de NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor/releases), puis recompilez.

Pour voir le détail d'une erreur : `adb logcat -s YouNoPub`

## Organisation du code

| Fichier | Rôle |
| --- | --- |
| `Http.kt` | Client HTTP utilisé par NewPipeExtractor |
| `Feed.kt` | Recherche, sélections, chaînes, listes locales |
| `Streams.kt` | Choix des pistes et requêtes vers les serveurs vidéo |
| `PlayerActivity.kt` | Lecture, avec repli automatique sur une autre source |
| `MainActivity.kt` | Grille, onglets, menus |
| `Store.kt` | Historique, chaînes suivies, réglages |

## Limites et licence

Contourner les publicités est contraire aux conditions d'utilisation de YouTube. Ce projet n'est pas lié à YouTube ni à Google et ne peut pas être publié sur le Play Store.

Le code de ce dépôt est sous licence MIT (voir `LICENSE`). L'application compilée inclut NewPipeExtractor, sous licence GPL v3 : si vous distribuez l'APK, faites-le selon les termes de la GPL v3, code source compris.
