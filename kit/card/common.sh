# Shared by Update, Post and Recovery. All file targets are compiled into the card.
umask 022
export LC_ALL=C
export PATH=/proc/boot:/bin:/usr/bin:/mnt/app/armle/bin:/mnt/app/armle/usr/bin
TRAIN=MH2p_ER_VWG36_P2869
STATE=/mnt/ota/touareg-plus
BASE=$STATE/initial
LAST=$STATE/previous
HOME_TP=/mnt/ota/modkit/touareg_dozor/v1
MODS=/mnt/ota/modkit/Mods
CL=/mnt/app/eso/bin/apps/cluster
VH=/mnt/app/eso/hmi/lsd/Resources/skin1/viewhandler.zip
INFO=/mnt/app/eso/hmi/lsd/Resources/skin1/info.txt
SI=/mnt/system/etc/eso/production/smartphone_integrator.json
BP=/mnt/app/eso/hmi/lsd/config/bundles.properties
SERVICE=/mnt/app/eso/bin/servicemgrmibhigh
PC=/mnt/app/armle/usr/bin/pc
SHOW=/mnt/app/eso/bin/apps/showimage
HD=/mnt/app/armle/usr/bin/hd
GZ=/mnt/app/armle/bin/gzip
AWK=/mnt/app/armle/bin/gawk
# USB ports and wired Apple DIO belong to the factory configuration.
# Keep them in the readback and in snapshots for earlier TP1 installations.
WIRED='600:19.6 600:19.7 22AD:8.0'
WIRELESS='600:24.3 22AD:8.2 22AD:17.5 22AD:23.3'
BITS="$WIRED $WIRELESS"
status() {
    echo "$1"
    if [ -n "$CARD" ] && [ -d "$CARD" ]; then
        printf '%s\n' "$1" > "$CARD/TouaregPlus-status.txt" || :
    fi
}
# Only active while the card scripts own a splash screen.
stage=precheck
watcher=
stop_watch() {
    if [ -n "$watcher" ]; then
        kill "$watcher" 2>/dev/null || :
        wait "$watcher" 2>/dev/null || :
        watcher=
    fi
}
trap 'stop_watch' 0
moving() {
    [ -s /tmp/dash.state ] && grep -q 'spd=[-+0.]*[1-9]' /tmp/dash.state
}
watch_speed() {
    while sleep 1; do
        if moving; then
            "$SHOW" h 0 2>/dev/null || :
        fi
    done
}
display() {
    stage=$1
    image="$KIT/$1.jpg"
    # Next travels to the unit as Post only after the Update checks succeed.
    case "$KIT/$1" in */Update/error|*/Update/wireless) image="$KIT/../Next/$1.jpg";; esac
    if [ -x "$SHOW" ] && [ -z "$watcher" ]; then
        watch_speed </dev/null >/dev/null 2>&1 &
        watcher=$!
    fi
    if moving; then
        "$SHOW" h 0 2>/dev/null || :
        return 0
    fi
    [ ! -x "$SHOW" ] || "$SHOW" s 0 "$image" 2>/dev/null || :
}
finish() {
    status "$1"
    sync
    display "$2"
    if [ "$2" = error ]; then sleep 10; else sleep 4; fi
    [ ! -x "$SHOW" ] || "$SHOW" h 0 2>/dev/null || :
    exit "$3"
}
fail() {
    reason=$1
    if [ "$reason" = RECOVERY_REQUIRED ] && [ -s "$STATE/pending" ]; then
        reason="$reason $(cat "$STATE/pending")"
    fi
    finish "$reason stage=$stage" error 1
}
fingerprint() {
    [ -f "$1" ] && [ ! -L "$1" ] || return 1
    "$GZ" -1 -c < "$1" | tail -c 8 | "$HD" -v -A n -t x1 |
        "$AWK" '{for(i=1;i<=NF;i++) printf "%s",tolower($i)}'
}
matches() {
    [ "${#2}" = 16 ] && [ "$(fingerprint "$1")" = "$2" ]
}
stamp() {
    [ ! -L "$1" ] && [ ! -d "$1" ] && [ ! -L "$1.new" ] &&
    printf '%s\n' "$2" > "$1.new" && mv -f "$1.new" "$1" && sync
}
unit() {
    [ -r /dev/nvsku/serial_num ] || return 1
    cat /dev/nvsku/serial_num | "$HD" -v -A n -t x1 | "$AWK" '{for(i=1;i<=NF;i++) printf "%s",tolower($i)}'
}
check_unit() {
    uid=$(unit) || return 1
    [ "${#uid}" -ge 8 ] && [ "${#uid}" -le 128 ] || return 1
    [ ! -L "$STATE" ] && [ ! -L "$STATE/owner" ] && [ ! -L "$BASE" ] && [ ! -L "$LAST" ] &&
      [ "$(cat "$STATE/owner")" = "TP1 $uid" ]
}
put() {
    [ ! -L "$2" ] && [ ! -d "$2" ] && [ ! -L "$2.tp-tmp" ] && [ ! -d "$2.tp-tmp" ] &&
      cp "$1" "$2.tp-tmp" && chmod "$3" "$2.tp-tmp" &&
      matches "$2.tp-tmp" "$(fingerprint "$1")" && mv -f "$2.tp-tmp" "$2"
}
mounts() {
    [ -d /mnt/app/eso ] || mount -t qnx6 /dev/mnanda0t177.1 /mnt/app || return 1
    [ -d /mnt/system/etc ] || mount -o noatime,nosuid,noexec /dev/fs0p1 /mnt/system || return 1
    mount -uw /mnt/app && mount -uw /mnt/system && mount -uw /mnt/ota
}
targets() {
    cat <<EOF
@TARGETS@
EOF
}
snapshot() {
    mkdir "$1" || return 1
    targets > "$1/list" || return 1
    while read key path mode; do
        [ ! -L "$path" ] || return 1
        if [ -f "$path" ]; then
            cp -p "$path" "$1/$key" || return 1
            hash=$(fingerprint "$path")
            matches "$1/$key" "$hash" || return 1
        elif [ ! -e "$path" ]; then hash=absent
        else return 1; fi
        printf '%s %s\n' "$key" "$hash" >> "$1/checks" || return 1
    done < "$1/list"
    stamp "$1/ready" "$(fingerprint "$1/checks")" && intact "$1"
}
intact() {
    [ -f "$1/ready" ] && matches "$1/checks" "$(cat "$1/ready")" &&
      [ "$(targets)" = "$(cat "$1/list")" ] || return 1
    while read key path mode; do
        hash=$("$AWK" -v key="$key" '$1==key{print $2}' "$1/checks")
        [ "$hash" = absent ] || matches "$1/$key" "$hash" || return 1
    done < "$1/list"
}
service_backup() {
    # Original TP1 units have no service-mode marker. A complete pair means
    # Touareg+ owns the wrapper. No pair means ModKit was already present.
    if [ -e "$BASE/service" ] || [ -e "$BASE/service.crc" ]; then
        [ -f "$BASE/service.crc" ] && [ ! -L "$BASE/service.crc" ] &&
            matches "$BASE/service" "$(cat "$BASE/service.crc")" || return 1
        service_mode=owned
    else
        [ ! -L "$BASE/service" ] && [ ! -L "$BASE/service.crc" ] || return 1
        service_mode=shared
    fi
    [ ! -L "$BASE/service-mode" ] && { [ ! -e "$BASE/service-mode" ] ||
        [ "$(cat "$BASE/service-mode")" = "$service_mode" ]; }
}
check_live() {
    # Read only expectations written by Update, never derive them in Post.
    live=$STATE/live.$1
    [ -s "$live" ] && matches "$live" "$(cat "$live.crc")" || return 1
    while read hash path; do
        matches "$path" "$hash" || return 1
    done < "$live"
    # Older TP1 live lists only include system files.
    [ -s "$HOME_TP/READY" ] && [ -s "$HOME_TP/nav-v3.tpv" ] &&
        [ -s "$HOME_TP/pcm-v6/READY" ] && [ -s "$HOME_TP/settings.csv" ] || return 1
    for db in "$HOME_TP"/*.tpr; do
        [ -s "$db" ] && [ -s "$db.idx" ] || return 1
    done
}
restore() {
    intact "$1" || return 1
    while read key path mode; do
        [ ! -L "$path" ] || return 1
        if grep -q "^$key absent"'$' "$1/checks"; then
            [ ! -e "$path" ] || rm -f "$path" || return 1
        else
            put "$1/$key" "$path" "$mode" || return 1
        fi
    done < "$1/list"
    sync
}
readbit() {
    group=${1%%:*}; pair=${1#*:}
    case "$group" in 600) size=25;; 22AD) size=30;; *) return 1;; esac
    dump=$("$PC" "b:0x5F22:0x$group") || return 1
    printf '%s\n' "$dump" | "$AWK" -v expected="$size" -v pos="${pair%.*}" -v bit="${pair#*.}" -f "$KIT/bit.awk"
}
readbits() {
    for b in $BITS; do
        val=$(readbit "$b") || return 1
        case "$val" in 0|1) printf '%s %s\n' "$b" "$val";; *) return 1;; esac
    done
}
validbits() {
    [ -f "$1.crc" ] && matches "$1" "$(cat "$1.crc")" || return 1
    for b in $BITS; do
        case "$("$AWK" -v name="$b" '$1==name{print $2}' "$1")" in 0|1) :;; *) return 1;; esac
    done
}
savebits() {
    readbits > "$1.new" && mv -f "$1.new" "$1" &&
    stamp "$1.crc" "$(fingerprint "$1")" && validbits "$1"
}
verifybits() {
    # On a normal upgrade only the four wireless settings are prerequisites.
    if [ "$1" != on ]; then validbits "$1" || return 1; fi
    for b in ${2:-$WIRELESS}; do
        if [ "$1" = on ]; then val=1
        else val=$("$AWK" -v name="$b" '$1==name{print $2}' "$1"); fi
        actual=$(readbit "$b") && [ "$actual" = "$val" ] || return 1
    done
}
# Settings adapted from LawPaul/MH2p_CarPlay Post, CC BY-NC-SA 4.0.
# https://github.com/LawPaul/MH2p_CarPlay  See Credits/MH2p_CarPlay_LICENSE.md.
# Changes: per-unit backup, readback, rollback. Requires existing App-Connect.
applybits() {
    scope="$WIRELESS"
    if [ "$1" != on ]; then
        validbits "$1" || return 1
        # Older versions managed seven bits. A rollback of a failed Post
        # also repairs any collateral changes detected by the readback.
        if ! grep -q '^scope wireless$' "$1"; then scope="$BITS"; fi
    fi
    for b in $scope; do
        if [ "$1" = on ]; then val=1
        else val=$("$AWK" -v name="$b" '$1==name{print $2}' "$1"); fi
        before=$(readbit "$b") || return 1
        [ "$before" != "$val" ] || continue
        "$PC" "b:0x5F22:0x$b" "$val" || return 1
        [ "$(readbit "$b")" = "$val" ] || return 1
    done
    verifybits "$1" "$scope" || return 1
    if [ "$1" = on ]; then verifybits "$LAST/5f" "$WIRED" || return 1; fi
    return 0
}
# Only immutable graphics and sound files are eligible. Never carry over
# preferences, software, trust roots, databases or an unlisted directory.
asset_path() {
    case "$1" in
        nav-v3.tpv|pcm-v6/READY) return 0;;
        */.*|*[!A-Za-z0-9._/-]*) return 1;;
        pcm-v6/*.pcm)
            case "${1%/*}" in pcm-v6|pcm-v6/danil_rus) return 0;; *) return 1;; esac;;
        *) return 1;;
    esac
}
move_assets() {
    # All three directories are on /mnt/ota. A rename can fail between any
    # two entries, so undo by checking each destination, in either phase.
    matches "$LAST/assets" "$(cat "$LAST/assets.crc")" || return 1
    old_root=$STATE/previous-data
    new_root=$STATE/staging
    if [ "$1" = undo ] && [ -d "$HOME_TP" ]; then new_root=$HOME_TP; fi
    [ ! -L "$old_root" ] && [ ! -L "$new_root" ] &&
        [ ! -L "$old_root/pcm-v6" ] && [ ! -L "$new_root/pcm-v6" ] || return 1
    while read digest name; do
        asset_path "$name" || return 1
        old_file=$old_root/$name
        new_file=$new_root/$name
        [ ! -L "${old_file%/*}" ] && [ ! -L "${new_file%/*}" ] || return 1
        if [ "$1" = undo ]; then
            if [ ! -e "$old_file" ]; then
                [ ! -L "$old_file" ] && matches "$new_file" "$digest" &&
                    mv "$new_file" "$old_file" || return 1
            else
                matches "$old_file" "$digest" || return 1
            fi
        else
            [ -f "$old_file" ] && [ ! -L "$old_file" ] &&
                [ ! -e "$new_file" ] && [ ! -L "$new_file" ] &&
                mv "$old_file" "$new_file" || return 1
        fi
    done < "$LAST/assets"
}
restore_last() {
    check_unit && intact "$LAST" || return 1
    if [ -f "$STATE/changing-bits" ]; then applybits "$LAST/5f" || return 1; fi
    restore "$LAST" || return 1
    if [ -d "$STATE/previous-data" ]; then
        move_assets undo || return 1
        [ ! -e "$HOME_TP" ] || mv "$HOME_TP" "$STATE/failed-data" || return 1
        mv "$STATE/previous-data" "$HOME_TP" || return 1
    elif [ -f "$LAST/clean" ] && [ -e "$HOME_TP" ]; then
        mv "$HOME_TP" "$STATE/failed-data" || return 1
    fi
    if [ -f "$STATE/installed" ]; then
        prior=$(cat "$STATE/installed")
        case "$prior" in ''|*[!0-9]*) return 1;; esac
        check_live "$prior" || return 1
    fi
    [ ! -d "$STATE/failed-data" ] || rm -rf "$STATE/failed-data" || return 1
    rm -f "$STATE/changing-bits" "$STATE/pending" && sync
}
rollback() {
    trap '' 1 2 15
    if restore_last; then fail "ROLLED_BACK $1"; fi
    fail "RECOVERY_REQUIRED $1"
}
