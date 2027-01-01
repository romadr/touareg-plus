"""Local build from a checked P2869 resource directory."""
from io import BytesIO
import base64
from datetime import date
from collections import Counter
from hashlib import sha256
import json
import os
from pathlib import Path
import re
import struct
import subprocess
from tempfile import TemporaryDirectory
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED
import zlib

if not __debug__:
    raise SystemExit('Run without -O so release checks are enabled')

ROOT = Path(__file__).resolve().parents[1]
KIT = ROOT / 'kit'
INPUT = Path(os.environ.get('TP_INPUT',ROOT/'private/p2869')).resolve()
OUT = ROOT / 'build/touareg-plus'
JAR = OUT / 'VWClusterNav_v6.jar'


def sha(data):
    return sha256(data).hexdigest()


def verify_inputs():
    for line in (KIT / 'p2869.sha256').read_text().splitlines():
        digest, name = line.split('  ')
        if sha((INPUT / name).read_bytes()) != digest:
            raise ValueError('Changed P2869 input: ' + name)


def archive(path, items):
    with ZipFile(path, 'w') as z:
        for name, data in sorted(items.items()):
            assert not name.startswith('/') and '..' not in name and '\\' not in name
            z.writestr(ZipInfo(name, (2026, 12, 14, 0, 0, 0)), data, compress_type=ZIP_DEFLATED)
    with ZipFile(path) as z:
        assert z.testzip() is None and z.namelist() == sorted(items)
        assert all(z.read(n) == data for n, data in items.items())


def quiet_legacy(items,work):
    # The input JAR is pinned in p2869.sha256. Remove obsolete telemetry from
    # the integration layer before compiling the application against it.
    for name in ('DriveLog','Y53Probe','Y53Kombi'):
        del items['vwcn/'+name+'.class']
    paths={}
    for name,raw in items.items():
        if not (name.startswith('vwcn/') and name.endswith('.class')):
            continue
        if name[5:-6] in ('Bridge','Dash','Y5Country','Y5Wifi','Y5Trace','NoRGCarPlay') or any(
                n in raw for n in (b'vwcn/Y53Probe',b'vwcn/DriveLog',b'vwcn/Y5Trace')):
            path=work/Path(name).name
            path.write_bytes(raw)
            paths[name]=path
    exports=['--add-exports=java.base/jdk.internal.org.objectweb.asm'+suffix+'=ALL-UNNAMED'
             for suffix in ('','.tree')]
    subprocess.run(['java',*exports,ROOT/'tools/Quiet.java',*paths.values()],check=True)
    for name,path in paths.items():
        items[name]=path.read_bytes()

