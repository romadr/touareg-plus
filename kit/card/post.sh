#!/bin/ksh
KIT=$MOD_PATH
CARD=
. "$KIT/common.sh" || exit 1
VERSION=@VERSION_NUMBER@
[ "$RELEASE_VERSION" = "$TRAIN" ] && [ -f "$STATE/pending" ] || exit 0
for m in /fs/sda0 /fs/sdb0 /fs/usb0_0 /fs/usb1_0; do
    if [ -f "$m/TouaregPlus.card" ] && [ "$(cat "$m/TouaregPlus.card")" = "$VERSION" ]; then CARD=$m;break;fi
done
mounts && check_unit && intact "$BASE" && service_backup && intact "$LAST" || fail RESTORE_REQUIRED
[ "$(cat "$STATE/pending")" = "post $VERSION" ] || fail RECOVERY_REQUIRED
display wireless
trap 'rollback POST_ABORTED' 1 2 15
[ "$(cat "$HOME_TP/CarPlay.checked")" = "TP1 Cm_0409 55adae9c 1664x752 8,4" ] || rollback VIEW_STATUS
check_live "$VERSION" || rollback VERIFY_LIVE
savebits "$LAST/5f" || rollback READ_5F
# This boot's validated snapshot precedes any writes. On upgrades the
# original Recovery backup can be older than the current 5F configuration.
wireless_before=$("$AWK" '$1=="22AD:23.3"{print $2}' "$LAST/5f") || wireless_before=unknown
case "$wireless_before" in 0|1) :;; *) wireless_before=unknown;; esac
stamp "$STATE/pending" "5f $VERSION" || rollback SAVE_5F
if ! validbits "$BASE/5f"; then
    # A missing pair is repairable only before the very first 5F write.
    [ ! -e "$STATE/installed" ] && [ ! -e "$STATE/changing-bits" ] || rollback BACKUP_5F
    { cat "$LAST/5f" && printf 'scope wireless\n'; } > "$LAST/initial-5f" &&
        put "$LAST/initial-5f" "$BASE/5f" 600 &&
        stamp "$BASE/5f.crc" "$(fingerprint "$LAST/initial-5f")" || rollback SAVE_5F
fi
validbits "$BASE/5f" && stamp "$STATE/changing-bits" yes || rollback BACKUP_5F
applybits on || rollback WRITE_5F
# Commit once. Signals must not roll back a version already published.
trap '' 1 2 15
prior=
[ ! -f "$STATE/installed" ] || prior=$(cat "$STATE/installed")
stamp "$STATE/installed" "$VERSION" || rollback STORAGE
rm -f "$STATE/changing-bits" "$STATE/pending" || fail RECOVERY_REQUIRED
sync
# Keep the original TP1 snapshot and this version's live list for Recovery.
rm -rf "$STATE/previous-data" "$LAST" || fail CLEANUP_REQUIRED
rm -f "$STATE/view" "$STATE/info" "$STATE/si" "$STATE/bp" || fail CLEANUP_REQUIRED
case "$prior" in
    ''|*[!0-9]*|"$VERSION") :;;
    *) rm -f "$STATE/live.$prior" "$STATE/live.$prior.crc" || fail CLEANUP_REQUIRED;;
esac
finish "INSTALLED $VERSION CARPLAY_CHECKED=1664x752@8,4 WIRELESS_5F=VERIFIED APPLE_DIO_WIRELESS_BEFORE=$wireless_before" notice 0
