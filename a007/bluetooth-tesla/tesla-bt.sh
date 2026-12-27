#!/usr/bin/env bash
# Son des appels CarPlay dans la Tesla en Bluetooth (écran A007). Mode d'emploi : LISEZMOI.md
#   bash tesla-bt.sh verifier   <IP>   ne modifie rien ; dit si l'écran est compatible
#   bash tesla-bt.sh essayer    <IP>   À FAIRE D'ABORD : en mémoire seulement, un redémarrage efface tout
#   bash tesla-bt.sh installer  <IP>   définitif : écrit dans la partie système (lire « Risques »)
#   bash tesla-bt.sh etat       <IP>   ce qui est actif, et si la voiture est connectée
#   bash tesla-bt.sh journal    <IP>   à lancer pendant un appel d'essai : enregistre où va le son
#   bash tesla-bt.sh nom-oui    <IP>   étape 2 : nom de l'appelant et boutons dans la Tesla
#   bash tesla-bt.sh nom-non    <IP>   annule l'étape 2
#   bash tesla-bt.sh desactiver <IP>   retour arrière simple : coupe, garde le fichier
#   bash tesla-bt.sh retirer    <IP>   retour arrière complet : enlève le fichier
# Rien n'est envoyé au bus CAN ni au MCU : tout est local à l'Android de l'écran.
set -uo pipefail
cd "$(dirname "$0")" || exit 1
export MSYS_NO_PATHCONV=1 MSYS2_ARG_CONV_EXCL='*'   # Git Bash (Windows) : ne pas traduire /product…

ACTION="${1:-}"; IP="${2:-}"
PAQUET=app.binnacle.overlay.bluetooth
APK="${OVERLAY_APK:-BinnacleBluetooth.apk}"
DOSSIER=/product/overlay/BinnacleBluetooth
CIBLE="$DOSSIER/BinnacleBluetooth.apk"
CARPLAY=com.shilapi.xcertplay
COMPTE="$CARPLAY/$CARPLAY.telecom.CarPlayConnectionService carplay 0"
NOMS="${OVERLAY_NOMS:-system_profile_supported_a2dp system_profile_supported_hs_hfp}"
ESSAI="${ESSAI_EMULATEUR:-0}"       # 1 seulement pour l'essai sur l'Android virtuel de FORGE
ATTENTE="${ATTENTE_DEMARRAGE:-420}" # secondes laissées à l'écran pour redémarrer

ADB="${ADB:-}"
if [ -z "$ADB" ]; then
    ADB=$(command -v adb || true)
    [ -n "$ADB" ] || ADB="${LOCALAPPDATA:-}/Android/Sdk/platform-tools/adb.exe"
fi

dire()  { printf '%s\n' "$*"; }
bon()   { printf '  OK    %s\n' "$*"; }
souci() { printf '  !!    %s\n' "$*"; }
stop()  { printf '\nARRÊT : %s\n' "$*" >&2; exit 1; }

[ -n "$ACTION" ] && [ -n "$IP" ] || { sed -n '2,14p' "$0" | sed 's/^# \{0,1\}//'; exit 2; }
"$ADB" version >/dev/null 2>&1 || stop "adb introuvable. Indiquer son chemin : ADB=/chemin/adb bash tesla-bt.sh …"
case "$IP" in *:*|emulator-*) CIB="$IP";; *) CIB="$IP:5555";; esac

a()  { "$ADB" -s "$CIB" "$@"; }
sh_() { a shell "$@" </dev/null | tr -d '\r'; }