def compile_app(work):
    src = ROOT / 'src'
    sources = sorted(p for tree in ('shared', 'app') for p in (src / tree).rglob('*.java'))
    # Patch the existing watcher, so all display changes stay serialized on
    # the original C11 worker. Never run an overlay on the radar thread.
    with ZipFile(INPUT/'C11.zip') as package:
        watch=package.read('QUELLEN/C11/java/src/vwcn/RebindWatch.java').decode().replace('\r\n','\n')
    for old,new in [
        ('Thread.sleep(100L);','Thread.sleep(Rebind.hold==null?1000L:100L);'),
        ('updatePrimaryDisplay(primaryDisplayService(now),NATIVE_MAP_LEASE,now);',
         'ClusterPower.prepare(now);\n                        updatePrimaryDisplay(primaryDisplayService(now),NATIVE_MAP_LEASE,now);\n                        ClusterPower.tick(now,nativeMapSelected);\n                        CarPlayAudio.tick(now);'),
        ('if (selected) {','if (selected && ClusterPower.connected()) {'),
        ('String sequence=request.equals', 'request=ClusterPower.filter(request,file,now);\n                        String sequence=request.equals'),
        ('return active!=null && active.length==1 && active[0]==58;',
         'return active!=null && matches(active,tracked);'),
        # C11 has already cleared pending and advanced lastAssert. Keep a blocked
        # mismatch until a matching response, a handoff or the next allowed poll.
        ('try { trackedService.showDisplayables',
         'if (!ClusterPower.mayRepeat(now)) { pending=eventDue; return; }\n        try { trackedService.showDisplayables'),
        ('Rebind.rebind(sequence)', 'Rebind.rebind(ClusterPower.sequence(sequence))'),
        ('Rebind.applied=request;', 'ClusterPower.applied(sequence); Rebind.applied=request;'),
        ('updatePrimaryDisplay(null,NATIVE_MAP_LEASE,System.currentTimeMillis());',
         'CarPlayAudio.close(); ClusterPower.close(); updatePrimaryDisplay(null,NATIVE_MAP_LEASE,System.currentTimeMillis());'),
        ('if (name.equals("showDisplayablesResult") && args!=null && args.length==4',
         'if (name.equals("showDisplayablesResult") && args!=null && args.length==4 && args[0] instanceof Integer && args[2] instanceof Integer)\n'
         '                    ClusterPower.reply(((Integer)args[0]).intValue(),args[1] instanceof int[]?(int[])args[1]:null,((Integer)args[2]).intValue(),now);\n'
         '                if (name.equals("showDisplayablesResult") && args!=null && args.length==4'),
        ('result(((Integer)args[0]).intValue(),(int[])args[1],now);',
         'ClusterPower.result(((Integer)args[0]).intValue(),(int[])args[1]); result(((Integer)args[0]).intValue(),(int[])args[1],now);')]:
        assert watch.count(old)==1,old
        watch=watch.replace(old,new)
    watcher=work/'RebindWatch.java'
    watcher.write_text(watch)
    sources.append(watcher)
    classes = work / 'classes'
    # Start with the 27 original entries. Import only our legacy integration
    # delta from the pinned platform, then compile all current application code.
    from video import BASE
    with ZipFile(INPUT/'C11.zip') as package, ZipFile(BytesIO(package.read(BASE+JAR.name))) as z:
        upstream = {n:z.read(n) for n in z.namelist()}
    with ZipFile(INPUT/'platform.jar') as z:
        delta = {n:z.read(n) for n in z.namelist() if n not in upstream or z.read(n)!=upstream[n]}
    # Use only integration classes and the menu icon from the legacy JAR.
    # Never put lab classes or HUD pictures on the compilation classpath.
    delta = {n: data for n,data in delta.items()
             if n == 'dozor/touareg-plus.png' or n.startswith('vwcn/') and n.endswith('.class')}
    assert delta.keys() & upstream.keys() == {'vwcn/Activator.class','vwcn/Bridge.class'}
    platform = work/'platform.jar'
    items = {**upstream, **delta}
    for name in ('vwcn/Log.class','vwcn/RebindWatch.class','vwcn/RebindWatch$Events.class'):
        del items[name]
    del items['vwcn/Y5Country.class']
    del items['vwcn/Y5Wifi.class']
    grid=(KIT/'country.grid').read_bytes()
    assert sha(grid)=='93eea6c4952c75a97a30be5ba39f5503fcc785ee7285c8b1835e940493a300f3'
    items['vwcn/country.grid']=grid
    quiet_legacy(items,work)
    archive(platform, items)
    # Compile the extra P2869 API declarations outside the application tree.
    headers = work/'headers'
    compiler = ['java', '-jar', INPUT / 'ecj.jar', '-source', '1.4', '-target', '1.4',
                '-nowarn', '-encoding', 'UTF-8', '-classpath']
    subprocess.run([*compiler, INPUT/'headers.jar', '-d', headers,
                    *sorted((KIT/'headers').rglob('*.java'))], check=True)
    cp = os.pathsep.join(map(str, [platform, headers, INPUT / 'headers.jar']))
    subprocess.run([*compiler, cp, '-d', classes, *sources], check=True)
    for path in classes.rglob('*.class'):
        name = path.relative_to(classes).as_posix()
        data = path.read_bytes()
        assert name.startswith(('dozor/', 'vwcn/')) and name not in items, name
        assert data[6:8] == b'\0\x30' and b'java/lang/StringBuilder' not in data
        items[name] = data
    # Static HUD tiles live inside the helper. Keep attribution with the payload.
    items['vwcn/hud/NAVBOX.txt']=(KIT/'NAVBOX.txt').read_bytes()
    items['vwcn/hud/HUD-SIGNS.txt']=(KIT/'HUD-SIGNS.txt').read_bytes()
    from hud_screen import check as check_hud, BINARY, PIN
    helper=BINARY.read_bytes()
    assert sha(helper)==PIN
    check_hud(helper)
    items['vwcn/hud/qnx-arm']=helper
    candidate = work / JAR.name
    assert not any(b'setTrafficSign' in data for name,data in items.items() if name.endswith('.class'))
    archive(candidate, items)
    digest = sha(candidate.read_bytes())
    assert 'dozor/DataUpdate.class' in items and 'dozor/Diagnostics.class' in items
    print('PASS Touareg+ v1 built from sources, verified JAR', digest)
    return candidate


