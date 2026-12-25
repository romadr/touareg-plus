KIT=$MOD_PATH
CARD=$MEDIA_PATH
# ModKit continues after a failed Update. Hold its temporary wrapper until
# Update has verified the payload. This never moves the installed service.
staged=/mnt/persist_new/servicemgrmibhigh.sh
held=$staged.tp-held
if [ ! -s "$staged" ] || [ -L "$staged" ] || [ -L "$held" ] ||
   [ -d "$held" ] || ! mv -f "$staged" "$held"; then
    echo "CARRIER_NOT_STAGED stage=precheck"
    exit 1
fi

discard_held() {
    # Only the temporary copy moved above. Leave the live service alone.
    [ ! -f "$held" ] || rm -f "$held"
}
trap 'discard_held' 0

service_elf() {
    [ "$(dd if="$1" bs=1 count=4 2>/dev/null)" = "$(printf '\177ELF')" ]
}

# Match the two layouts understood by ModKit before changing live files.
# A leftover persist script next to the stock ELF would cause publish_post
# to copy that ELF as the wrapper, leaving no way to run Post on reboot.
carrier_ready() {
    persist=/mnt/ota/modkit/modkit_persist.sh
    [ -f "$SERVICE" ] && [ ! -L "$SERVICE" ] && [ ! -L "${SERVICE}0" ] &&
        [ ! -L "$persist" ] || return 1
    if [ ! -e "${SERVICE}0" ] && [ ! -e "$persist" ]; then
        [ ! -e "$STATE/installed" ] && service_elf "$SERVICE"
    else
        [ -f "${SERVICE}0" ] && [ -f "$persist" ] && [ -s "$persist" ] &&
            service_elf "${SERVICE}0" &&
            [ "$(dd if="$SERVICE" bs=1 count=2 2>/dev/null)" = '#!' ]
    fi
}
. "$KIT/common.sh" || exit 1
trap 'stop_watch; discard_held' 0

publish_post() {
    stage_post || return 1
    [ -s /mnt/persist_new/modkit_persist.sh ] && [ -s "$held" ] || return 1
    # Keep an existing ModKit framework when the carrier refreshes its files.
    if [ -f /mnt/ota/modkit/modkit_persist.sh ]; then
        put "$SERVICE" "$held" 755 &&
        put /mnt/ota/modkit/modkit_persist.sh /mnt/persist_new/modkit_persist.sh 755 || return 1
    fi
    mv "$next" "$dest" || return 1
    if ! mv -f "$held" "$staged"; then
        mv "$dest" "$next"
        return 1
    fi
    sync
}
