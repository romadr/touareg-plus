"""Check the shipping delta and exercise the real Screen blit geometry on the host."""
from pathlib import Path
import struct, re, subprocess, sys
from tempfile import TemporaryDirectory
root=Path(__file__).resolve().parents[1]
sys.path.insert(0,str(root/'tools'))
from geometry import FIELDS
def main_display():
    card=root/'kit/card'
    header,*changes=(card/'carplay.patch').read_text().splitlines()
    assert header=='entry Cm_0409.jxe 18870 67ab65b2 55adae9c'
    delta={int(n):(int(a,16),int(b,16)) for n,a,b in (r.split() for r in changes)}
    assert len(delta)==len(changes)==14
    for pos,fmt,old,new in FIELDS:
        before=struct.pack('<'+fmt,old)
        after=bytes(delta.get(pos+i,(x,x))[1] for i,x in enumerate(before))
        assert struct.unpack('<'+fmt,after)[0]==new
    h,x,y,w=[r[-1] for r in FIELDS]
    assert (w,h)==(1664,752) and w%16==h%16==0
    assert (1680-w,760-h)==(2*x,2*y)==(16,8)
    text=(card/'update.sh').read_text()
    assert 'info_file=$STATE/info' in text and 'view_file=$STATE/view' in text
    assert 'info_file=$INFO' in text and 'view_file=$VH' in text
    assert 'test_view "$info_file" 1664 752' in text and 'view check "$view_file"' in text
    assert 'test_view "$INFO" 1664 752' in text and 'view check "$VH"' in text
    assert 'width=1152/Layout.Carplay.Canvas_Dimension.width=1664/' in text
    assert 'height=592/Layout.Carplay.Canvas_Dimension.height=752/' in text
    print('PASS CarPlay delta, 1664x752, origin (8,4), 16-pixel alignment')
def cluster(folder):
    from video import sources
    sources(folder)
    text=(folder/'classic/cluster.c').read_text()
    script=(root/'kit/card/persist.sh').read_text()
    assert 'xres=1920 yres=639 mode=native' in script and 'CL_ZOOM=0' in script
    assert not re.search(r'(zoom[XY]|pan[XY])=',script)
    for k in ('zoomX','zoomY'):
        assert f'g_h264_args.{k} = get_arg_f(argc, argv, "{k}", 1.0f)' in text
    for flag in ('0x05','0x28'):
        assert f'screen_set_window_property_iv(g_dec.post_win, {flag}, win_size)' in text
    assert 'height = g_h264_args.yres;' in text and 'int win_size[2] = { width, height };' in text
    assert 'tp_copy(dst_buf, didx, blit_attribs)' in text
    assert 'screen_blit(g_dec.scr_ctx, dst, g_dec.decode_bufs[idx], attrs)' in text
    a=text.index('    int sx = 0, sy = 0, sw = g_dec.width')
    b=text.index('    int blit_attribs[]',a)
    block=text[b:text.index('SCREEN_BLIT_END',b)]
    for label,prefix in [('SOURCE','s'),('DESTINATION','d')]:
        for field in ('X','Y','WIDTH','HEIGHT'):
            assert re.search(r'SCREEN_BLIT_'+label+'_'+field+r',\s*'+prefix+field[0].lower()+',',block)
    src=folder/'geometry.c'
    src.write_text('''
#include <assert.h>
#include <string.h>
struct {int width,height;} g_dec={1920,704};
struct {int xres,yres;const char *mode;float zoomX,zoomY,panX,panY;} g_h264_args={1920,639,"native",1,1,0,0};
int g_post_h=639,g_crop_top;
void crop_tick(int h,int d){assert(h==704 && d==639);}
int check(void){
'''+text[a:b]+'''
    return sx==0 && sy==g_crop_top && dx==0 && dy==0 &&
        sw==1920 && sh==639 && dw==sw && dh==sh && sy+sh<=704;
}
int main(void){
    for(int y=0;y<=65;++y){g_crop_top=y;assert(check());}
    g_h264_args.zoomX=1.1f;assert(!check());
    return 0;
}
''')
    subprocess.run(['cc','-std=c99',src,'-o',folder/'check'],check=True)
    subprocess.run([folder/'check'],check=True)
    print('PASS C11 1920x704 to 1920x639, all 66 crop offsets, unit scale, negative control, QNX window and buffer')
    first_frame(folder, text)

