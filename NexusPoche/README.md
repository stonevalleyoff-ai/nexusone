# NEXUS de poche

Une appli Android d'essai : NEXUS dans le téléphone, sans PC et sans Internet une fois le modèle téléchargé. Elle sert à répondre à une question : **est-ce assez rapide sur un téléphone ordinaire ?** Elle est séparée de Tableau de bord et ne partage rien avec elle.

- **Discuter** : questions, explications, rédaction. Sous chaque réponse, l'attente avant le premier mot et la vitesse.
- **Mesurer la vitesse** : lecture, meilleur nombre de cœurs, écriture longue, ralentissement quand le téléphone chauffe. Le résultat ne part que si on l'envoie.
- Elle ne voit ni agenda, ni fichiers, et ne peut rien faire dans le téléphone. La discussion s'efface quand l'appli se ferme.

## Installer

Prendre `nexus-de-poche.apk` dans la version « NEXUS de poche » la plus récente des [Releases](../../../releases), l'ouvrir sur le téléphone, et accepter l'installation d'une source inconnue. Il faut Android 8, une puce 64 bits de 2018 ou après, et 6 Go de mémoire de préférence.

## Les deux modèles

| Dans l'appli | Modèle | À télécharger | Mémoire réservée | En mode économe |
| --- | --- | --- | --- | --- |
| Malin (conseillé dès 6 Go) | Gemma 4 E2B, Q4_0 | 3,0 Go | 1,4 Go | 0,2 Go |
| Léger | Qwen3 1.7B, Q4_0 | 1,1 Go | 1,5 Go | 0,3 Go |

Choisis en comparant six modèles récents sur huit demandes courantes en français (SMS, date, panne, capitale, pourcentage, résumé, question sans réponse possible), une seule fois chacun : c'est un tri, pas une note. Écartés : Qwen3.5 0.8B et 2B sans leur phase de réflexion, LFM2.5 1.2B, Gemma 3 1B. Même Gemma 4 s'est trompé sur « 17 % de 2480 € », et il lui arrive d'accepter un rappel qu'il ne peut pas créer.

## Comment c'est fait

- **Moteur** : llama.cpp (MIT) à une version désignée par son empreinte, compilé par `app/src/main/cpp`. Calcul sur le processeur, avec autant de fils que de cœurs rapides.
- **Le modèle ne relit pas la discussion** : il garde en mémoire ce qu'il a lu, et ne lit que la nouvelle question (`moteur/Fil.kt`). Mémoire pleine : il repart avec les derniers échanges.
- **Mode économe** : choisi seul quand la mémoire libre est inférieure à une fois et demie ce qu'il faudrait réserver. Le moteur lit alors les poids directement dans le fichier, que le système peut libérer et relire, au lieu d'en garder une copie accélérée. Sur PC, la lecture est au moins deux fois plus lente et l'écriture ralentit d'environ 40 % (Qwen3). L'appli ne refuse jamais d'essayer ; si Android la ferme en plein calcul, elle le remarque au démarrage suivant et passe en économe.
- **Téléchargement** (`modele/Telechargement.kt`) : adresse figée, reprise après coupure, empreinte SHA-256 vérifiée avant usage. Un fichier différent est supprimé.
- **Un message ne peut pas se faire passer pour la consigne** : les marques de tour de parole y sont neutralisées.

## Compiler et tester

```bash
./gradlew testDebugUnitTest assembleRelease        # Android SDK, NDK 29.0.14206865 et CMake 3.31.6
./gradlew recordPaparazziDebug -Pcaptures          # une image de chaque écran, sans téléphone
```

Avec un vrai modèle, sur un PC sous Linux (une vraie discussion, puis la fin du fichier reprise sur Hugging Face) :

```bash
cmake -S app/src/main/cpp -B /tmp/moteur -DCMAKE_BUILD_TYPE=Release && cmake --build /tmp/moteur --target nexuspoche -j
./gradlew testDebugUnitTest --tests '*VraiModeleTest' -Dnexus.moteur=/tmp/moteur/libnexuspoche.so -Dnexus.modele=/chemin/Qwen3-1.7B-Q4_0.gguf
```

Chaque envoi sur `main` publie une version `poche-N`, jamais marquée « dernière version » : ce titre appartient à Tableau de bord, dont la mise à jour automatique dépend.