joindre() {
    case "$CIB" in emulator-*) ;; *) "$ADB" connect "$CIB" >/dev/null 2>&1;; esac
    [ "$(a get-state 2>/dev/null | tr -d '\r')" = device ]
}
attendre_root() {   # adb root coupe la liaison un instant
    local i
    for i in $(seq 1 30); do
        if joindre; then
            [ "$(sh_ 'id -u' 2>/dev/null)" = 0 ] && return 0
            a root >/dev/null 2>&1
        fi
        sleep 2
    done
    return 1
}
redemarrer() {
    local avant maintenant fin
    avant=$(sh_ 'cat /proc/sys/kernel/random/boot_id')
    [ -n "$avant" ] || stop "impossible de lire l'état de l'écran avant le redémarrage"
    dire "  …     redémarrage de l'écran ($1), jusqu'à $((ATTENTE / 60)) min : laisser l'écran allumé"
    a reboot >/dev/null 2>&1
    fin=$((SECONDS + ATTENTE))
    while [ $SECONDS -lt $fin ]; do
        sleep 5
        joindre || continue
        maintenant=$(sh_ 'cat /proc/sys/kernel/random/boot_id' 2>/dev/null)
        if [ -n "$maintenant" ] && [ "$maintenant" != "$avant" ] \
            && [ "$(sh_ 'getprop sys.boot_completed' 2>/dev/null)" = 1 ]; then
            attendre_root || stop "l'écran a redémarré mais « adb root » ne répond plus"
            # le service des overlays doit répondre avant de continuer
            while [ $SECONDS -lt $fin ]; do
                [ -n "$(sh_ 'cmd overlay list' 2>/dev/null)" ] && break
                sleep 3
            done
            bon "écran redémarré"
            return 0
        fi
    done
    stop "l'écran n'est pas revenu sur $CIB. S'il est allumé, vérifier son Wi-Fi et son adresse, puis relancer la même commande : elle reprend où elle en était."
}
present() { [ "$(sh_ "[ -f $CIBLE ] && echo oui")" = oui ]; }
actif()   { case "$(sh_ 'cmd overlay list com.android.bluetooth')" in *"[x] $PAQUET"*) return 0;; esac; return 1; }
somme()   { sh_ "sha256sum $CIBLE" | cut -d' ' -f1; }
en_memoire() { [ "$(sh_ "grep -c '/product/overlay ' /proc/mounts")" != 0 ]; }
version() { sh_ "dumpsys package $1" | sed -n 's/.*versionName=//p' | head -n 1; }

preparer() {
    joindre || stop "écran injoignable sur $CIB (même Wi-Fi ? Binnacle → Applis → Unit → Network ADB activé ?)"
    [ "$ESSAI" = 1 ] || [ "$(sh_ 'getprop ro.product.model')" = A007 ] || stop "ce n'est pas un écran A007"
    [ "$(sh_ 'getprop ro.build.version.sdk')" = 29 ] || stop "Android inattendu (il faut l'API 29)"
    attendre_root || stop "« adb root » refusé : rien n'a été modifié"
}

# Ne modifie rien. Renvoie 1 si l'installation n'a aucune chance de marcher.
controles() {
    local ko=0 tmp n v apk
    dire "Contrôles (lecture seule)"
    bon "firmware : $(sh_ 'getprop ro.build.display.id')"
    apk=$(sh_ 'pm path com.android.bluetooth' | sed -n 's/^package://p' | head -n 1)
    tmp="bluetooth-ecran.apk"
    if [ -n "$apk" ] && a pull "$apk" "$tmp" >/dev/null 2>&1; then
        for n in $NOMS; do
            # pas de grep -q derrière un tube : il coupe la lecture et pipefail y voit un échec
            if [ "$({ cat "$tmp"; unzip -p "$tmp" resources.arsc 2>/dev/null; } | LC_ALL=C grep -acF "$n")" != 0 ]; then
                bon "réglage « $n » présent dans le Bluetooth de l'écran"
            else
                souci "réglage « $n » ABSENT : ce firmware est différent, le fichier serait sans effet"; ko=1
            fi
        done
    else
        souci "application Bluetooth illisible"; ko=1
    fi
    v=$(sh_ 'getprop persist.car.use_system_bt')
    case "$v" in 1|2) bon "Bluetooth Android activé ($v)";; *) [ "$ESSAI" = 1 ] || { souci "Bluetooth Android coupé (persist.car.use_system_bt=« $v »)"; ko=1; };; esac
    v=$(version $CARPLAY)
    if [ -z "$v" ]; then
        [ "$ESSAI" = 1 ] || { souci "appli CarPlay de Binnacle absente"; ko=1; }
    elif [ "$(printf '%s\n' 1.4.32 "$v" | sort -V | head -n 1)" = 1.4.32 ]; then
        bon "CarPlay $v"
    else
        souci "CarPlay $v : trop ancien pour « nom-oui » (il faut 1.4.32), mettre à jour d'abord"
    fi
    v=$(sh_ 'df -k /product | tail -n 1')
    bon "place sur /product : $v"
    return $ko
}