def first_frame(folder, renderer):
    marker = '/tmp/tp_map_first_frame'
    controller=(folder/'controller/clusterd.c').read_text()
    assert f'read_file("{marker}", rb, sizeof rb) > 0 && tp_ready(rb, child)' in controller
    assert controller.index(f'unlink("{marker}");') < controller.index('child = fork();')
    assert 'cl_render_ready' not in renderer and renderer.count(marker) == 1
    start = renderer.index('static void cl_mark_first_frame(')
    post = renderer.index('static void cl_post_buf(', start)
    code = renderer[start:renderer.index('\n}', post)+2].replace(marker, 'marker/first_frame')
    src = folder/'first_frame.c'
    src.write_text(r'''
#include <assert.h>
#include <errno.h>
#include <fcntl.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>
#include "startup.h"

typedef int screen_buffer_t;
static struct { int post_win, width, height, scr_ctx; } g_dec = {1, 1920, 639, 1};
static struct { int post_fail; } tp;
static int g_post_w, g_post_h, g_post_err_cnt, g_last_posted_pidx;
static int post_rc, flush_rc;
static screen_buffer_t g_last_posted_buf;
static uint64_t g_last_post_ms, g_last_real_post_ms;
static uint64_t now_us(void) { return 1000000; }
static void tp_success(uint64_t now, int real) { assert(now == 1000 && (real == 0 || real == 1)); }
static void rdbg_printf(const char *fmt, int rc, int error, int pidx) {
    assert(fmt && rc == -1 && error == errno && pidx == 0);
}
static int screen_post_window(int win, int dst, int n, int *rect, int flags) {
    assert(win == 1 && dst == 1 && n == 1 && rect[2] == 1920 && flags == 0);
    return post_rc;
}
static int screen_flush_context(int ctx, int flags) {
    assert(ctx == 1 && flags == 0);
    return flush_rc;
}
''' + code + r'''

int main(void) {
    const char *path = "marker/first_frame";
    cl_post_buf(1, 0, 1);
    assert(access(path, F_OK) == -1 && mkdir("marker", 0700) == 0);
    cl_post_buf(1, 0, 0);
    assert(access(path, F_OK) == -1);
    post_rc = -1;
    cl_post_buf(1, 0, 1);
    assert(tp.post_fail == 1 && access(path, F_OK) == -1);
    post_rc = 0;
    flush_rc = -1;
    cl_post_buf(1, 0, 1);
    assert(access(path, F_OK) == -1);
    assert(tp_startup(0, 0, 1999) == TP_WAIT);
    assert(tp_startup(0, 0, 2000) == TP_IDR);
    assert(tp_startup(0, 1, 7999) == TP_WAIT);
    assert(tp_startup(0, 1, 8000) == TP_RESTART);

    flush_rc = 0;
    cl_post_buf(1, 0, 1);
    char pid[32] = {0};
    int fd = open(path, O_RDONLY);
    assert(fd >= 0 && read(fd, pid, sizeof pid - 1) > 0 && close(fd) == 0);
    assert(!tp_ready(pid, getpid() + 1));
    assert(tp_startup(tp_ready(pid, getpid()), 1, 8000) == TP_SHOW);
    assert(unlink(path) == 0);
    cl_post_buf(1, 0, 1);
    assert(access(path, F_OK) == -1);
    return 0;
}
''')
    subprocess.run(['cc','-std=c99','-Wall','-Wextra','-Werror','-I',root/'src/video',
                    src,'-o',folder/'first_frame'],check=True)
    subprocess.run([folder/'first_frame'],cwd=folder,check=True)
    print('PASS first-frame signal after successful post and flush, marker retry, PID and startup deadlines')

def radar():
    with TemporaryDirectory() as work:
        binary=Path(work)/'radar'
        subprocess.run(['cc','-std=c99','-Wall','-Wextra','-Werror','-Wno-unused-function',
                        '-I',root/'src/video',root/'tests/cluster_radar.c','-o',binary],check=True)
        subprocess.run([binary],cwd=work,check=True)

if __name__=='__main__':
    main_display()
    radar()
    if '--release' in sys.argv:
        with TemporaryDirectory() as folder:cluster(Path(folder))
