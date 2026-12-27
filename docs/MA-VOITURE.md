# Ma voiture : valeurs propres à ce fork (guillaume-rbe)

Ce fichier n'existe que dans le fork `guillaume-rbe/binnacle`. Il garde les valeurs relevées sur
**ma** voiture et **mon** écran, pour pouvoir tout restaurer.

## Ce fork (depuis le 20 déc. 2026)

Depuis la 1.0.1 de lotech, ce fork vit sa vie : je n'utilise plus l'appli de lotech. Différences
(chercher `fork guillaume-rbe` dans le code) :

- **CarPlay se connecte tout seul, toujours, au plus vite** (`CarPlayAuto`) : activé par défaut en
  *Show*, lancé 0,5 s après le démarrage ou le réveil de l'écran, **sans attendre le frein** (la
  voiture est garée loin de l'appartement, au 3e étage : aucun risque de prendre l'iPhone depuis la
  maison) **ni le Bluetooth audio de la voiture** (l'appli CarPlay retient déjà la musique tant
  qu'il n'est pas là). Si l'iPhone n'est pas là, nouvel essai 3 s après, puis 6, 12, 15 s ; une
  session qui tombe est relancée dès que le dash l'entend. Seuls *End CarPlay* et la mise en veille
  de la voiture arrêtent les essais, jusqu'au réveil suivant.
- **Réveil : CarPlay attend le Bluetooth sans défaire son Wi-Fi** (CarPlay 1.4.33, `WirelessBringUp`,
  23 déc.) : la voiture coupe le Bluetooth de l'écran en veille. Lancé dès 0,5 s, CarPlay montait son
  Wi-Fi, voyait le Bluetooth encore coupé, démontait tout et recommençait. Il l'attend maintenant
  (15 s au plus) avec le Wi-Fi déjà prêt, et rappelle l'iPhone une 2e fois 1 s après un appel manqué
  avant de tout reconstruire. Pas encore essayé dans la voiture.
- **Pochette plus nette** (CarPlay 1.4.33, `CoverPlan`) : envoyée au dash en 448 px (256 avant) et
  moins compressée ; une image qui n'est pas carrée (clips YouTube Music) est recadrée au milieu au
  lieu d'être écrasée.
- **Aucune notification du téléphone** sur l'écran : code retiré en 1.1.7, et les gardes refusent
  tout Bluetooth LE.
- **Bouton CarPlay du dock** dessiné comme les autres : plus de fond ni de contour vert, pictogramme
  toujours en couleur.
