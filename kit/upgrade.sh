# Called synchronously by the installed ModKit v2 before it enumerates Post.
# This package has no SWDL manifests, service wrapper or framework installer.
CARD=${0%/*}
case "$CARD" in /fs/sda0|/fs/sdb0) ;; *) exit 0;; esac
KIT=$CARD/TouaregPlusUpdate/Update
started=$CARD/TouaregPlusUpdate/Started
[ ! -e "$started" ] && [ ! -L "$started" ] || exit 0
[ -f "$CARD/TouaregPlus.card" ] && [ ! -L "$CARD/TouaregPlus.card" ] &&
    [ "$(cat "$CARD/TouaregPlus.card")" = "@VERSION_NUMBER@" ] || exit 0
@BOOT_COMMON@

# The shared Update exit trap also runs after the view helper was staged.
# Only the full installer holds a temporary service wrapper.
discard_held() { :; }

# Claim this SD once, including on failure. A normal boot with the card
# left in must not repeat a partial transaction or start another reboot.
[ -d "$KIT" ] && [ ! -L "$CARD/TouaregPlusUpdate" ] && [ ! -L "$KIT" ] &&
    [ ! -L "$CARD/TouaregPlus-status.txt" ] || exit 1
mkdir "$started" && sync || fail CHECK_CARD
for other in Meta Data Mods Recovery TPCheck TouaregPlus-restored; do
    [ ! -e "$CARD/$other" ] || fail MIXED_MEDIA
done
for other in /fs/sda0 /fs/sdb0 /fs/usb0_0 /fs/usb1_0; do
    [ "$other" = "$CARD" ] || [ ! -e "$other/TouaregPlus.card" ] || fail MIXED_MEDIA
done

carrier_ready() {
    [ "$MODKIT_VERSION" = 2 ] &&
        matches "$SERVICE" @WRAPPER@ && [ -x "$SERVICE" ] &&
        matches /mnt/ota/modkit/modkit_persist.sh @PERSIST@ &&
        [ -f "${SERVICE}0" ] && [ ! -L "${SERVICE}0" ] && [ -x "${SERVICE}0" ] &&
        [ "$(dd if="${SERVICE}0" bs=1 count=4 2>/dev/null)" = "$(printf '\177ELF')" ] &&
        [ ! -L "$MODS" ] && [ ! -L "$MODS/TouaregPlus" ] &&
        [ ! -L "$MODS/TouaregPlus/Persist" ] &&
        [ ! -e "$MODS/TouaregPlus/uninstall.txt" ] &&
        [ ! -e "$MODS/TouaregPlus/Post" ] && [ ! -L "$MODS/TouaregPlus/Post" ]
}
publish_post() {
    stage_post && carrier_ready && [ -d "$started" ] || return 1
    mv "$next" "$dest" || return 1
    sync
}

# ModKit sets RELEASE_VERSION only after its SD callbacks return.
carrier_ready || fail UNKNOWN_INSTALLATION
RELEASE_VERSION=$("$PC" b:46924065:401 | cut -c 61- |
    "$AWK" '{gsub(/[. \t\r]/,"");printf "%s",$0}')
