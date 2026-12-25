#!/bin/ksh
# Derived from Touarego C11 Persist. Keep only the runtime state and display service.
export PATH=/proc/boot:/bin:/usr/bin:/mnt/app/armle/bin:/mnt/app/armle/usr/bin
[ "$RELEASE_VERSION" = MH2p_ER_VWG36_P2869 ] || exit 1
[ -f /mnt/ota/touareg-plus/installed ] && [ ! -e /mnt/ota/touareg-plus/pending ] || exit 0
D=/mnt/app/eso/bin/apps/cluster
[ ! -e "$D/disable" ] || exit 0
ST=/tmp/cluster_cp.state
[ -e "$ST" ] || : > "$ST"
chmod 666 "$ST" || exit 1
touch /tmp/cl_alt_on
echo none > /tmp/cl_alt_cmd
chmod 666 /tmp/cl_alt_cmd
export LD_LIBRARY_PATH=/mnt/app/armle/lib:/mnt/app/armle/usr/lib:/mnt/app/armle/graphics:/eso/lib:/lib:/usr/lib
export CL_ZOOM=0
if [ -x "$D/clusterd" ] && ! pidin -p clusterd 2>/dev/null | grep -q clusterd; then
    ( trap "" HUP; exec "$D/clusterd" "$D/cl_render" capture=h264 xres=1920 yres=639 mode=native ) </dev/null >/dev/null 2>&1 &
fi