def compact_profile(config, height, top, lift=0):
    """Project into the visible window. Archived migration profiles keep their original centres."""
    assert height % 16 == 0 and height > 639+16 and (top==0 or 35 <= top <= height-639)
    # All VA centres rise together. VA0 is pinned to y=0, so shorten it
    # symmetrically about the desired centre. Preserve every horizontal bound.
    shift=265-top+lift
    lines=[]
    for line in config.splitlines():
        if line.startswith('area='):
            x,y,w,h=map(int,line[5:].split(','))
            if y==0 and h==960:
                h-=2*shift
            else:
                y-=shift
            assert 0 <= y and h >= 32 and y+h <= height
            line=f'area={x},{y},{w},{h}'
        elif line=='tall=960':line=f'tall={height}'
        elif line=='croptop=230':line='croptop=0\ntop_anchor=1' if top==0 else f'croptop={top-35}'
        lines.append(line)
    assert sum(line.startswith('area=') for line in lines)==32
    return '\n'.join(lines)+'\n'



VERSION='1.0.26'
NUMBER=10026
INSTALL='TouaregPlus-'+VERSION+'.zip'
UPGRADE='TouaregPlus-Update-'+VERSION+'.zip'
UPDATE_PREFIX='TouaregPlusUpdate/'
RECOVERY='TouaregPlus-Recovery.zip'
PREFIX='Mods/TouaregPlus/'
CARD=KIT/'card'
CLUSTER='/mnt/app/eso/bin/apps/cluster/'
SKIN='/mnt/app/eso/hmi/lsd/Resources/skin1/'
TARGETS={
    'dio_cluster.so':(CLUSTER+'dio_cluster.so',755),
    'cl_probe.so':(CLUSTER+'cl_probe.so',755),
    'cl_render':(CLUSTER+'cl_render',755),
    'clusterd':(CLUSTER+'clusterd',755),
    'cl.conf':(CLUSTER+'cl.conf',644),
    'dash.conf':(CLUSTER+'dash.conf',644),
    'VWClusterNav_v6.jar':('/mnt/app/eso/hmi/lsd/jars/VWClusterNav_v6.jar',644),
    'si':('/mnt/system/etc/eso/production/smartphone_integrator.json',644),
    'bp':('/mnt/app/eso/hmi/lsd/config/bundles.properties',644),
    'view':(SKIN+'viewhandler.zip',644),
    'info':(SKIN+'info.txt',644),
    'persist.sh':('/mnt/ota/modkit/Mods/TouaregPlus/Persist/install.sh',755),
}

def trailer(blob):
    return struct.pack('<II',zlib.crc32(blob),len(blob)).hex()