etat() {
    local d
    dire "État"
    en_memoire && bon "mode essai : s'efface au prochain redémarrage"
    present && bon "fichier Bluetooth en place" || souci "fichier Bluetooth absent"
    actif && bon "fichier Bluetooth activé" || souci "fichier Bluetooth pas activé"
    d=$(sh_ 'dumpsys bluetooth_manager')
    for s in HeadsetService A2dpService; do
        grep -q "$s" <<<"$d" && bon "$s tourne" || souci "$s ne tourne pas"
    done
    # HeadsetService : une machine d'état par appareil connecté
    dire "  Appareils côté mains libres :"
    grep -iE 'mActiveDevice|mCurrentDevice|HeadsetStateMachine|mConnectionState|StateMachine: ' <<<"$d" | head -n 12 | sed 's/^/        /'
    return 0
}

sauvegarder() {
    local d p; d="sauvegarde-$(date +%Y%m%d-%H%M%S)"; mkdir -p "$d" || stop "dossier de sauvegarde"
    a shell getprop </dev/null > "$d/getprop.txt"
    a shell cmd overlay list </dev/null > "$d/overlays.txt"
    a shell dumpsys bluetooth_manager </dev/null > "$d/bluetooth.txt"
    # « disable-verity » change les partitions vbmeta : les garder permet de les remettre par câble
    for p in $(sh_ 'ls /dev/block/by-name/ 2>/dev/null' | grep -E '^vbmeta'); do
        a exec-out "dd if=/dev/block/by-name/$p 2>/dev/null" </dev/null > "$d/$p.img"
        [ "$(sha256sum "$d/$p.img" | cut -d' ' -f1)" = "$(sh_ "sha256sum /dev/block/by-name/$p" | cut -d' ' -f1)" ] \
            || stop "sauvegarde de $p incorrecte : rien n'a été modifié"
    done
    if ! ls "$d"/vbmeta*.img >/dev/null 2>&1; then
        [ "$ESSAI" = 1 ] || stop "partitions vbmeta introuvables : rien n'a été modifié"
    fi
    bon "sauvegarde dans $d"
}

