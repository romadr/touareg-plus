"""Rebuild the Classic executables and receiver from C11 and the fork's patches."""
from pathlib import Path
import os, re, struct, subprocess, sys
from tempfile import TemporaryDirectory
from zipfile import ZipFile
from release import ROOT, INPUT, OUT, sha

VIDEO = ROOT/'src/video'
BASE = 'Mods/Touarego_Community_P2869/Update/'
PROGRAMS = ('cl_render', 'clusterd', 'cl_probe.so', 'dio_cluster.so')
LOCAL = ROOT/'build/fork'


def sources(out):
    with ZipFile(INPUT/'C11.zip') as z:
        for prefix, dest in [('QUELLEN/C8/renderer/src/', 'classic'),
                             ('QUELLEN/C11/controller/src/', 'controller')]:
            (out/dest).mkdir()
            for n in z.namelist():
                if n.startswith(prefix) and n.endswith(('.h','.c')):
                    (out/dest/Path(n).name).write_bytes(z.read(n))
        (out/'classic/cluster.c').write_bytes(z.read('QUELLEN/C11/native/src/classic/cluster.c'))
        for n in ('cl_probe.c','cl_chacha.h','aeabi_shim.h'):
            data = z.read('QUELLEN/C9/native/stream/cluster-probe/'+n)
            (out/n).write_bytes(data.replace(b'\r\n', b'\n'))
        for n in ('gles-import.c', 'screen-import.c'):
            (out/n).write_bytes(z.read('QUELLEN/C8/renderer/build/'+n))
    for patch in sorted(VIDEO.glob('*.patch')):
        subprocess.run(['patch', '-s', '-F0', '-p1', '-i', patch], cwd=out, check=True)


    renderer=out/'classic/cluster.c'
    renderer.write_text(playback_only(renderer.read_text()))


def playback_only(code):
    """Keep live CarPlay decoding and startup screens. Remove the upstream
    dump, mirror and file logger at build time, before cross-compilation."""
    def omit(begin,end,replacement=''):
        nonlocal code
        assert code.count(begin)==1,begin
        start=code.index(begin)
        code=code[:start]+replacement+code[code.index(end,start):]
    omit('/* -------- verbose=2:', '/* Forward declaration — h264 mode')
    omit('    /* Parse verbose= early', '    /* watchdog / daemon dispatch')
    omit('    int use_shmem = (strcmp(capture,', '/* Args populated by run_h264_mode',
         '    return 2;  /* unsupported source */\n}\n')
    omit('    /* Dump mode */', '    /* ---- Decode mode ---- */')
    code=code.replace('get_arg_s(argc, argv, "capture", "display")','get_arg_s(argc, argv, "capture", "h264")')
    code=code.replace('    int dump_mode = (argc > 1 && strcmp(argv[1], "dump") == 0);','')
    code=code.replace('dump_mode ? "dump" : "decode"', '"decode"')
    code=code.replace('static int g_rdbg = 1;', 'static int g_rdbg = 0;')
    code=code.replace('if (ch && g_dash_logged < 3)', 'if (g_verbose && ch && g_dash_logged < 3)')
    code=re.sub(r'^#define LOG\(\.\.\.\) do .*while\(0\)$', '#define LOG(...) ((void)0)',code,flags=re.M)
    assert 'dump_mode' not in code and 'screen_read_display(' not in code
    assert 'cluster_from_shm' not in code and 'cluster_daemon.log' not in code
    return code


