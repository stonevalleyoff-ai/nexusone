# NEXUS de poche

Une appli Android d'essai : NEXUS dans le téléphone, sans PC et sans Internet une fois le modèle téléchargé. Elle sert à répondre à une question : **est-ce assez rapide sur un téléphone ordinaire ?** Elle est séparée de Tableau de bord et ne partage rien avec elle.

- **Discuter** : questions, explications, rédaction. Sous chaque réponse, l'attente avant le premier mot et la vitesse.
- **Parler** : la question à la voix, la réponse dite par Piper, puis NEXUS réécoute (« mains libres », débrayable). Sans Internet non plus.
- **Mesurer la vitesse** : lecture, meilleur nombre de cœurs, écriture longue, ralentissement quand le téléphone chauffe. Le résultat ne part que si on l'envoie.
- **Se souvenir** : les discussions sont gardées dans le téléphone et se reprennent, et NEXUS retient ce qu'on lui dit de soi. Tout se lit, se corrige et s'efface dans « Souvenirs ».
- **Chercher des faits**, si on l'autorise : une page de Wikipédia ou d'Internet citée mot pour mot, avec son lien. Tout est coupé au départ.
- Elle ne voit ni agenda, ni fichiers, et ne peut rien faire dans le téléphone.

## Installer

Prendre `nexus-de-poche.apk` dans la version « NEXUS de poche » la plus récente des [Releases](../../../releases), l'ouvrir sur le téléphone, et accepter l'installation d'une source inconnue. Il faut Android 8, une puce 64 bits de 2018 ou après, et 6 Go de mémoire de préférence.

## Les trois modèles

| Dans l'appli | Modèle | À télécharger | Mémoire réservée | En mode économe |
| --- | --- | --- | --- | --- |
| Malin (conseillé dès 6 Go) | Gemma 4 E2B, Q4_0 | 3,0 Go | 1,4 Go | 0,2 Go |
| Léger (conseillé en dessous) | Qwen3 1.7B, Q4_0 | 1,1 Go | 1,5 Go | 0,3 Go |
| Vif | LFM2.5 1.2B, QAD Q4_0 | 0,7 Go | 0,75 Go | 0,1 Go |