- **Nouvel affichage** (1.1.0, 23 déc.) : CarPlay (ou la voiture) remplit l'écran, deux panneaux de verre
  par-dessus (`GlassPanel`), toujours au même endroit.
  - *Gauche* (`LeftPanelView`, `BatteryPanel`), de haut en bas depuis la 1.1.2 : R P N D et voyants allumés
    seulement, batterie, vitesse en blanc avec le panneau de limitation et les clignotants **verts**, ligne du
    ruban LED, Autopilot / En charge / Pneu bas (< 2,2 bar). Au-dessus de la limite, le verre **rougit doucement** (`SpeedGlow` : dès 1 km/h, à fond à 5).
  - *Droite* (`RightPanelView`, `SwipeCard`) : heure, température, musique (pochette, position, précédent /
    pause / suivant) ou un autre widget, boutons CarPlay / Ruban LED / Applis
    (1.1.7 ; tout le code du bouton Caméra est gardé : `CAMERA_IN_DOCK = true` dans `RightPanelView` le remet).
  - *Widgets de droite* (1.1.3, `SwipeCard`, choix dans `CardChoice`) : **Garé** → Voiture (portes et coffres
    ouverts, pression des pneus en bar, kilométrage) ; **en charge** → Recharge ; **en manœuvre** → Radars (marche
    arrière, ou obstacle très proche sous 10 km/h) ; **en roulant** → Musique, sinon Trajet. Glisser du doigt en montre
    un autre jusqu'au prochain changement (garé / en route / en charge) ; appui long = l'épingler, ou le libérer.
    - Trajet (`TripLog`) : durée hors P, distance, moyenne, départ, batterie utilisée. Nouveau trajet après 30 min en P
      ou une charge. *Autonomie réelle* = % restant × km faits par % sur les 10 derniers % roulés, gardé d'un trajet à
      l'autre ; « -- » tant que 3 % n'ont pas été mesurés (une quinzaine de km, une seule fois).
    - Recharge (`ChargeLog`) : la voiture n'envoie ni puissance ni temps restant, donc rythme et heure (80 %, puis 100 %)
      sont estimés d'après le temps entre deux %.
    - Ruban LED (`StripControls`, avec Ruban LED **1.2**) : couleur, luminosité, allumé/éteint, animation à l'arrêt.
    - Retirés : Conso (la puissance de ma voiture est inutilisable, elle affichait « -- ») et Navigation (Plans
      seulement ; j'utilise Waze).
  - *Autopilot demande de tenir le volant* : une lueur bleue respire sur les **deux côtés** de l'écran, derrière
    les textes (`SideGlow`, 1.1.2), avec ou sans les panneaux ; plus de bande rouge en haut.
  - *Barre d'icônes CarPlay* : l'iPhone la dessine dans la zone libre qu'on lui donne, contre le panneau de
    gauche, dont le verre l'entoure (`noteCarPlaySizes`, `ICarPlayEmbed.setSafeArea`, API 7). Mesurée sur
    une photo de mon écran (Waze, ancien affichage) : à gauche, 22 px après le bord, 128 px de large
    (`LeftPanelView.BAR_AREA`, `W`) ; corrigé en 1.1.1, avec des gris plus clairs (illisibles au soleil).
  - *Carte seule* (Affichage → Carte seule, **désactivée** par défaut) : le bouton CarPlay passe aussi par
    l'écran « compteurs » de l'iPhone (`attachMap`), carte sans icônes ; un appui sur la carte ramène tout
    CarPlay. Waze n'y met ni alertes ni prochain virage.
  - **À vérifier en voiture** : zone libre respectée, côté et largeur de la barre d'icônes, fluidité.
- **Ligne du ruban LED** (`StripLine`), à la place de la puissance/récupération : les 15 segments du **tableau
  de bord**, en direct, animations comprises, jamais les portières. Reçus de Ruban LED **1.1** (diffusion
  `app.rubanled.STRIP`, permission `app.rubanled.permission.SHARE_STRIP` propre à Ruban LED). Depuis la 1.1.3,
  la page Ruban LED lui envoie en retour quatre ordres au plus (`app.binnacle.STRIP_ORDER`, à `app.rubanled` seulement,
  permission `app.binnacle.permission.CONTROL_STRIP`) : jamais rien vers la voiture. Éteinte si le ruban l'est, ou après 6 s sans nouvelle.
- **Mise à jour en roulant** (23 déc.) : une mise à jour demandée s'installe dans n'importe quel rapport. Les
  panneaux disparaissent quelques secondes, le temps du redémarrage.
- **Mises à jour** (Binnacle et CarPlay) depuis `github.com/guillaume-rbe/binnacle/releases/latest`
  (`Updater`, gardes `check_readonly.sh`/`check_bytecode.sh`, `deploy.sh`). Les images de voiture
  viennent de la release `cars-v4` de ce fork (copie de celle de lotech, 20 déc.) : plus rien ne
  dépend du dépôt de lotech.
- **Clé de signature propre au fork** : `~/.android/binnacle-release.jks` (alias `binnacle`, mot de
  passe dans `~/.android/binnacle-release.pass`) sur WINDOWS-SERVEUR, sauvegarde dans
  `a007-backup/cle-signature-binnacle/`. Ne jamais la publier. Les applis signées par lotech ont dû
  être désinstallées une fois (Binnacle `com.xbs.launcher` et CarPlay `com.shilapi.xcertplay`).
- Versions : `1.0.1-g1` (versionCode 29) pour le premier build du fork ; `1.0.1-g2` (30) : images
  de voiture depuis ce fork ; `1.1.0` (31) : nouvel affichage, avec CarPlay 1.4.33 et Ruban LED 1.1 ;
  `1.1.1` (32) : barre d'icônes CarPlay à sa vraie taille, gris lisibles au soleil ; `1.1.2`
  (33) : rapports et batterie au-dessus de la vitesse, alerte Autopilot en lueur sur les deux côtés, kilométrage
  masqué pendant les radars ; `1.1.4` (35), avec CarPlay 1.4.34 : l'écran s'appelle « Batmobile » (Bluetooth et iPhone), réglage
  *Nommer l'écran Batmobile* (Appareil) ; `1.1.3` (34) : nouveaux widgets de droite, page Ruban LED (avec Ruban LED 1.2),
  pneus en bar par défaut ; `1.1.5` (36) : décors de saison ;
  `1.1.6` (37) : l'été, larges feuilles de palmier et hibiscus dans les angles du haut ; neuf décors renforcés
  au même endroit pour se voir avec CarPlay (Nouvel an, 1er avril, muguet, musique, 14 Juillet, aurore,
  montgolfières, ville, espace) ; `1.1.7` (38) : bouton Ruban LED à la place de Caméra, bouton CarPlay neutre comme
  les autres (seul son pictogramme respire en bleu pendant la connexion), réglages en français, notifications du
  téléphone retirées, images de la Model 3 gris foncé volant à gauche dans l'appli (13 Mo au lieu de 26 ; les
  autres se téléchargent), boussole GPS arrêtée (pas de GPS sur cet écran ; `Compass.GPS_FITTED`).
