"""Build the P2869 route-state publisher from the pinned C11 source."""
from pathlib import Path
import subprocess
from zipfile import ZipFile
from release import ROOT, INPUT
PATCH=ROOT/'src/guidance/snapshot.patch'
HOOK=Path('donor/src/mib2q-carplay-rgi/c_hook')
FRAME=HOOK/'framework'
ROUTE=HOOK/'routeguidance'

def sources(tree):
    prefix='QUELLEN/C9/wired/'
    with ZipFile(INPUT/'C11.zip') as z:
        for name in z.namelist():
            if name.startswith(prefix) and name.endswith(('.h','.c','.inc')):
                dest=tree/name[len(prefix):]
                dest.parent.mkdir(parents=True,exist_ok=True)
                dest.write_bytes(z.read(name))
    subprocess.run(['patch','-s','-F0','-p1','-i',PATCH],cwd=tree,check=True)

def build(out,compile,run,ld,lib):
    tree=out/'guidance'
    sources(tree)
    objs=[]
    for path in (Path('donor_cable'), ROUTE/'rgd_tlv', FRAME/'pps_writer', FRAME/'logging'):
        obj='rg_'+path.name
        compile(str(tree/path),obj,'-mthumb','-mfloat-abi=soft','-I',tree/FRAME,'-I',tree/ROUTE)
        objs.append(obj+'.o')
    run(ld,'--hash-style=both','-shared','-soname','dio_cluster.so','-z','noexecstack',
        '--no-undefined','-o','dio_cluster.so',*objs,lib/'libc.so.3')