Malin et Léger sont sous licence Apache 2.0. Vif est sous [licence LFM 1.0](https://huggingface.co/LiquidAI/LFM2.5-1.2B-Instruct-GGUF/blob/main/LICENSE) : gratuit, sauf pour un usage commercial par une entreprise de plus de 10 millions de dollars de chiffre d'affaires. L'appli ne distribue aucun modèle, elle les télécharge chez leurs auteurs.

Choisis en comparant six modèles récents sur huit demandes courantes en français (SMS, date, panne, capitale, pourcentage, résumé, question sans réponse possible), une seule fois chacun : c'est un tri, pas une note. Écartés : Qwen3.5 0.8B et 2B sans leur phase de réflexion, Gemma 3 1B. Même Gemma 4 s'est trompé sur « 17 % de 2480 € », et il lui arrive d'accepter un rappel qu'il ne peut pas créer.

Vif est venu ensuite, pour les téléphones de 4 Go. Sur quinze demandes en français notées automatiquement, trois passages : Léger 12, 12 et 12 sur 15 ; Vif 9, 10 et 10 (il rate les calculs, et refuse parfois de reformuler) ; Luth 2 0.8B, spécialisé en français, 7 à 8 même peu compressé, donc écarté. Sur un PC, avec quatre fils :

| | Léger, rapide | Léger, économe | Vif, rapide | Vif, économe |
| --- | --- | --- | --- | --- |
| Lecture (jetons/s) | 170 | 61 | 352 | 90 |
| Écriture (jetons/s) | 17,9 | 10,8 | 41,4 | 16,4 |

Sur un Galaxy A17 (4 Go), la version 0.1.3 a mesuré Léger en économe à 7,5 jetons/s en lecture et 4,8 en écriture, soit 2,4 mots/s.

## La voix

À télécharger une fois (136 Mo), depuis l'accueil ou au premier « Parler ». Trois petits modèles, tous exécutés par [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) :

| Rôle | Modèle | Taille | Licence |
| --- | --- | --- | --- |
| Transformer la voix en texte | Kroko, français (`voix/Ecoute.kt`) | 71 Mo | CC BY-SA |
| Entendre que la personne s'est tue | Silero VAD | 2 Mo | MIT |
| Parler | Piper, voix « siwis », celle de NEXUS sur PC (`voix/Bouche.kt`) | 63 Mo, 1 Mo pour eSpeak NG | CC BY 4.0, GPL 3.0 pour eSpeak NG |

- **Kroko a été choisi en comparant trois modèles** sur de vraies voix françaises ([FLEURS](https://huggingface.co/datasets/google/fleurs)). Whisper base se trompait sur un mot sur trois. Canary 180M se trompe un peu moins que Kroko, mais prend 570 Mo de mémoire, contre 150. Dans l'appli, Kroko se trompe sur 12 % des mots (85 phrases lues, dans le calme).
- **La fin de la question est un vrai silence** de 1,2 s, pas l'absence de nouveaux mots : Kroko n'écrit que toutes les 1,3 s. Aucune des 85 phrases n'est coupée. Après un seul mot, NEXUS attend 2 s.
- **Le micro s'ouvre avant le modèle** : ce qui est dit pendant le chargement est gardé, puis rattrapé.
- **La réponse est dite phrase par phrase** pendant qu'elle s'écrit. Le code et les tableaux restent à l'écran (`voix/Dire.kt`, les mêmes règles que `nexus/parole.py`).
- **Rien n'est enregistré**, et le micro n'est ouvert que lorsque l'écran affiche « J'écoute ». Quitter la discussion ou l'appli coupe le micro et la voix, et rend leur mémoire (environ 0,3 Go).

## La mémoire

Gardée dans l'espace privé de l'appli, sans copie ailleurs ; désinstaller l'appli l'efface. Le code est dans `memoire/`, les mêmes principes que `nexus/souvenirs.py` :

- **Un souvenir ne vient que de la personne**, avec ses mots. Les phrases durables (« j'habite à… », « mon chat s'appelle… », « je suis allergique… ») sont retenues et aussitôt montrées sous le message, avec « Oublier ». Une nouvelle adresse remplace l'ancienne. « Retiens que… » et « oublie que… » marchent aussi.
- **Jamais un secret** : un mot de passe, un code, un numéro de carte ou un IBAN n'est pas retenu, et l'échange où il est donné n'est pas écrit.
- **Le code répond lui-même aux questions sur ce qu'on lui a dit** (« comment s'appelle mon chat ? », « de quoi on a parlé hier ? », « tu m'avais conseillé quoi pour la chaudière ? ») : tout de suite, en citant, et en disant quand il ne sait pas. Interrogés, les petits modèles répondaient parfois à la place de la personne ou inventaient.
- **Pour le reste, le modèle ne reçoit que le souvenir utile**, rappelé après la question et affiché sous la réponse. Un ancien échange lui est rendu comme un vrai tour de la discussion : cité dans la question, Vif niait s'en souvenir.
- **Une allergie rappelée vient toujours avec une mise en garde**, écrite et dite par le code : malgré le rappel, Malin a proposé des amandes à une personne allergique aux noix.
- **Aucun résumé écrit par le modèle** : il pourrait se tromper, et il coûterait de la batterie. La recherche se fait par les mots et une vingtaine de thèmes (`memoire/Mots.kt`).

Mesuré sur des phrases écrites par un autre modèle ou venues de FLEURS : rien de retenu dans 27 phrases sur un souci du moment, ni dans 332 phrases de texte général. Les règles sont étroites : 8 phrases durables sur 27 sont retenues d'elles-mêmes, le reste demande « retiens que… ».

## Les faits

Un petit modèle se trompe sur les faits. NEXUS cite donc une page au lieu de répondre de tête, comme `nexus/encyclopedie.py` et `nexus/recherche.py` sur PC. Le code est dans `savoir/` :

- **Deux accords séparés, refusés par défaut.** « Wikipédia » envoie seulement le sujet de la question. « Internet » envoie la question à [Keenable](https://keenable.ai), un moteur de recherche américain, gratuit et sans compte, qui garde les questions et peut s'en servir pour améliorer ses produits. L'écran montre ce qui a été envoyé. Sans accord, NEXUS propose la recherche sous la réponse du modèle et explique ce qui partirait.
- **Le code reconnaît la question** (`Demande.kt`) : Wikipédia pour ce qui dure, Internet pour ce qui change (prix, horaires, résultats) et les modes d'emploi. Une question sur la personne, une adresse ou un numéro ne part pas d'office ; un mot de passe ou un code, jamais.
- **Le code répond, pas le modèle** (`Passages.kt`) : il cite le passage qui répond, sa phrase la plus utile en gras, avec le lien et la date de la page. Sur Internet, un des deux extraits montrés répond à 19 des 20 questions courantes qui ont servi au réglage, et à 15 questions nouvelles sur 15. Sur Wikipédia, 28 questions sur 30 ; pour les deux autres, il ne cite rien plutôt qu'une phrase à côté. À partir de deux extraits du même genre, Léger répond juste 19 fois et Vif 13, après une longue lecture.
- **« Répondre plus simplement »** donne le passage au modèle. Le code signale les nombres et les noms qu'il aurait ajoutés (`Controle.kt`).
- **Sans réseau, ou si un service refuse**, le modèle répond seul et l'écran le dit. Wikipédia limite les demandes d'une même connexion, surtout en 4G où elle est partagée : si Internet est autorisé, NEXUS y cherche à la place.

Les pages trouvées sont des textes d'inconnus : elles sont affichées et citées, jamais obéies.

## Comment c'est fait

- **Moteur** : llama.cpp (MIT) à une version désignée par son empreinte, compilé par `app/src/main/cpp`. Calcul sur le processeur, avec autant de fils que de cœurs rapides, ou le nombre que la mesure a trouvé meilleur (2 à 8). Pendant une conversation à la voix, l'IA laisse deux cœurs à Piper si le téléphone en a six ou plus.
- **Le modèle ne relit pas la discussion** : il garde en mémoire ce qu'il a lu, et ne lit que la nouvelle question (`moteur/Fil.kt`). Mémoire pleine, ou ancienne discussion reprise : il repart avec les derniers échanges (450 jetons environ, une minute de lecture sur un petit téléphone), lus pendant que la personne écrit.
- **Les consignes sont lues d'avance** : dès que la discussion s'ouvre, pendant que la personne écrit. L'état du modèle juste après est gardé dans le cache de l'appli, et sert toute la journée (la date en fait partie) : une fraction de seconde au lieu d'une relecture.
- **Mode économe** : choisi seul quand la mémoire libre ne dépasse pas d'au moins 15 % ce qu'il faudrait réserver. Le moteur lit alors les poids directement dans le fichier, que le système peut libérer et relire, au lieu d'en garder une copie accélérée. Sur PC, la lecture est au moins deux fois plus lente et l'écriture ralentit d'environ 40 % (Qwen3). L'appli ne refuse jamais d'essayer ; si Android la ferme en plein calcul, elle le remarque au démarrage suivant et passe en économe.
- **Téléchargement** (`modele/Telechargement.kt`) : adresse figée, reprise après coupure, empreinte SHA-256 vérifiée avant usage. Un fichier différent est supprimé.
- **Un message ne peut pas se faire passer pour la consigne** : les marques de tour de parole y sont neutralisées.

## Compiler et tester

```bash
./gradlew testDebugUnitTest assembleRelease        # Android SDK, NDK 29.0.14206865 et CMake 3.31.6
./gradlew recordPaparazziDebug -Pcaptures          # une image de chaque écran, sans téléphone
```

Avec la vraie voix, sur un PC : `sherpa-onnx-v1.12.21-linux-x64-jni.tar.bz2` (dossier `jni/1.12.21` de [sherpa-onnx-libs](https://huggingface.co/csukuangfj/sherpa-onnx-libs)), et un dossier vide, où l'essai télécharge la voix comme le fait l'appli. En ajoutant `-Dnexus.moteur` et `-Dnexus.modele` (plus bas), l'essai va jusqu'à une question parlée qui reçoit une réponse parlée.

```bash
./gradlew testDebugUnitTest --tests '*VraieVoixTest' -Dnexus.voix=/chemin/voix -Dnexus.sherpa=/chemin/sherpa-onnx-v1.12.21-linux-x64-jni/lib
```

Avec un vrai modèle, sur un PC sous Linux (une vraie discussion, puis la fin du fichier reprise sur Hugging Face) :

```bash
cmake -S app/src/main/cpp -B /tmp/moteur -DCMAKE_BUILD_TYPE=Release && cmake --build /tmp/moteur --target nexuspoche -j
./gradlew testDebugUnitTest --tests '*VraiModeleTest' -Dnexus.moteur=/tmp/moteur/libnexuspoche.so -Dnexus.modele=/chemin/Qwen3-1.7B-Q4_0.gguf
```

Chaque envoi sur `main` publie une version `poche-N`, jamais marquée « dernière version » : ce titre appartient à Tableau de bord, dont la mise à jour automatique dépend.

## Licence

Le contenu de ce dossier est sous [GPL 3.0](LICENSE) : Piper s'appuie sur eSpeak NG, sous cette licence, qui est ici dans la même appli. Sur PC, Piper reste un programme séparé, et rien ne change pour le reste du dépôt. Les composants gardent leur propre licence : llama.cpp et ONNX Runtime (MIT), sherpa-onnx (Apache 2.0).