- **Décors de saison** (`Season` pour les dates, `SeasonDecor` pour le dessin ; Réglages → Affichage →
  *Décor de saison* : Non / Discret / Complet, Complet par défaut). Sans Internet, la date suffit.
  Visibles à l'arrêt et en roulant, mais **animés seulement à l'arrêt** (comme les animations du
  ruban), et figés après 5 min d'arrêt. Sur la carte CarPlay, rien d'autre que le bord des panneaux
  en roulant ; à l'arrêt, quelques feuilles ou flocons à droite de la consigne. Feuilles de palmier et hibiscus dans les angles l'été, plage,
  sapins l'hiver, grandes branches au printemps et en automne. Hiver, printemps, été, automne ; Noël et Halloween tout le mois ; Nouvel an 31/12-3/01 ;
  Saint-Valentin 8-14/02 ; 1er avril ; Pâques (la semaine d'avant jusqu'au lundi) ; 1er mai ;
  Fête de la musique 21/06 ; 14 Juillet 13-14/07. Le reste du temps, une semaine sur deux est une
  surprise tirée au hasard (`Season.today`) : aurore boréale, montgolfières, ville et projecteur
  chauve-souris, espace, lanternes, forêt aux lucioles ; les six passent avant qu'une revienne.

Voiture : Tesla **Model 3**, conduite à gauche. Écran : ZIQI **A007** (« Dash 3 »), Android 10,
firmware `A007-userdebug 12 SP1A.210812.016 202307271421`, ADB root possible (`adb root`, build
`userdebug`), pas de `su`. Aucun module GPS branché.

## Données CAN : ce qui diffère de FIELD_MAP.md sur cette voiture

Relevé avec le journal de Ruban LED le 23 nov. 2026 (trajet de 16 h 17 à 16 h 33, puis 17 h 26).

| Code | Champ | FIELD_MAP.md dit | Sur ma voiture |
|---|---|---|---|
| 9 | `autohandlight` | Auto Hold, `true` à l'arrêt maintenu en D/R | **frein de parking** : `true` en P (au démarrage, après s'être garé), `false` dès le passage en D, et **`false` à chaque Auto Hold** au feu (16:19, 16:20, 16:31). L'écran d'origine l'affiche en « H » au démarrage. L'Auto Hold n'a pas de champ : Ruban LED le déduit de `carspeed` = 0 en D après avoir roulé |
| 10 | `speedlimitsw` | sans description | **affichage du panneau de vitesse** : `true` dès qu'on roule après le démarrage (vers 12 km/h), `false` en P ; va avec `speedlimit` (30, 50, 70, 80) |
| 9 | `autodrivermode` | Autosteer | confirmé : `true` de 16:21:55 à 16:22:01 |
| — | limiteur de vitesse, régulateur seul (TACC) | TACC sans champ | confirmé : **aucun** champ des codes 9, 10, 11, 15 ne bouge (essai à 16:21, vitesse tenue à 53 km/h) |
| 9 | `nearlight` / `postlight` | feux | passent à `true` en D et suivent les feux automatiques en roulant |

## Réglages de l'écran faits en dehors de Binnacle

