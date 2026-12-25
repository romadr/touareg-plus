#!/bin/ksh
CARD=${0%/*}
KIT=$CARD/Recovery
[ -f "$KIT/TP1" ] && [ ! -f "$CARD/TouaregPlus-restored" ] || exit 0
. "$KIT/common.sh" || exit 1
fw=$("$PC" b:46924065:401 | cut -c 61- | sed ':a;N;$!ba;s/\n//g' | sed -e 's/\.//g' -e 's/ //g')
[ "$fw" = "$TRAIN" ] || fail WRONG_TRAIN
removed=$STATE.removed
[ ! -L "$removed" ] && [ ! -L "$STATE" ] || fail CLEANUP_REQUIRED
if [ -e "$removed" ]; then
    # Resume a finalisation interrupted while switching the service back.
    [ ! -e "$STATE" ] && [ "$(cat "$removed/pending")" = recovery ] || fail CLEANUP_REQUIRED
    STATE=$removed
    BASE=$STATE/initial
    LAST=$STATE/previous
fi
check_unit && intact "$BASE" || fail NO_VALID_BACKUP
service_backup || fail BACKUP_SERVICE_INVALID
restore_bits=0
if [ -f "$STATE/installed" ] || [ -f "$STATE/changing-bits" ]; then
    validbits "$BASE/5f" || fail NO_VALID_5F_BACKUP
    restore_bits=1
fi
# Reserve the card marker before any changes. Its final name is published
# only after recovery succeeds, so an interrupted run remains retryable.
marker=$CARD/TouaregPlus-restored
[ ! -e "$marker" ] && [ ! -L "$marker" ] && [ ! -L "$marker.new" ] &&
    printf 'TP1\n' > "$marker.new" && sync && [ "$(cat "$marker.new")" = TP1 ] || fail CHECK_CARD
display recovery
mounts || fail NO_MOUNT
stamp "$STATE/pending" recovery || fail RECOVERY_REQUIRED
if [ "$restore_bits" = 1 ]; then applybits "$BASE/5f" || fail RESTORE_5F; fi
restore "$BASE" || fail RESTORE_FILES
post=$MODS/TouaregPlus/Post
if [ -e "$post" ]; then
    [ -d "$post" ] && [ ! -L "$post" ] && [ ! -e "$STATE/removed-post" ] &&
        mv "$post" "$STATE/removed-post" || fail RESTORE_DATA
fi
if [ -d "$HOME_TP" ]; then
    { [ -f "$HOME_TP/READY" ] || [ -f "$HOME_TP/CarPlay.checked" ]; } && [ ! -L "$HOME_TP" ] &&
    [ ! -e "$STATE/removed-data" ] && mv "$HOME_TP" "$STATE/removed-data" || fail RESTORE_DATA
fi
# Retain a pre-existing toolkit and any shared installation.
shared=0
[ "$service_mode" = owned ] || shared=1
for mod in "$MODS"/*; do
    [ -d "$mod" ] && [ "$mod" != "$MODS/TouaregPlus" ] && shared=1
done
if [ "$shared" = 0 ]; then
    if ! matches "$SERVICE" "$(cat "$BASE/service.crc")"; then
        matches "$SERVICE" @WRAPPER@ && matches "${SERVICE}0" "$(cat "$BASE/service.crc")" || shared=1
    fi
    if [ -e "${SERVICE}0" ]; then matches "${SERVICE}0" "$(cat "$BASE/service.crc")" || shared=1; fi
    if [ -e /mnt/ota/modkit/modkit_persist.sh ]; then matches /mnt/ota/modkit/modkit_persist.sh @PERSIST@ || shared=1; fi
fi
check_unit && intact "$BASE" && service_backup || fail RECOVERY_REQUIRED
[ "$(cat "$marker.new")" = TP1 ] || fail CHECK_CARD
if [ "$STATE" != "$removed" ]; then
    mv "$STATE" "$removed" && sync || fail CLEANUP_REQUIRED
    STATE=$removed
    BASE=$STATE/initial
fi
if [ "$shared" = 0 ]; then
    put "$BASE/service" "$SERVICE" 755 || fail RESTORE_SERVICE
    matches "$SERVICE" "$(cat "$BASE/service.crc")" && sync || fail RESTORE_SERVICE
    rm -f "${SERVICE}0" /mnt/ota/modkit/modkit_persist.sh || fail RESTORE_SERVICE
fi
rm -rf "$removed" && sync || fail CLEANUP_REQUIRED
mv -f "$marker.new" "$marker" || fail CHECK_CARD
finish "RESTORED shared=$shared" restored 0
