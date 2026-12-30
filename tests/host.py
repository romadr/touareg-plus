"""Public JVM test build, without VW binaries or a car."""
from pathlib import Path
import subprocess,sys
ROOT=Path(__file__).resolve().parents[1]
src=ROOT/'src'
out=ROOT/'build/host'
out.mkdir(parents=True,exist_ok=True)
subprocess.run(['cc','-std=c99','-Wall','-Wextra','-Werror',ROOT/'tests/fetch_test.c','-lcurl','-o',out/'fetch_test'],check=True)
subprocess.run([out/'fetch_test'],check=True)
units='CameraDB CameraApp DataUpdate MapSha256 SdUpdate Github Store Diagnostics DisplayCheck Settings AlertLimits Detector Gps LiveFeed RoadApproach Trajectory MotionFields Approach Cadence RadarHistory'.split()
files=[src/'app/dozor'/(t+'.java') for t in units]+sorted((src/'shared/dozor').glob('*.java'))
subprocess.run(['javac','-encoding','UTF-8','-d',out,ROOT/'tests/Host.java',*files],check=True)
import os,hashlib,struct,zlib,tempfile
def fixture(folder,stamp,enabled=1):
    folder.mkdir()
    day=int(stamp[:8])
    name=f'tp-{stamp}-{day}-r4.tpr'
    row=struct.pack('>iiii2sHHHBBBBB3x',1,52000000,50000000,0,b'SC',0,250,0,60,0,18,1,0)
    head=struct.pack('>4sIIII',b'TPR1',day,day,1,32)
    raw=head+struct.pack('>I',zlib.crc32(head+row))+row
    idx=raw[:24]+struct.pack('>IiIB',1,52000000,zlib.crc32(row),0)
    idx+=struct.pack('>I',zlib.crc32(idx))
    (folder/name).write_bytes(raw)
    (folder/(name+'.idx')).write_bytes(idx)
    def info(buf):return f'{len(buf)} {hashlib.sha256(buf).hexdigest()}'
    (folder/'ru-tpr1.manifest').write_text(f'TPR1 ru-{stamp}-r4 {name} 1 {info(raw)} {info(idx)}\n')
    (folder/'settings.csv').write_text(f'{enabled},1,0,1,0,0,70,0,0,0,255,1,0')
    (folder/'hud-selected-69').touch()
real='--release' in sys.argv
jar=ROOT/'build/touareg-plus/VWClusterNav_v6.jar'
cp=os.pathsep.join(map(str,[jar,out])) if real else str(out)
subprocess.run(['javac','-cp',cp,'-encoding','UTF-8','-d',out,ROOT/'tests/ReleaseTest.java',ROOT/'tests/PagedTest.java',ROOT/'tests/DiagRegression.java',ROOT/'tests/SdTest.java',ROOT/'tests/MapSha256Test.java'],check=True)
subprocess.run(['javac','-cp',cp,'-encoding','UTF-8','-d',out,ROOT/'tests/RoadFixture.java',ROOT/'tests/AdaptiveTest.java'],check=True)
with tempfile.TemporaryDirectory() as tmp:
    subprocess.run(['java','-Xmx8m','-ea','-cp',cp,'dozor.AdaptiveTest'],cwd=tmp,check=True)
with tempfile.TemporaryDirectory() as tmp:
    p=Path(tmp)
    fixture(p/'old','202612011000')
    fixture(p/'new','202612021000')
    fixture(p/'off','202612011000',0)
    subprocess.run(['java','-ea','-cp',cp,'dozor.ReleaseTest',p],check=True)
    subprocess.run(['java','-ea','-cp',cp,'dozor.DiagRegression',p],check=True)
small=['java','-ea','-XX:+UseSerialGC','-Xmx8m']
if real:
    data=Path(os.environ['TP_DATA'])
    _,_,name,count,*_= (data/'ru-tpr1.manifest').read_text().split()
    with tempfile.TemporaryDirectory() as folder:subprocess.run([*small,'-Ddbcount='+count,'-cp',cp,'dozor.PagedTest',data/name,folder],check=True)

# A dedicated installation keeps SD and network regression cases independent.
from zipfile import ZipFile, ZIP_DEFLATED
with tempfile.TemporaryDirectory() as tmp:
    root=Path(tmp)
    fixture(root/'base','202612011000')
    fixture(root/'fresh','202612021000')
    for test in ('older','good','corrupt','truncated','missing','extra','bad-path','too-big'):
        folder=root/('base' if test=='older' else 'fresh')
        path=root/(test+'.zip')
        name,=[p.name for p in folder.glob('*.tpr')]
        with ZipFile(path,'w',compression=ZIP_DEFLATED) as z:
            for n in ('ru-tpr1.manifest',name,name+'.idx'):
                content=(folder/n).read_bytes()
                if test=='missing' and n.endswith('.idx'):continue
                if test=='corrupt' and n==name:content=b'0'*len(content)
                if test=='too-big' and n==name:content=b'0'*100000
                if test=='bad-path' and n==name:n='../bad.tpr'
                z.writestr(n,content)
            if test=='extra':z.writestr('extra.txt','')
        if test=='truncated':path.write_bytes(path.read_bytes()[:-8])
    subprocess.run([*small,'-cp',cp,'dozor.SdTest',root],check=True)
    fixture(root/'offline','202612011000')
    subprocess.run([*small,'-cp',cp,'dozor.MapSha256Test',root],check=True)
if real:
    # Host JVMs may round -Xmx up. Assert actual headroom with a live allocation.
    pressure=['java','-ea','-XX:+UseSerialGC','-Xms70m','-Xmx70m',
              '-XX:NewSize=768k','-XX:MaxNewSize=768k']
    for options in (small,pressure+['-DheadroomKiB=2048'],pressure+['-DheadroomKiB=1024']):
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp)
            fixture(root/'base','202612011000')
            subprocess.run([*options,'-cp',cp,'dozor.SdTest',root,data],check=True)
            release_name=(data/'ru-tpr1.manifest').read_text().split()[2]
            for n in (release_name,release_name+'.idx'):
                assert (root/'base/touareg-radar/maps'/n).read_bytes()==(data/n).read_bytes()