| Quoi | Valeur | Pourquoi | Annuler |
|---|---|---|---|
| `persist.adb.tcp.port` | `5555` | ADB réseau gardé après un redémarrage (auto-connexion CarPlay au démarrage) | `setprop persist.adb.tcp.port ""` |
| `persist.car.use_system_bt` | `1` (d'origine vide ; `2` du 12 au 17 nov.) | Bluetooth Android seul, nécessaire à CarPlay sans fil ; module d'origine « a007_bt » coupé | `2` = les deux, vide = Goodocom seul (casse CarPlay) ; puis redémarrer |
| `persist.bluetooth.disableabsvol` | `true` | volume Bluetooth absolu coupé | `setprop persist.bluetooth.disableabsvol ""` |
| `persist.vendor.sys.core.enabled` | `0` | plus de vidages mémoire GPS dans `/data/corefile` | `setprop persist.vendor.sys.core.enabled 1` |
| **Position** (`location_mode`) | **1 = appareil seul, GPS seul fournisseur**, posé par Ruban LED 0.24+ à chaque démarrage (le firmware remet 3) | la fenêtre de Google « L'accès à la position de l'appareil étant désactivé… » (Localiser mon appareil, *Fermer / Activer la localisation*) s'affiche quand aucun fournisseur n'est actif. L'écran n'a **pas de position par le réseau** : le mode 2 sans GPS (Ruban LED 0.19 à 0.23) revenait à tout couper, la fenêtre restait. Le mode 1 garde le GPS pour la boussole de Binnacle | `settings put secure location_mode <ancien>` (ou l'option de Ruban LED) |
| Précision de la localisation Google | coupée | pas de scans Wi-Fi (voir UNIT-CHANGES.md) | Paramètres → Position |
| Google Play Protect | analyse coupée (`package_verifier_user_consent -1`, `package_verifier_enable 0`) | signalait Ruban LED comme dangereuse à chaque démarrage | remettre `1` et `1` |
| 16 applis d'origine désactivées | YouTube, Google Maps, Assistant, recherche Google, Amap, TXZ, QQ Music/Live, iFlytek, lecteurs musique/vidéo/fichiers, notice, GPS test, easter eggs, **ZLink** | inutiles ; ZLink prenait l'iPhone à la place de CarPlay | `pm enable <paquet>` |
| `data.factory.app.enable_*` | `0` pour assistant, file_manager, google_map, mp4, youtube, txz_voice, zlink | l'écran les relit au démarrage et réactiverait les applis | remettre les valeurs d'origine |
| Écran d'appel Android | `com.android.dialer/com.android.incallui.InCallServiceImpl` désactivé | un appel CarPlay éteignait l'affichage | `pm enable …` |
| Compte d'appel CarPlay (Telecom) | désactivé | le Telecom Unisoc éteint l'écran 5 s après le début d'un appel | `telecom set-phone-account-enabled com.shilapi.xcertplay/com.shilapi.xcertplay.telecom.CarPlayConnectionService carplay 0` |
| `/data/system/appPowerSaveConfig.xml` | `com.shilapi.xcertplay` et `app.rubanled` en `autolaunch="2" secondarylaunch="2"` | sinon le gestionnaire d'énergie bloque CarPlay et Ruban LED | remettre le fichier d'origine, redémarrer |
| Applis en plus | Ruban LED (`app.rubanled`, dépôt `guillaume-rbe/ruban-led`), CarPlay de Binnacle (`com.shilapi.xcertplay`) | — | `adb uninstall <paquet>` |

## Appels dans la Tesla en Bluetooth (préparé le 27 déc., pas encore essayé)

Le son et le micro des appels passent par la voiture si l'écran est connecté à elle en mains libres (`BluetoothCallRoute`).
Il manque pour cela le fichier `BinnacleBluetooth.apk` : `a007/bluetooth-tesla/LISEZMOI.md`. Commencer par `verifier` puis
`essayer` (en mémoire, un redémarrage efface tout). L'anti-écho de l'écran n'est pas changé : celui de la voiture le remplace.

## Mes réglages

- **Binnacle** : Model 3, conduite à gauche, CarPlay auto-connect *Show*, Start-up volume **75 %**,
  Network ADB activé, thème sombre, menu à gauche.
- **App CarPlay** : cible du certificat **I2C** `/dev/i2c-1` ; démarrer au démarrage **désactivé** ;
  « Signaler les appels à l'autoradio » **désactivé** (sinon les appels sont muets) ; iPhone appairé
  depuis l'écran (Paramètres Android → Bluetooth).
- **Ruban LED** : couleur permanente teinte 332 à 87 %, alerte rouge, nuit 19 h / 21 h → 7 h à 20 %,
  animations ×3, animation à l'arrêt 1 fois sur 4, bleu Autosteer, blanc qui respire en marche
  arrière, musique au branchement CarPlay.

## Reprendre une correction de lotech

`origin` = lotech/binnacle, `fork` = guillaume-rbe/binnacle. On ne fusionne plus tout : on prend
au cas par cas.

```bash
git fetch origin
git log --oneline main..origin/main        # ce qu'il a fait depuis
git cherry-pick <commit>                   # ce qui nous intéresse
git push fork main
```