def elf(data):
    """Use PT_DYNAMIC, including for QNX imagefs libraries with no section table."""
    assert data[:6] == b'\177ELF\1\1' and struct.unpack_from('<H', data, 18)[0] == 40
    ph = struct.unpack_from('<I', data, 28)[0]
    size, num = struct.unpack_from('<HH', data, 42)
    headers = [struct.unpack_from('<8I', data, ph+i*size) for i in range(num)]
    segments = [(h[2],h[1],h[4]) for h in headers if h[0]==1]
    def offset(addr):
        return next(start+addr-va for va,start,n in segments if va <= addr < va+n)
    dynamic = next(h for h in headers if h[0]==2)
    entries = list(struct.iter_unpack('<II',data[dynamic[1]:dynamic[1]+dynamic[4]]))
    tags = dict(entries)
    strings = offset(tags[5])
    def name(pos):
        i = strings+pos
        return data[i:data.index(b'\0',i)].decode()
    needed = [name(addr) for typ,addr in entries if typ==1]
    imports, exports = set(),set()
    count = (struct.unpack_from("<I",data,offset(tags[4])+4)[0] if 4 in tags else (tags[5]-tags[6])//tags[11])
    assert count > 0
    syms = offset(tags[6])
    for i in range(1,count):
        off,_,_,info,_,sh = struct.unpack_from('<IIIBBH',data,syms+i*tags[11])
        if info>>4 in (1,2) and sh: exports.add(name(off))
        if info>>4==1 and not sh: imports.add(name(off))
    return needed, imports, exports


def receiver_layout(data):
    """Check the C11 loading constraints separately from symbol compatibility."""
    ph=struct.unpack_from('<I',data,28)[0]
    size,num=struct.unpack_from('<HH',data,42)
    headers=[struct.unpack_from('<8I',data,ph+i*size) for i in range(num)]
    rx,rw=[h for h in headers if h[0]==1]
    assert rx[1:3]==(0,0) and rx[6]==5 and rw[6]==6
    assert rx[7]==rw[7]==4096 and (rx[4]+4095)//4096<=rw[2]//4096
    assert rw[2]%4096==rw[1]%4096
    dynamic=next(h for h in headers if h[0]==2)
    ro=next(h for h in headers if h[0]==0x6474e552)
    assert ro[2]<=dynamic[2] and (ro[2]+ro[5])%4096==0
    assert dynamic[2]+dynamic[4]<=ro[2]+ro[5]
    tags=dict(struct.iter_unpack('<II',data[dynamic[1]:dynamic[1]+dynamic[4]]))
    assert tags[17]+tags[18]==tags[23] and tags[23]+tags[2]<rx[4]
    assert tags[3]>=ro[2]+ro[5] and tags[3]+12+tags[2]//2<=rw[2]+rw[4]
    assert tags[27]==4 and rw[2]<=tags[25]<ro[2]+ro[5]
    assert next(h for h in headers if h[0]==0x6474e551)[6]==6


def check(original, data):
    assert b"/tmp/cl_status" not in data and b"/tmp/cl_center_status" not in data
    old, new = elf(original), elf(data)
    assert data[16:20] == original[16:20] and data[36:40] == original[36:40]
    if original[16:18] == b'\x03\x00':
        if b'dio_cluster.so\0' in original:
            assert b'dio_cluster.so\0' in data and b'snapshot_end\0' in data
            assert old[0]==new[0]==['libc.so.3'] and old[2]==new[2],(old[0],new[0],old[2]^new[2])
            assert new[1]-old[1] <= {'write'},new[1]-old[1]
            return
        receiver_layout(original)
        receiver_layout(data)
        assert old[0] == new[0] and new[1] <= old[1] and old[2] == new[2], (
            new[0], new[1]-old[1], new[2]^old[2])
        assert b'/tmp/cl_probe.log' not in data and b'cl_alt.so\0' in data
        assert data.count(b'&showSpeedLimit=no\0') == 4 and b'showSpeedLimit=yes' not in data
        assert not any(tag in data for tag in (b'g_gop', b'replay', b'GOP_MAX'))
        return
    assert old[0] == new[0] and new[1]-old[1] <= {'fstat'}, (old[0],new[0],new[1]-old[1])
    assert data[0x1014:0x102c] == original[0x1014:0x102c]  # original QNX stack note
    assert b'/usr/lib/ldqnx.so.2\0' in data and b'/tmp/tp_video.log' not in data


def rebuild(out):
    sources(out)
    sdk = Path(os.environ.get('QNX_TARGET', LOCAL/'sdp/target/qnx6')).resolve()
    prefix = os.environ.get('ARM_PREFIX', str(LOCAL/'arm-none-eabi-binutils/2.47/bin/arm-none-eabi-'))
    flags = ('-target armv7a-none-eabi -mcpu=cortex-a15 -marm -mstrict-align -mfloat-abi=softfp '
             '-mfpu=neon -fPIC -O2 -g0 -fno-stack-protector -fno-builtin -D__QNX__ -D__QNXNTO__ '
             '-D__ARM__ -D__LITTLEENDIAN__ -nostdinc -Wno-format -fno-unwind-tables '
             '-fno-asynchronous-unwind-tables').split() + ['-I',VIDEO,'-isystem',sdk/'usr/include']
    env = dict(os.environ)
    if sys.platform=='darwin' and Path('/opt/homebrew/opt/zstd/lib').exists():
        env.setdefault('DYLD_LIBRARY_PATH','/opt/homebrew/opt/zstd/lib')
    def run(*args):
        return subprocess.check_output(args,cwd=out,env=env)
    def compile(src, obj, *extra):
        run('clang',*flags,*extra,'-c',src+'.c','-o',obj+'.o')
    compile('controller/clusterd','clusterd','-fvisibility=hidden')
    compile('cl_probe','cl_probe','-mthumb','-fvisibility=hidden')
    compile('classic/cluster','cluster','-DUSE_SCREEN_BLIT','-DUSE_DASH','-include',
            'classic/glchar.h','-Wno-macro-redefined')
    for n in ('shim','recovery','recovery_qnx'):
        compile('classic/'+n,n)
    ld = prefix+'ld'
    for n,lib in [('screen','libscreen.so.1'),('gles','libGLESv2.so.2')]:
        compile(n+'-import',n)
        run(ld,'--hash-style=both','-shared','-soname',lib,'-o',lib,n+'.o')
    lib, usr = sdk/'armle-v7/lib', sdk/'armle-v7/usr/lib'
    common = ['--hash-style=both','--no-undefined','-z','noexecstack','--dynamic-linker=/usr/lib/ldqnx.so.2',
              lib/'crt1.o',lib/'crti.o',lib/'crtbegin.o']
    # The manual updater uses the firmware's HTTPS stack, outside the JVM.
    compile(str(ROOT/'src/net/fetch'),'fetch')
    run(ld,*common,'-rpath-link',str(lib)+':'+str(usr),'-rpath','/mnt/app/armle/usr/lib',
        'fetch.o',usr/'libcurl.so.2',lib/'libc.so.3',lib/'crtend.o',lib/'crtn.o','-o','tp-fetch')
    fetch=(out/'tp-fetch').read_bytes()
    assert set(elf(fetch)[0])=={'libcurl.so.2','libc.so.3'}
    (OUT/'tp-fetch').write_bytes(fetch)
    compile(str(VIDEO/'carplay_view'),'carplay_view')
    run(ld,*common,'carplay_view.o',lib/'libc.so.3',lib/'crtend.o',lib/'crtn.o','-o','tp-carplay-view')
    carplay_view=(out/'tp-carplay-view').read_bytes()
    assert set(elf(carplay_view)[0])=={'libc.so.3'}
    (OUT/'tp-carplay-view').write_bytes(carplay_view)
    extra = ['cluster.o','shim.o','recovery.o','recovery_qnx.o','libscreen.so.1',usr/'libEGL.so.1',
             usr/'libz.so.2','libGLESv2.so.2',lib/'libm.so.2']
    with ZipFile(INPUT/'C11.zip') as z:
        for n in PROGRAMS:
            if n=='dio_cluster.so':
                import guidance
                guidance.build(out,compile,run,ld,lib)
            elif n=='cl_probe.so':
                # Keep the same two LOAD mappings and contiguous REL tables as C11.
                zig = os.environ.get('TP_ZIG',ROOT/'build/tp11/linker/ziglang/zig')
                run(zig,'ld.lld','--hash-style=both','--no-undefined','-z','noexecstack',
                    '-T',VIDEO/'probe.ld','-z','relro','-z','max-page-size=4096','-shared','-soname','cl_alt.so','-o',n,
                    '--defsym=__data_start=ADDR(.data)','--defsym=__bss_start__=__bss_start',
                    '--defsym=__bss_end__=_end','--defsym=_bss_end__=_end','--defsym=__end__=_end',
                    'cl_probe.o',lib/'libsocket.so.3',lib/'libc.so.3')
            else:
                run(ld,*common,*(extra if n=='cl_render' else ['clusterd.o']),lib/'libc.so.3',
                    lib/'crtend.o',lib/'crtn.o','-o',n)
            report = run(prefix+'readelf','-WAhl',n).decode()
            assert 'Tag_CPU_unaligned_access: v6' not in report and ' RWE ' not in report
            if n=='cl_probe.so':
                assert 'GNU_RELRO' in report and 'GNU_STACK' in report
                assert 'Library soname: [cl_alt.so]' in run(prefix+'readelf','-d',n).decode()
            data = (out/n).read_bytes()
            check(z.read(BASE+n), data)
            print(n,len(data),sha(data))


def audit(folder):
    libs={p.name:elf(p.read_bytes())[2] for p in folder.iterdir() if p.is_file()}
    with ZipFile(INPUT/'C11.zip') as z:
        for n in (*PROGRAMS,'vhpatch','tp-carplay-view'):
            data = z.read(BASE+n) if n=='vhpatch' else (OUT/n).read_bytes()
            deps, imp,_=elf(data)
            missing = imp-set.union(*(libs[k] for k in deps))
            print(n,len(imp),'imports',deps,'unresolved',sorted(missing))
            assert not missing
    with TemporaryDirectory(dir=OUT) as tmp:
        sources(Path(tmp))
        source=(Path(tmp)/'classic/cluster.c').read_text()
        for handle,n in [('h1','libnvmedia.so'),('h2','libnvparser.so')]:
            names=set(re.findall(r'dlsym\('+handle+r', "([^"]+)"',source))
            assert names and names.issubset(libs[n]),names-libs[n]
            print(n,len(names),'runtime lookups resolved')
    for n in ['libscreen.so.1','libc.so.3']:
        functions = {'libnvparser.so':'video_parser_create video_parser_parse video_parser_set_attribute',
                     'libnvmedia.so':'NvMediaDeviceCreate NvMediaVideoDecoderCreateEx NvMediaVideoDecoderRender NvMediaVideoSurfaceWaitForCompletion NvxScreenCreateNvMediaVideoSurfaceSibling',
                     'libscreen.so.1':'screen_flush_blits','libc.so.3':'mallinfo fstat'}[n]
        for sym in functions.split():
            assert sym in libs[n], sym
    for n in sorted(libs):
        print(n,sha((folder/n).read_bytes()))


if __name__=='__main__':
    OUT.mkdir(exist_ok=True, parents=True)
    if sys.argv[1:]:
        audit(Path(sys.argv[1]))
    else:
        with TemporaryDirectory(dir=OUT) as tmp:
            dest=Path(tmp)
            rebuild(dest)
            for n in PROGRAMS:
                data=(dest/n).read_bytes()
                (OUT/n).write_bytes(data)
                assert not any(path in data for path in (b"/tmp/cl_render_dbg",b"/tmp/cl_car_dbg",b"/tmp/clusterd.log",b"/tmp/c11_yandex_diag.dozor",b".h264",b"screen_read_display",b"screen_read_window",b"cluster_daemon.log"))
