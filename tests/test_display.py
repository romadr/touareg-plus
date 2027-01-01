"""Check the shipping delta and exercise the real Screen blit geometry on the host."""
from pathlib import Path
import struct, re, subprocess, sys
from tempfile import TemporaryDirectory
from zipfile import ZipFile, ZIP_DEFLATED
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
    assert 'test_view "$info_file" 1664 752' in text and 'check_view "$view_file"' in text
    assert 'test_view "$INFO" 1664 752' in text and 'check_view "$VH"' in text
    assert 'native "$merger" "$VH" "$reference" "$view_file"' in text
    print('PASS CarPlay delta, 1664x752, origin (8,4), 16-pixel alignment')

def carplay_view(folder):
    source=root/'src/video/carplay_view.c'
    binary=folder/'check'
    subprocess.run(['cc','-std=c99','-Wall','-Wextra','-Werror',source,'-o',binary],check=True)
    foreign=folder/'foreign.zip'
    with ZipFile(foreign,'w',ZIP_DEFLATED) as z:
        z.writestr('Am.jxe',b'Android Auto')
        z.writestr('Cm_0409.jxe',b'unknown third-party resource')
    assert subprocess.check_output([binary,'check',foreign]).strip()==b'unknown'
    unknown=folder/'unknown.zip'
    with ZipFile(unknown,'w',ZIP_DEFLATED) as z:
        z.writestr('Am.jxe',b'missing CarPlay entry')
    output=folder/'output.zip'
    assert subprocess.run([binary,'check',unknown],capture_output=True).returncode!=0
    assert subprocess.run([binary,foreign,foreign,output],capture_output=True).returncode!=0
    assert not output.exists()
    print('PASS native ZIP catalogue check, unknown CarPlay and refusal of an unverified donor')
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

def radar():
    with TemporaryDirectory() as work:
        binary=Path(work)/'radar'
        subprocess.run(['cc','-std=c99','-Wall','-Wextra','-Werror','-Wno-unused-function',
                        '-I',root/'src/video',root/'tests/cluster_radar.c','-o',binary],check=True)
        subprocess.run([binary],cwd=work,check=True)

if __name__=='__main__':
    main_display()
    with TemporaryDirectory() as folder:carplay_view(Path(folder))
    radar()
    if '--release' in sys.argv:
        with TemporaryDirectory() as folder:cluster(Path(folder))