# Relance l'interface d'Android (pas l'écran) pour qu'il relise les fichiers. Rien n'est écrit.
relancer_android() {
    local fin; fin=$((SECONDS + ATTENTE))
    dire "  …     Android se relance ($1), l'écran devient noir un moment"
    sh_ 'setprop sys.boot_completed 0; stop; sleep 3; start' >/dev/null
    while [ $SECONDS -lt $fin ]; do
        sleep 4
        joindre || continue
        [ "$(sh_ 'getprop sys.boot_completed' 2>/dev/null)" = 1 ] || continue
        [ -n "$(sh_ 'cmd overlay list' 2>/dev/null)" ] && { bon "Android relancé"; return 0; }
    done
    stop "Android ne s'est pas relancé. Éteindre et rallumer l'écran : tout revient comme avant."
}
essayer() {
    local ici m=/mnt/binnacle-essai
    [ -f "$APK" ] || stop "$APK manque à côté du script"
    ici=$(sha256sum "$APK" | cut -d' ' -f1)
    if present && actif; then dire "Déjà en place."; etat; return; fi
    controles || stop "écran non compatible en l'état : rien n'a été modifié"
    if ! present; then
        # copie de /product/overlay en mémoire (tmpfs), plus notre fichier, montée par-dessus l'original
        sh_ "mkdir -p $m && mount -t tmpfs -o mode=0755 tmpfs $m && cp -a /product/overlay/. $m/ && mkdir -p $m/BinnacleBluetooth" >/dev/null
        a push "$APK" "$m/BinnacleBluetooth/BinnacleBluetooth.apk" >/dev/null 2>&1
        sh_ "chown -R root:root $m; chmod 755 $m $m/BinnacleBluetooth; chmod 644 $m/BinnacleBluetooth/BinnacleBluetooth.apk; chcon -R u:object_r:vendor_overlay_file:s0 $m; mount --bind $m /product/overlay" >/dev/null
        [ "$(somme)" = "$ici" ] || stop "copie en mémoire incomplète. Redémarrer l'écran pour tout effacer."
        bon "fichier placé en mémoire"
        relancer_android "il découvre le fichier"
    fi
    [ -n "$(sh_ "pm path $PAQUET")" ] || stop "Android ne voit pas le fichier. Redémarrer l'écran pour tout effacer."
    sh_ "cmd overlay enable --user 0 $PAQUET" >/dev/null
    actif || stop "Android refuse d'activer le fichier. Redémarrer l'écran pour tout effacer."
    bon "fichier activé"
    relancer_android "le Bluetooth repart avec les appels"
    actif || stop "le fichier n'est pas resté activé. Redémarrer l'écran pour tout effacer."
    etat
    dire ""; dire "Essai en place JUSQU'AU PROCHAIN REDÉMARRAGE de l'écran. Suite : LISEZMOI.md, étape 3."
}

ouvrir_product() {   # rend /product modifiable ; reprend après redémarrage si l'écran le demande
    local r essai
    for essai in 1 2 3; do
        a remount >/dev/null 2>&1; attendre_root || stop "liaison perdue"
        [ "$(sh_ 'mkdir -p /product/overlay && touch /product/overlay/.essai && rm /product/overlay/.essai && echo oui' 2>/dev/null)" = oui ] && return 0
        [ $essai = 3 ] && break
        r=$(a disable-verity 2>&1 | tr -d '\r'); dire "        $(head -n 1 <<<"$r")"
        redemarrer "protection de la partie système levée"
    done
    stop "/product reste en lecture seule : le fichier n'a pas été posé"
}

installer() {
    local ici
    [ -f "$APK" ] || stop "$APK manque à côté du script"
    ici=$(sha256sum "$APK" | cut -d' ' -f1)
    if ! en_memoire && present && actif && [ "$(somme)" = "$ici" ]; then dire "Déjà installé."; etat; return; fi
    controles || stop "écran non compatible en l'état : rien n'a été modifié"
    if ! present || [ "$(somme)" != "$ici" ] || en_memoire; then
        if [ "${CONFIRME:-}" != oui ]; then
            stop "« installer » modifie la partie système : sur l'Android virtuel, cela l'a empêché de redémarrer.
        Ne le faire qu'après un « essayer » réussi, avec de quoi réparer l'écran par câble. Pour continuer :
        CONFIRME=oui bash tesla-bt.sh installer $IP"
        fi
        if en_memoire; then redemarrer "fin de l'essai en mémoire"; fi
        sauvegarder
        ouvrir_product
        sh_ "mkdir -p $DOSSIER" >/dev/null
        a push "$APK" "$CIBLE" >/dev/null 2>&1
        if [ "$(somme)" != "$ici" ]; then sh_ "rm -rf $DOSSIER"; stop "copie incomplète : fichier retiré"; fi
        sh_ "chown -R root:root $DOSSIER; chmod 755 $DOSSIER; chmod 644 $CIBLE; chcon u:object_r:vendor_overlay_file:s0 $DOSSIER $CIBLE; sync"
        bon "fichier posé"
        redemarrer "Android découvre le fichier"
    fi
    [ -n "$(sh_ "pm path $PAQUET")" ] || stop "Android ne voit pas le fichier. Lancer « retirer »."
    sh_ "cmd overlay enable --user 0 $PAQUET" >/dev/null
    actif || stop "Android refuse d'activer le fichier. Lancer « retirer »."
    bon "fichier activé"
    redemarrer "le Bluetooth repart avec les appels"
    actif || stop "le fichier n'est pas resté activé"
    etat
    dire ""; dire "Installé. Suite : associer la Tesla à l'écran (LISEZMOI.md, étape 3)."
}

