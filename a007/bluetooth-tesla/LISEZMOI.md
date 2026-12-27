# Appels CarPlay dans la Tesla, en Bluetooth

But : le son **et le micro** des appels passent par la Tesla (son anti-écho compris), au lieu de l'écran A007.

L'appli CarPlay sait déjà le faire (`BluetoothCallRoute`). Il manque à l'Android de l'écran le droit de se
présenter à la voiture comme un téléphone. `BinnacleBluetooth.apk` donne ce droit : quatre réglages mis sur « oui »
(musique, appels, contacts ×2), aucun programme dedans. Même méthode que lotech (`docs/UNIT-CHANGES.md`), qui ne
publie pas son fichier. Rien n'est envoyé au bus CAN ni au MCU.

## Il faut

- la voiture **garée**, et environ 30 min ;
- un PC avec `adb` et Git Bash, sur le même Wi-Fi que l'écran, **ce dossier copié sur le disque du PC** ;
- Binnacle → Applis → Unit → **Network ADB** activé ;
- CarPlay de Binnacle **1.4.32 ou plus** (pour l'étape 6).

## Étapes

1. **Vérifier** (ne modifie rien) : `bash tesla-bt.sh verifier <IP de l'écran>`. S'il dit « non compatible », s'arrêter là
   et garder `bluetooth-ecran.apk`, qu'il vient de copier : il permet de refaire un fichier adapté.
2. **Essayer** : `bash tesla-bt.sh essayer <IP>`. Le fichier est placé **en mémoire seulement** : rien n'est écrit dans la
   partie système et **un redémarrage de l'écran efface tout**. L'affichage devient noir deux fois, CarPlay se coupe.
3. **Associer la Tesla à l'écran** :
   - dans la Tesla → Bluetooth : ne plus laisser l'**iPhone** se connecter tout seul, et déconnecter
     `tesla-screen-bt-107d` (ne pas l'oublier : il sert au retour arrière) ;
   - sur l'écran : Applis → Unit → *Repair Bluetooth to car* (visible 2 min) ;
   - dans la Tesla : ajouter un appareil, choisir l'écran (« A007 » ou « CarPlay »), accepter le code des deux côtés.
   - l'iPhone reste associé à l'écran, pour CarPlay.
4. **Appel d'essai** : `bash tesla-bt.sh journal <IP>`, appeler quelqu'un, puis Ctrl+C. Il dit si le son est passé par la
   voiture. Vérifier aussi : musique, Siri, un appel reçu, un appel émis, le réveil de la voiture le lendemain.
5. **Garder pour de bon**, seulement si l'étape 4 est bonne, et après avoir lu « Risques » :
   `CONFIRME=oui bash tesla-bt.sh installer <IP>`. L'écran redémarre 2 ou 3 fois ; si la liaison se perd, relancer la même
   commande. Garder le dossier `sauvegarde-…` créé.
6. **Pour finir** : `bash tesla-bt.sh nom-oui <IP>` pour avoir le nom de l'appelant et les boutons
   dans la Tesla. Si l'écran s'éteint pendant un appel : `nom-non`.

« Signaler les appels à l'autoradio » reste **désactivé** dans CarPlay.

## Revenir en arrière

- **Après « essayer »** : redémarrer l'écran suffit.
- `desactiver` : après « installer », Bluetooth d'avant ; le fichier reste mais ne sert plus.
- `retirer` : enlève aussi le fichier.

**Dans les trois cas, si la musique CarPlay devient muette** : CarPlay la retient en attendant la voiture. Supprimer la Tesla
dans le Bluetooth de l'écran (Paramètres Android), puis reconnecter `tesla-screen-bt-107d` dans la Tesla.

## Risques

- `essayer` : aucun risque connu qu'un redémarrage n'efface.
- `installer` lève une protection d'Android (`disable-verity`) et écrit dans la partie système. Sur l'Android virtuel, cela a
  donné un **redémarrage en boucle** (« vbmeta digest mismatch ») : l'émulateur a une empreinte attendue écrite en dur. Un
  écran déverrouillé la recalcule normalement (le mien : `flash.locked=0`, `orange`) et lotech l'a fait sur un A007, mais avec
  le firmware de février 2023, pas celui de juillet. Les partitions `vbmeta` sont copiées avant ; la réparation par câble
  (fastboot) n'a jamais été essayée sur cet écran.
- La musique passera aussi par ce Bluetooth. Pas de son : regarder d'abord la source Bluetooth choisie dans la Tesla.
- Un appel commencé alors que la Tesla n'est pas connectée à l'écran reste sur l'écran jusqu'au bout.

## Pendant un appel : qui affiche quoi

- **Écran A007** : la navigation. Binnacle et CarPlay ne changent rien à l'affichage ; c'est l'iPhone qui dessine, et il peut
  montrer un bandeau ou sa page d'appel. Si elle couvre la carte : toucher l'icône de Waze dans la barre CarPlay.
- **Tesla** : le son et le micro ; avec `nom-oui`, aussi le nom de l'appelant et les boutons.

## Problèmes possibles

| Ce qu'on voit | Cause probable | Quoi faire |
|---|---|---|
| Raccrocher sur la Tesla ne termine pas l'appel, le son revient sur l'écran | sans `nom-oui`, la Tesla ne ferme que la liaison audio | raccrocher dans CarPlay ; puis `nom-oui` |
| On n'entend plus la voix de Waze pendant un appel | en mains libres, le Bluetooth musique est suspendu ; la voix sort sans doute de l'écran | suivre la carte ; à vérifier en voiture |
| Au réveil, la Tesla a pris l'iPhone au lieu de l'écran | l'écran coupe son Bluetooth en veille | Tesla : iPhone sans connexion automatique ; Binnacle → Applis → Unit → *Keep Bluetooth on while the car sleeps* |
| Musique muette | CarPlay la retient tant que la Tesla n'est pas connectée à l'écran | choisir l'écran dans le Bluetooth de la Tesla |
| Musique trop forte ou trop faible | elle ne passe plus par `tesla-screen-bt-107d` | Binnacle → Display → Start-up volume |
| L'écran s'éteint pendant un appel | sécurité du firmware, seulement avec `nom-oui` | `nom-non` |
| Son haché | Wi-Fi de CarPlay, ruban LED et Bluetooth partagent la radio | éteindre le ruban pour comparer, garder le `journal` |

## Ce qui a été essayé, et ce qui ne l'a pas été

Le 27/12/2026, sur FORGE. **Rien n'a encore été essayé sur l'écran ni dans la voiture.**

- **Appel, avec le vrai code CarPlay** (`CallToCarTest`, Bluetooth simulé, compte d'appel coupé comme chez moi) : 5 cas sur 5.
  Sans voiture connectée, l'appel reste sur l'écran ; voiture connectée, son et micro passent par elle et l'anti-écho de
  l'écran est coupé ; deux appels de suite ; voiture qui n'ouvre pas la liaison, ou qui la perd : retour sur l'écran.
- **Script, sur un Android 10 virtuel** : refus d'un firmware sans les réglages ; `essayer`, puis effacement par un
  redémarrage ; `installer`, relance sans effet, `retirer` sans trace. Le fichier d'essai visait les noms d'Android générique, et
  la vérification de l'émulateur était coupée pour `installer` (`avbctl disable-verification`).
- **Pas essayés** : la présence des réglages sur mon firmware (étape 1), la vraie liaison Tesla, la qualité du son, `journal`,
  `nom-oui`, `nom-non`, `desactiver`, et le redémarrage du vrai écran après `installer`.

## Recompiler (FORGE)

`bash compiler.sh` → `BinnacleBluetooth.apk`. Android virtuel : `/root/build/a007-emulateur/lancer.sh`.
