"""Build the live HUD executable with the Classic cross toolchain."""
import os, subprocess
from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import ZipFile
from release import ROOT, INPUT, sha
from video import LOCAL, VIDEO, elf

OUT = ROOT/'build/hud-qnx'
BINARY = OUT/'hud_screen.arm'
PIN = '5291f3cc36605da3fe9b9f8ede447e1a1dd410b74da89f3d878011492686911f'

def check(data,libs=None):
    deps,imports,_ = elf(data)
    assert set(deps)=={'libscreen.so.1','libc.so.3'} and data[16:18]==b'\x02\0'
    assert {'screen_create_window','screen_post_window','screen_destroy_window','select','alarm'}<=imports
    assert not {'screen_read_display','screen_manage_window','screen_read_window','dlopen','open','socket','system','execve'} & imports
    if libs:
        available = set.union(*(elf((libs/name).read_bytes())[2] for name in deps))
        assert imports<=available, sorted(imports-available)
        print('PASS HUD P2869 runtime exports for all',len(imports),'imports')

def build(folder):
    sdk = Path(os.environ.get('QNX_TARGET',LOCAL/'sdp/target/qnx6')).resolve()
    prefix = os.environ.get('ARM_PREFIX',str(LOCAL/'arm-none-eabi-binutils/2.47/bin/arm-none-eabi-'))
    lib=sdk/'armle-v7/lib'
    flags=('-target armv7a-none-eabi -mcpu=cortex-a15 -marm -mstrict-align -mfloat-abi=softfp '
           '-mfpu=neon -fPIC -O2 -g0 -fno-stack-protector -fno-builtin -D__QNX__ -D__QNXNTO__ '
           '-D__ARM__ -D__LITTLEENDIAN__ -nostdinc -fno-unwind-tables -fno-asynchronous-unwind-tables').split()
    env=dict(os.environ)
    if Path('/opt/homebrew/opt/zstd/lib').exists():env.setdefault('DYLD_LIBRARY_PATH','/opt/homebrew/opt/zstd/lib')
    def run(*cmd):subprocess.run(cmd,cwd=folder,check=True,env=env)
    with ZipFile(INPUT/'C11.zip') as z:
        (folder/'screen-import.c').write_bytes(z.read('QUELLEN/C8/renderer/build/screen-import.c'))
    for source,target in [(VIDEO/'hud/hud_screen.c','hud.o'),('screen-import.c','screen.o')]:
        run('clang',*flags,'-I',VIDEO,'-isystem',sdk/'usr/include','-c',source,'-o',target)
    run(prefix+'ld','--hash-style=both','-shared','-soname','libscreen.so.1','-o','libscreen.so.1','screen.o')
    run(prefix+'ld','--hash-style=both','--no-undefined','-z','noexecstack',
        '--dynamic-linker=/usr/lib/ldqnx.so.2',lib/'crt1.o',lib/'crti.o',lib/'crtbegin.o',
        'hud.o','libscreen.so.1',lib/'libc.so.3',lib/'crtend.o',lib/'crtn.o','-o','hud_screen')
    data=(folder/'hud_screen').read_bytes()
    check(data,LOCAL/'system' if (LOCAL/'system').exists() else None)
    print('HUD Screen ARM',len(data),sha(data))
    return data

if __name__=='__main__':
    OUT.mkdir(parents=True,exist_ok=True)
    with TemporaryDirectory(dir=OUT) as tmp:
        binary=build(Path(tmp))
        assert sha(binary)==PIN, 'HUD binary differs from the release'
        BINARY.write_bytes(binary)