desactiver() {
    sh_ "cmd overlay disable --user 0 $PAQUET" >/dev/null
    actif && stop "encore activé"
    bon "coupé"; redemarrer "Bluetooth d'avant"
}
retirer() {
    if en_memoire; then redemarrer "l'essai en mémoire s'efface"; present || { bon "plus aucune trace du fichier"; return; }; fi
    if [ -n "$(sh_ "pm path $PAQUET")" ]; then sh_ "cmd overlay disable --user 0 $PAQUET" >/dev/null; fi
    if present; then
        ouvrir_product
        sh_ "rm -r $DOSSIER; sync"
        present && stop "fichier toujours là"
        bon "fichier enlevé"
    fi
    redemarrer "Bluetooth d'avant"
    [ -z "$(sh_ "pm path $PAQUET")" ] && bon "plus aucune trace du fichier"
    dire "La protection d'Android reste levée, sans effet visible : ne pas chercher à la remettre."
}

nom_oui() {
    local v; v=$(version $CARPLAY)
    [ "$(printf '%s\n' 1.4.32 "$v" | sort -V | head -n 1)" = 1.4.32 ] || stop "CarPlay $v trop ancien : l'écran s'éteindrait pendant les appels (il faut 1.4.32)"
    local r; r=$(sh_ "pm grant $CARPLAY android.permission.CALL_PHONE && pm grant $CARPLAY android.permission.ANSWER_PHONE_CALLS \
        && pm disable com.android.dialer/com.android.incallui.InCallServiceImpl >/dev/null \
        && telecom set-phone-account-enabled $COMPTE && telecom set-user-selected-outgoing-phone-account $COMPTE && echo FAIT")
    case "$r" in *FAIT*) ;; *) nom_non; stop "refusé par Android, remis comme avant : $r";; esac
    bon "nom et boutons activés. Si l'écran s'éteint pendant un appel : nom-non"
}
nom_non() { sh_ "telecom set-phone-account-disabled $COMPTE" >/dev/null; bon "nom et boutons coupés (le son reste dans la voiture)"; }

journal() {
    local f; f="appel-$(date +%Y%m%d-%H%M%S).txt"
    dire "Passer un appel d'essai d'une minute maintenant. Fin : Ctrl+C."
    trap ':' INT
    a logcat -T 1 -v time </dev/null | tr -d '\r' | tee "$f" \
        | grep --line-buffered -E 'call to car|call microphone|call echo|carplay calls|head unit call state|InCallScreenOff|SCO'
    trap - INT
    { a shell dumpsys bluetooth_manager; a shell dumpsys audio; } </dev/null >> "$f" 2>&1
    dire ""
    if grep -q 'audio over Bluetooth hands-free' "$f"; then bon "le son de l'appel est passé dans la voiture"
    elif grep -q 'call to car' "$f"; then souci "envoi vers la voiture essayé, sans succès"
    else souci "aucun envoi vers la voiture : la Tesla n'était pas connectée à l'écran pour les appels"; fi
    dire "Journal complet : $f (contient des numéros et adresses, ne pas publier)"
}

case "$ACTION" in
    verifier)   preparer; if controles; then dire "Compatible."; etat; else stop "non compatible en l'état (rien n'a été modifié)"; fi;;
    essayer)    preparer; essayer;;
    installer)  preparer; installer;;
    etat)       preparer; etat;;
    journal)    preparer; journal;;
    nom-oui)    preparer; nom_oui;;
    nom-non)    preparer; nom_non;;
    desactiver) preparer; desactiver;;
    retirer)    preparer; retirer;;
    *) stop "action inconnue : $ACTION";;
esac
