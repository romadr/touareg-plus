#!/bin/ksh
@UPDATE_ENTRY@
stage_post() {
    # The SD has Next, not Post. Only this verified copy is runnable at boot.
    dest=$MODS/TouaregPlus/Post
    next=$STATE/next-stage
    [ ! -e "$dest" ] && [ ! -L "$dest" ] && [ ! -L "$next" ] || return 1
    [ ! -e "$next" ] || rm -rf "$next" || return 1
    mkdir "$next" || return 1
    matches "$KIT/inventory" @INVENTORY@ || return 1
    while read hash item; do
        case "$item" in
            ../Next/*)
                member=${item#../Next/}
                case "$member" in ''|*/*|.*) return 1;; esac
                put "$KIT/$item" "$next/$member" 644 &&
                    matches "$next/$member" "$hash" || return 1;;
        esac
    done < "$KIT/inventory"
    [ -s "$next/install.sh" ] && [ -s "$next/common.sh" ]
}
VERSION=@VERSION_NUMBER@
[ "$RELEASE_VERSION" = "$TRAIN" ] || fail WRONG_TRAIN
mounts || fail NO_MOUNT
@ENTRY_SCREEN@
status PRECHECK
uid=$(unit) || fail UNIT_UNKNOWN
[ "${#uid}" -ge 8 ] && [ "${#uid}" -le 128 ] || fail UNIT_UNKNOWN
[ ! -L "$STATE" ] && [ ! -L "$HOME_TP" ] || fail UNSAFE_LOCATION
[ ! -e "$STATE.removed" ] && [ ! -L "$STATE.removed" ] || fail CLEANUP_REQUIRED
carrier_ready || fail UNKNOWN_INSTALLATION
if [ -d "$STATE" ] && [ ! -e "$STATE/owner" ]; then
    # P2869 has no rmdir. After an interrupted mkdir, leave an empty
    # directory for the normal owner stamp below. Never adopt unknown files.
    if [ -f "$STATE/owner.new" ] && [ ! -L "$STATE/owner.new" ] &&
       [ "$(cat "$STATE/owner.new")" = "TP1 $uid" ]; then
        mv "$STATE/owner.new" "$STATE/owner" || fail STORAGE
    else
        for entry in "$STATE"/* "$STATE"/.[!.]* "$STATE"/..?*; do
            [ ! -e "$entry" ] && [ ! -L "$entry" ] || fail OTHER_UNIT
        done
    fi
fi
if [ -e "$STATE/owner" ]; then
    check_unit || fail OTHER_UNIT
    [ ! -e "$STATE/pending" ] && [ ! -e "$STATE/changing-bits" ] || fail RECOVERY_REQUIRED
    if [ -e "$BASE" ] || [ -e "$STATE/installed" ]; then
        status 'PRECHECK backups'
        intact "$BASE" && service_backup || fail BACKUP_INVALID
    fi
    if [ -f "$STATE/installed" ]; then
        prev=$(cat "$STATE/installed")
        case "$prev" in ''|*[!0-9]*) fail UNKNOWN_VERSION;; esac
        [ "$prev" -le "$VERSION" ] || fail NEWER_INSTALLED
        [ ! -L "$HOME_TP/pcm-v6" ] && [ ! -L "$HOME_TP/pcm-v6/danil_rus" ] || fail UNSAFE_LOCATION
        validbits "$BASE/5f" && [ -s "$STATE/live.$prev" ] || fail CURRENT_INVALID
        status 'PRECHECK installed'
        display verify
        check_live "$prev" && verifybits on &&
            [ "$(cat "$HOME_TP/CarPlay.checked")" = "TP1 Cm_0409 55adae9c 1664x752 8,4" ] || fail CURRENT_CHANGED
        [ "$prev" != "$VERSION" ] || finish ALREADY_INSTALLED same 0
    fi
fi
if [ ! -d "$BASE" ]; then
    [ ! -e "$HOME_TP" ] && [ ! -e "$CL/cl_render" ] &&
      [ ! -e "$CL/disable" ] && [ ! -e "$CL/v23_mode" ] && [ ! -e "$MODS/TouaregPlus/Persist/install.sh" ] &&
      [ ! -e /mnt/app/eso/hmi/lsd/jars/VWClusterNav_v6.jar ] || fail UNKNOWN_INSTALLATION
fi
status CHECK_PACKAGE
display package
# Inventory and checksums are generated at packaging time.
matches "$KIT/inventory" @INVENTORY@ || fail MEDIA_DAMAGED
while read hash item; do
    matches "$KIT/$item" "$hash" || fail "MEDIA_DAMAGED $item"
done < "$KIT/inventory"
[ -f "$SI" ] && [ -f "$BP" ] && [ -f "$VH" ] && [ -f "$INFO" ] || fail MISSING_STOCK
display prepare
mkdir -p "$STATE" || fail STORAGE
[ -f "$STATE/owner" ] || stamp "$STATE/owner" "TP1 $uid" || fail STORAGE
mkdir -p "$CL" /mnt/app/eso/hmi/lsd/jars "$MODS/TouaregPlus/Persist" /mnt/ota/modkit/touareg_dozor || fail STORAGE
if [ ! -d "$BASE" ]; then
    # No pending transaction or installed version. The first snapshot may
    # have been interrupted before its atomic rename. Never discard initial.
    [ ! -L "$STATE/initial-stage" ] || fail BACKUP_INVALID
    [ ! -d "$STATE/initial-stage" ] || rm -rf "$STATE/initial-stage" || fail BACKUP_FAILED
    snapshot "$STATE/initial-stage" || fail BACKUP_FAILED
    service_mode=shared
    if [ ! -e "${SERVICE}0" ] && [ ! -e /mnt/ota/modkit/modkit_persist.sh ]; then
        service_mode=owned
        [ -f "$SERVICE" ] && cp -p "$SERVICE" "$STATE/initial-stage/service" &&
          matches "$STATE/initial-stage/service" "$(fingerprint "$SERVICE")" &&
          stamp "$STATE/initial-stage/service.crc" "$(fingerprint "$SERVICE")" || fail BACKUP_SERVICE
    fi
    stamp "$STATE/initial-stage/service-mode" "$service_mode" || fail BACKUP_SERVICE
    mv "$STATE/initial-stage" "$BASE" || fail BACKUP_FAILED
fi
intact "$BASE" && service_backup || fail BACKUP_FAILED
display carplay
helper=/mnt/app/eso/bin/apps/tp-view-helper
if [ -f "$helper" ] && matches "$helper" "$(fingerprint "$KIT/vhpatch")"; then
    rm -f "$helper" || fail STAGING_CONFLICT
fi
[ ! -e "$helper" ] && [ ! -L "$helper" ] || fail STAGING_CONFLICT
put "$KIT/vhpatch" "$helper" 755 || fail STAGING_FAILED
trap 'stop_watch; discard_held; rm -f "$helper"' 0
view() {
    LD_PRELOAD= LD_LIBRARY_PATH=/mnt/app/armle/lib:/mnt/app/armle/usr/lib:/mnt/app/eso/lib:/lib:/usr/lib "$helper" "$@"
}
test_view() {
    "$AWK" -v width="$2" -v height="$3" '
      { sub(/[[:space:]]+$/, "") }
      /^Layout[.]Carplay[.]Canvas_Dimension[.]width=/ {
        w++; if ($0 != "Layout.Carplay.Canvas_Dimension.width=" width) bad=1 }
      /^Layout[.]Carplay[.]Canvas_Dimension[.]height=/ {
        h++; if ($0 != "Layout.Carplay.Canvas_Dimension.height=" height) bad=1 }
      END { if (bad || w != 1 || h != 1) exit 1 }
    ' "$1"
}
layout=$(view check "$VH" "$KIT/carplay.patch") || fail UNKNOWN_LAYOUT
view_file=$STATE/view
info_file=$STATE/info
case "$layout" in
    stock)
        test_view "$INFO" 1152 592 || fail UNKNOWN_LAYOUT
        view apply "$VH" "$KIT/carplay.patch" "$STATE/view" || fail VIEW_FAILED
        sed -e 's/^Layout[.]Carplay[.]Canvas_Dimension[.]width=1152/Layout.Carplay.Canvas_Dimension.width=1664/' \
            -e 's/^Layout[.]Carplay[.]Canvas_Dimension[.]height=592/Layout.Carplay.Canvas_Dimension.height=752/' "$INFO" > "$STATE/info" || fail VIEW_FAILED;;
    patched)
        test_view "$INFO" 1664 752 || fail UNKNOWN_LAYOUT
        info_file=$INFO
        view_file=$VH;;
    *) fail UNKNOWN_LAYOUT;;
esac
test_view "$info_file" 1664 752 && [ "$(view check "$view_file" "$KIT/carplay.patch")" = patched ] || fail VIEW_FAILED
"$AWK" -f "$KIT/carplay.awk" "$SI" > "$STATE/si" && [ -s "$STATE/si" ] &&
"$AWK" -f "$KIT/bundles.awk" "$BP" > "$STATE/bp" && [ -s "$STATE/bp" ] || fail UNSUPPORTED_CONFIG
display verify
# Below this point only discard scratch owned by a completed or rolled-back TP transaction.
check_unit && intact "$BASE" && [ ! -e "$STATE/pending" ] || fail RECOVERY_REQUIRED
for scratch in previous previous-data staging failed-data; do
    [ ! -L "$STATE/$scratch" ] || fail STAGING_CONFLICT
    [ ! -d "$STATE/$scratch" ] || rm -rf "$STATE/$scratch" || fail STAGING_CONFLICT
done
snapshot "$LAST" || fail BACKUP_FAILED
if [ ! -f "$STATE/installed" ]; then
    [ ! -e "$HOME_TP" ] && touch "$LAST/clean" || fail UNKNOWN_INSTALLATION
fi
mkdir "$STATE/staging" || fail NO_SPACE
# Store the checksums of the intended payload before changing live files.
# Dynamic configuration comes from our verified transformation of stock.
live=$STATE/live.$VERSION
[ ! -L "$live.new" ] && [ ! -d "$live" ] || fail STAGING_CONFLICT
while read key path mode; do
    case "$key" in
        info) hash=$(fingerprint "$info_file");;
        view) hash=$(fingerprint "$view_file");;
        si|bp) hash=$(fingerprint "$STATE/$key");;
        *) hash=$("$AWK" -v name="$key" '$2==name{print $1}' "$KIT/inventory");;
    esac
    [ "${#hash}" = 16 ] && printf '%s %s\n' "$hash" "$path" >&3 || fail STAGE_INVALID
done < "$LAST/list" 3> "$live.new" || fail NO_SPACE
: > "$LAST/assets" || fail NO_SPACE
while read hash item; do
    case "$item" in data/*)
        # Do not touch the live installation before the pending marker.
        case "$item" in */.*|*//*) fail STAGE_INVALID;; esac
        name=${item#data/}
        target=$STATE/staging/$name
        existing=$HOME_TP/$name
        [ -d "${target%/*}" ] || mkdir -p "${target%/*}" || fail NO_SPACE
        if [ -f "$STATE/installed" ] && asset_path "$name" &&
           [ ! -L "$HOME_TP/pcm-v6" ] && [ ! -L "${existing%/*}" ] && matches "$existing" "$hash"; then
            printf '%s %s\n' "$hash" "$name" >> "$LAST/assets" || fail NO_SPACE
        else
            cp "$KIT/$item" "$target" || fail NO_SPACE
            matches "$target" "$hash" || fail STAGE_INVALID
        fi
        printf '%s %s\n' "$hash" "$existing" >&3 || fail NO_SPACE;;
    esac
done < "$KIT/inventory" 3>> "$live.new" || fail NO_SPACE
matches "$KIT/inventory" @INVENTORY@ && mv -f "$live.new" "$live" &&
    stamp "$live.crc" "$(fingerprint "$live")" && matches "$live" "$(cat "$live.crc")" || fail STAGE_INVALID
stamp "$LAST/assets.crc" "$(fingerprint "$LAST/assets")" || fail STORAGE
stamp "$STATE/pending" "files $VERSION" || fail STORAGE
trap 'rollback ABORTED' 1 2 15
display apply
if [ -e "$HOME_TP" ]; then
    mv "$HOME_TP" "$STATE/previous-data" || rollback MOVE_DATA
    move_assets stage || rollback MOVE_ASSETS
fi
mv "$STATE/staging" "$HOME_TP" || rollback NEW_DATA
while read key path mode; do
    expected=$("$AWK" -v dest="$path" '$2==dest{print $1}' "$live")
    if matches "$path" "$expected" && { [ "$mode" != 755 ] || [ -x "$path" ]; }; then
        continue
    fi
    case "$key" in
        info|view) [ "$layout" = stock ] || rollback VIEW_CHANGED; source="$STATE/$key";;
        si|bp) source="$STATE/$key";;
        *) source="$KIT/$key";;
    esac
    put "$source" "$path" "$mode" || rollback "$key"
done < "$LAST/list"
[ "$(view check "$VH" "$KIT/carplay.patch")" = patched ] && test_view "$INFO" 1664 752 ||
    rollback VIEW_MISMATCH
stamp "$HOME_TP/CarPlay.checked" "TP1 Cm_0409 55adae9c 1664x752 8,4" || rollback VIEW_STATUS
echo "CARPLAY_CHECKED Cm_0409=55adae9c info=1664x752 canvas=1664x752 origin=8,4"
stamp "$STATE/pending" "post $VERSION" || rollback POST_STATUS
publish_post || rollback PUBLISH_POST
status WAITING_FOR_POST
display wireless