def database(folder):
    meta=(folder/'ru-tpr1.manifest').read_bytes()
    fmt,tag,name,count,size,digest,ilen,ihash=meta.decode('ascii').split()
    assert fmt=='TPR1' and re.fullmatch(r'tp-\d{12}-\d{8}-r[45]\.tpr',name)
    assert tag=='ru-'+name[3:15]+name[24:27] and name[3:11]==name[16:24]
    data=(folder/name).read_bytes()
    idx=(folder/(name+'.idx')).read_bytes()
    assert len(data)==int(size)<=16777216 and len(idx)==int(ilen)
    assert (sha(data),sha(idx))==(digest,ihash)
    magic,stamp,day,total,step,crc=struct.unpack_from('>4s5I',data)
    assert magic==b'TPR1' and stamp==day==int(name[3:11])
    assert total==int(count) and step==32 and len(data)==24+step*total
    for p in range(24,len(data),step):
        if data[p+16:p+18]==b'RL':
            assert data[p+29:p+31]==b'R1' and data[p+31]<64, 'Rebuild the seed with junction controls'
    assert zlib.crc32(data[24:],zlib.crc32(data[:20]))==crc
    assert idx[:24]==data[:24] and zlib.crc32(idx[:-4])==struct.unpack('>I',idx[-4:])[0]
    assert len(idx)==32+9*((len(data)-24+4095)//4096)
    for i,offset in enumerate(range(24,len(data),4096)):
        page=data[offset:offset+4096]
        last,checksum,flags=struct.unpack_from('>iIB',idx,28+9*i)
        assert last==struct.unpack_from('>i',page,len(page)-step+4)[0]
        assert zlib.crc32(page)==checksum and flags==0
    return {name:data,name+'.idx':idx},meta

def github_roots():
    # Only public USERTrust ECC/RSA and ISRG Root X1. Never ship a builder's
    # private trust store or machine-specific certificate additions.
    roots=('4ff460d54b9c86dabfbcfc5712e0400d2bed3fbc4d4fbdaa86e06adcd2a9ad7a',
           'e793c9b02fd8aa13e21c31228accb08119643b749c898964b1746d46c3d4cbd2',
           '96bcec06264976f37460779acf28c5a7cfe8a3c0aae11a8ffcee05c0bddf08c6')
    bundle=Path(os.environ.get('TP_CA','/etc/ssl/cert.pem')).read_bytes()
    found={}
    for pem in re.findall(b'-----BEGIN CERTIFICATE-----(.*?)-----END CERTIFICATE-----',bundle,re.S):
        der=base64.b64decode(pem)
        digest=sha(der)
        if digest in roots:
            data=base64.b64encode(der)
            found[digest]=b'-----BEGIN CERTIFICATE-----\n'+b''.join(
                data[i:i+64]+b'\n' for i in range(0,len(data),64))+b'-----END CERTIFICATE-----\n'
    if len(found)!=len(roots):
        raise ValueError('Set TP_CA to a PEM bundle with USERTrust ECC, USERTrust RSA and ISRG Root X1')
    return b''.join(found[key] for key in roots)

def assets():
    with ZipFile(INPUT/'runtime-v6.zip') as z:
        data={n:z.read(n) for n in z.namelist() if n=='settings.csv' or n.startswith('pcm-v6/')}
    seed=data['settings.csv'].split(b',')
    assert len(seed)==13 and seed[7]==b'1'
    seed[7]=b'0'  # Approach beeper default for installations without a saved profile.
    data['settings.csv']=b','.join(seed)
    assert len([n for n in data if n.endswith('.pcm')])==284
    from tones import NOTES, accent
    for name in NOTES:
        data['pcm-v6/'+name+'.pcm']=data.pop('pcm-v6/bright-'+name+'.pcm')
        data['pcm-v6/accent-'+name+'.pcm']=accent(name)
    for key in ('cam_stop','bright-cam_stop'):
        data.pop('pcm-v6/'+key+'.pcm')
    bank=Path(os.environ.get('TP_JUNCTION',ROOT/'private/junction-v1.zip')).read_bytes()
    assert sha(bank)=='45dbe3b648b3b09a618104e70a35ca977a23d6da2517c060d3570466a1d04c03'
    with ZipFile(BytesIO(bank)) as z:
        for voice in ('','danil_rus/'):
            del data['pcm-v6/'+voice+'cam-type-3.pcm']
            for mask in (1,3,5,6,7):
                for suffix in ('.pcm','-brief.pcm'):
                    name=voice+'cam-type-'+str(800+mask)+suffix
                    data['pcm-v6/'+name]=z.read(name)
    data['nav-v3.tpv']=(INPUT/'nav-v3.tpv').read_bytes()
    data['tp-fetch']=(OUT/'tp-fetch').read_bytes()
    data['github-ca.pem']=github_roots()
    maps,manifest=database(Path(os.environ.get('TP_DATA',ROOT/'private/data')))
    data.update(maps)
    alternate_manifest=None
    if os.environ.get('TP_HUD_DATA'):
        from alt_maps import read_bundle
        alternate,alternate_manifest=read_bundle(Path(os.environ['TP_HUD_DATA']))
        data.update(alternate)
        data['ALT-MAP.READY']=b'1\n'
    data['READY']=(sha(manifest)+'\n').encode()
    return {'data/'+n:raw for n,raw in data.items()},manifest,alternate_manifest

def script(name,number,inventory='none',installed=False):
    targets='\n'.join('%s %s %d'%(key,path,mode) for key,(path,mode) in TARGETS.items())
    body=(CARD/name).read_text()
    if name=='update.sh':
        assert body.count('@UPDATE_ENTRY@')==body.count('@ENTRY_SCREEN@')==1
        entry=(KIT/('upgrade.sh' if installed else 'guard.sh')).read_text()
        if installed:
            entry=entry.replace('@BOOT_COMMON@',(CARD/'common.sh').read_text())
        body=body.replace('@UPDATE_ENTRY@',entry).replace('@ENTRY_SCREEN@','' if installed else 'display modkit')
    body=body.replace('@TARGETS@',targets).replace('@VERSION_NUMBER@',str(number)).replace('@INVENTORY@',inventory)
    if name=='recover.sh' or installed:
        with ZipFile(INPUT/'C11.zip') as z:
            for marker,file in (('@WRAPPER@','servicemgrmibhigh.sh'),('@PERSIST@','modkit_persist.sh')):
                member,=[n for n in z.namelist() if n.startswith('Data/') and n.endswith('/'+file)]
                body=body.replace(marker,trailer(z.read(member)))
    assert not re.search('@[A-Z_]+@',body)
    subprocess.run(['/bin/ksh','-n'],input=body.encode(),check=True)
    return body.encode()

def add_records(items):
    items['SHA256SUMS']=''.join(sha(items[n])+'  '+n+'\n' for n in sorted(items) if not n.endswith('/')).encode()

def quiet_carplay(awk):
    """Disable C11's unbounded navigation packet log, including on upgrade."""
    # Keep C11's parser and LD_PRELOAD merge. Only change the CarPlay envs
    # array, dropping old log flags before appending a single explicit zero.
    for old,new in (
        (br'  if(index(env[i],"\"DIO_CLUSTER_LOG=")==1)haslog=1'+b'\n', b''),
        (b'} else tg_append(env[i])', br'} else if(index(env[i],"\"DIO_CLUSTER_LOG=")!=1)tg_append(env[i])'),
        (br'if(!haslog)tg_append("\"DIO_CLUSTER_LOG=1\"")', br'tg_append("\"DIO_CLUSTER_LOG=0\"")'),
    ):
        assert awk.count(old)==1,old
        awk=awk.replace(old,new)
    return awk

def card_guide(section):
    """Keep the SD card's plain-text instructions in sync with the README."""
    text = (ROOT / 'README.md').read_text(encoding='utf-8')
    start, end = '<!-- sd:' + section + ' -->', '<!-- /sd:' + section + ' -->'
    if text.count(start) != 1 or text.count(end) != 1:
        raise ValueError('Missing or duplicated SD instructions: ' + section)
    guide, closing, _ = text.split(start)[1].partition(end)
    if not closing or not guide.strip() or '<!--' in guide:
        raise ValueError('Invalid SD instructions: ' + section)
    if section=='upgrade':
        guide=(ROOT/'docs/DRIVE.md').read_text(encoding='utf-8').strip()+'\n\n'+guide.strip()
    guide = re.sub(r'^#+ ', '', guide.strip(), flags=re.MULTILINE)
    return (guide.replace('**', '').replace('`', '') + '\n').encode('utf-8')


def package(folder,number=NUMBER):
    from video import BASE,PROGRAMS,check
    jar=compile_app(folder)
    JAR.write_bytes(jar.read_bytes())
    subprocess.run(['java','-Djava.awt.headless=true',KIT/'InstallNotice.java',folder],check=True)
    screens={p.name:p.read_bytes() for p in folder.glob('*.jpg')}
    assert len(screens)==13 and all(b'\xff\xc0\x00\x11\x08\x03\xfc\x07\x80' in v for v in screens.values())
    shared={'common.sh':script('common.sh',number),'bit.awk':(CARD/'bit.awk').read_bytes()}
    def select(*names):
        return {key+'.jpg':screens[key+'.jpg'] for key in names}
    with ZipFile(INPUT/'C11.zip') as z:
        main={n:z.read(n) for n in z.namelist() if n.startswith(('Data/','Meta/')) or n=='WMPInfoESOPub.txt'}
        credits={'Credits/C11/'+n:z.read(n) for n in z.namelist() if n.startswith('LICENSES/') or n=='LICENSE' or re.fullmatch('QUELLEN/C[0-9]+/QUELLEN_HINWEISE.txt',n)}
        parts={n:z.read(BASE+n) for n in ('carplay.awk','bundles.awk','vhpatch','dash.conf')}
        parts['carplay.awk']=quiet_carplay(parts['carplay.awk'])
        for n in PROGRAMS:
            parts[n]=(OUT/n).read_bytes()
            check(z.read(BASE+n),parts[n])
    for n in ('CREDITS.txt','NAVBOX.txt','HUD-SIGNS.txt','LICENSE_CIS'):
        credits['Credits/'+n]=(KIT/n).read_bytes()
    credits['Credits/CREDITS.txt']+=b'\nCountry grid made with Natural Earth, 1:10m map units and disputed areas. https://www.naturalearthdata.com/\n'
    credits['Credits/MH2p_CarPlay_LICENSE.md'] = (KIT / 'MH2p_CarPlay_LICENSE.txt').read_bytes()
    data,meta,alternate_meta=assets()
    parts.update(data)
    parts.update(shared)
    parts.update(select('modkit','package','prepare','carplay','verify','apply','same'))
    parts['persist.sh']=script('persist.sh',number)
    for name in ('carplay.patch','carplay-skin4.patch','carplay-skin2.patch'):
        parts[name]=(CARD/name).read_bytes()
    parts['tp-carplay-view']=(OUT/'tp-carplay-view').read_bytes()
    parts[JAR.name]=jar.read_bytes()
    parts['cl.conf']=compact_profile((INPUT/'va18.bin').read_text(),704,0).encode()
    assert b'tall=704' in parts['cl.conf'] and b'top_anchor=1' in parts['cl.conf']
    assert all(re.fullmatch(r'[A-Za-z0-9_./-]+',n) for n in parts)
    parts['uninstall.sh']=b'#!/bin/ksh\necho "Use TouaregPlus-Recovery.zip"\nexit 1\n'
    post=dict(shared,**{'install.sh':script('post.sh',number),'uninstall.sh':parts['uninstall.sh']})
    post.update(select('wireless','notice','error'))
    def populate(files,installed):
        prefix=UPDATE_PREFIX if installed else PREFIX
        payload=parts.copy()
        finish=post.copy()
        if installed:
            del payload['modkit.jpg']
            finish['wireless.jpg']=screens['checkwireless.jpg']
        checked=dict(payload)
        checked.update({'../Next/'+name:raw for name,raw in finish.items()})
        inventory=''.join(trailer(checked[n])+' '+n+'\n' for n in sorted(checked)).encode()
        files.update({prefix+'Update/'+name:data for name,data in payload.items()})
        files.update({prefix+'Next/'+name:data for name,data in finish.items()})
        files[prefix+'Update/inventory']=inventory
        files['failsafe.sh' if installed else prefix+'Update/install.sh']=script(
            'update.sh',number,trailer(inventory),installed)
        files['TouaregPlus.card']=(str(number)+'\n').encode()
        files['Credits/ru-tpr1.manifest']=meta
        if alternate_meta is not None:files['Credits/ALT-MAPS.txt']=alternate_meta
        files.update(credits)
        files['START.txt']=card_guide('upgrade' if installed else 'install')
    upgrade={}
    populate(main,False)
    populate(upgrade,True)
    recovery={'Recovery/VERSION':f'Recovery {VERSION} / TP1 / P2869\n'.encode(),'failsafe.sh':script('recover.sh',number),'Recovery/TP1':b'1\n','START.txt':card_guide('recovery')}
    recovery.update({'Recovery/'+k:v for k,v in shared.items()})
    recovery.update({'Recovery/'+k:v for k,v in select('restored','error','recovery').items()})
    recovery.update(credits)
    for path,files in ((UPGRADE,upgrade),(INSTALL,main),(RECOVERY,recovery)):
        add_records(files)
        archive(OUT/path,files)
        print('PASS',path,len(files),'entries',sha((OUT/path).read_bytes()))
    (OUT/'SHA256SUMS').write_text(''.join(sha((OUT/n).read_bytes())+'  '+n+'\n' for n in (UPGRADE,INSTALL,RECOVERY)))

if __name__=='__main__':
    verify_inputs()
    OUT.mkdir(exist_ok=True,parents=True)
    with TemporaryDirectory(dir=OUT) as work:
        package(Path(work))
