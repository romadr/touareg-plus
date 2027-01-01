"""Audit all three generated SD packages."""
from pathlib import Path
from io import BytesIO
from zipfile import ZipFile
from hashlib import sha256
import os,subprocess,sys,struct
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'tools'))
from release import ROOT,OUT,INSTALL,UPGRADE,UPDATE_PREFIX,RECOVERY,PREFIX,INPUT,JAR,sha,card_guide,github_roots,trailer
from video import PROGRAMS

media=('.h264','.264','.mp4','.hevc','.avi','.mov','.nv12','.yuv','.rgb','.rgba','.raw','.bmp','.log','.csv.bak')
# The host-side calibration data and Android comparisons are not build inputs.
lab_files=('.apk','.dex','.smali','.java','.py','.sqlite','.tsv')
error_hashes=set()
for name,guide in ((INSTALL,'install'),(UPGRADE,'upgrade'),(RECOVERY,'recovery')):
    with ZipFile(OUT/name) as z:
        names=set(z.namelist())
        assert len(names)==len(z.namelist()) and z.testzip() is None
        assert not any(n.lower().endswith(media+lab_files) or n.startswith(('Logs/','YandexDiag/','private/')) for n in names)
        contents={n:z.read(n) for n in names if not n.endswith('/')}
        assert contents['START.txt']==card_guide(guide)
        manifest=contents.pop('SHA256SUMS').decode().splitlines()
        assert {k:sha(v) for k,v in contents.items()}=={line[66:]:line[:64] for line in manifest}
        for path,raw in contents.items():
            assert b'/Users/' not in raw and b'/home/' not in raw[:64],path
        errors=[n for n in names if n.endswith('/error.jpg')]
        assert len(errors)==1
        error_hashes.add(sha(contents[errors[0]]))
        if name==RECOVERY:
            assert 'failsafe.sh' in names and 'Recovery/VERSION' in names
            assert not any(n.startswith(('Mods/','Meta/','Data/')) for n in names)
            assert all(not n.endswith(('.jar','.tpr','.idx','.so','.pcm')) for n in names)
        elif name==UPGRADE:
            assert {n.split('/')[0] for n in names}=={
                'failsafe.sh','TouaregPlus.card','Credits','SHA256SUMS','START.txt','TouaregPlusUpdate'}
            entry=contents['failsafe.sh']
            assert b'publish_post || rollback' in entry and b'MODKIT_VERSION' in entry
            assert not any(token in entry for token in (b'/mnt/persist_new',b'gem-reset',b'modkit_install.sh'))
            root=UPDATE_PREFIX+'Update/'
            inventory=contents[root+'inventory']
            assert trailer(inventory).encode() in entry
            expected={n[len(root):]:trailer(b) for n,b in contents.items() if n.startswith(root) and n!=root+'inventory'}
            expected.update({'../'+n[len(UPDATE_PREFIX):]:trailer(b) for n,b in contents.items() if n.startswith(UPDATE_PREFIX+'Next/')})
            assert expected=={p:h for h,p in (s.split() for s in inventory.decode().splitlines())}
            with ZipFile(OUT/INSTALL) as main:
                for n in main.namelist():
                    if not n.startswith(PREFIX):continue
                    suffix=n[len(PREFIX):]
                    if suffix in ('Update/install.sh','Update/inventory','Update/modkit.jpg','Next/wireless.jpg'):continue
                    assert contents[UPDATE_PREFIX+suffix]==main.read(n),suffix
        else:
            assert 'failsafe.sh' not in names
            with ZipFile(INPUT/'C11.zip') as upstream:
                carrier=lambda q:{n:q.read(n) for n in q.namelist() if n.startswith(('Data/','Meta/')) or n=='WMPInfoESOPub.txt'}
                assert carrier(z)==carrier(upstream)
            assert not any(n.startswith(PREFIX+'Post/') for n in names)
            root=PREFIX+'Update/'
            pcm=root+'data/pcm-v6/'
            with ZipFile(INPUT/'runtime-v6.zip') as bank:
                seed=bank.read('settings.csv').split(b',')
                packaged=contents[root+'data/settings.csv'].split(b',')
                assert packaged[7]==b'0' and packaged[:7]==seed[:7] and packaged[8:]==seed[8:]
                for tone in ('beep','double_beep','alert'):
                    original=bank.read('pcm-v6/bright-'+tone+'.pcm')
                    assert contents[pcm+tone+'.pcm']==original
                    accent=contents[pcm+'accent-'+tone+'.pcm']
                    samples=lambda b:struct.unpack('<%dh'%(len(b)//2),b)
                    power=lambda b:sum(x*x for x in samples(b))
                    assert len(accent)==len(original) and max(map(abs,samples(accent)))<26000
                    assert 2.15<power(accent)/power(original)<2.35
            for prefix in (pcm,pcm+'danil_rus/'):
                assert prefix+'cam-type-3.pcm' not in names
                for m in (1,3,5,6,7):
                    clip=prefix+'cam-type-80'+str(m)
                    assert 0<len(contents[clip+'-brief.pcm'])<len(contents[clip+'.pcm'])
            assert contents[root+'data/tp-fetch']==(OUT/'tp-fetch').read_bytes()
            assert contents[root+'data/github-ca.pem']==github_roots()
            assert b'publish_post || rollback' in contents[root+'install.sh']
            assert len([n for n in names if n.startswith(root) and n.endswith('.jpg')])==7
            for n in PROGRAMS:
                binary=contents[root+n]
                assert binary==(OUT/n).read_bytes()
                if n=='clusterd':
                    assert b'hold%s,33;rate10;st\0' in binary and b'unhold;33;vis1;rate10;st\0' in binary
                    assert b'hold58;rate10;st' not in binary
                for token in (b'.h264',b'.yuv',b'.mp4',b'.nv12',b'screen_read_window',b'screen_read_display',
                              b'cluster_from_shm',b'cluster_daemon.log',b'c11_yandex_diag',b'cl_probe.log',b'tp_map_top',b'/tmp/cl_center_status',b'/tmp/cl_status'):
                    assert token not in binary,(n,token)
            with ZipFile(BytesIO(contents[root+JAR.name])) as jar:
                assert 'dozor/DisplayCheck.class' in jar.namelist()
                assert {'dozor/Trajectory.class','dozor/RoadApproach.class'} <= set(jar.namelist())
                for member in jar.namelist():
                    assert not member.lower().endswith(lab_files),member
                    if member.endswith('.class'):
                        assert (member.startswith(('dozor/','vwcn/')) or
                                member=='de/vw/mib/bap/mqbab2/navsd/functions/MapScale.class'),member
                assert b'TouaregPlus-Data.zip' in jar.read('dozor/SdUpdate.class')
                assert b'tp-fetch' in jar.read('dozor/Github.class')
                assert 'dozor/MapSha256.class' in jar.namelist()
                assert 'dozor/Welcome.class' not in jar.namelist()
                with ZipFile(INPUT/'platform.jar') as platform:
                    assert jar.read('vwcn/CarNetWelcome.class')==platform.read('vwcn/CarNetWelcome.class')
                assert b'vwcn/CarNetWelcome' in jar.read('vwcn/Activator.class')
                for adapter,call in [('NoRGCarPlay',b'filterGuidance'),('CarPlayWindow',b'mapSession'),
                                     ('CarPlayWindow',b'ownsRoute'),('CarPlayWindow',b'lastGuidance'),
                                     ('Y5Trace',b'lastInfo'),
                                     ('Y5Country',b'WlanCadence'),('Y5Wifi',b'WlanCadence')]:
                    assert call in jar.read('vwcn/'+adapter+'.class'),adapter
                obsolete=(b'vwcn_noRG',b'vwcn_hud_sign',b'vwcn_hud_full')
                for token in obsolete:
                    assert token not in contents[root+'persist.sh']
                for member in jar.namelist():
                    raw=jar.read(member)
                    if member.endswith('.class'):
                        # The desktop JDK has timeout setters that P2869's J9 lacks.
                        for token in (b'setConnectTimeout',b'setReadTimeout'):
                            assert token not in raw,(member,token)
                        if member not in ('dozor/Diagnostics.class','dozor/SdUpdate.class'):
                            assert b'/fs/' not in raw,member
                        for token in obsolete+(b'c11_yandex_diag',b'vwcn_log_on',b'vwcn_off',b'DriveLog',b'Y53Probe',b'Y53Kombi'):
                            assert token not in raw,(member,token)
                    for token in (b'.h264',b'.mp4',b'.nv12',b'screen_read_display',b'screen_read_window',b'/Users/',b'tp_map_top'):
                        assert token not in raw,(member,token)
            for n in (root+'install.sh',PREFIX+'Next/install.sh'):
                assert b'TP1 Cm_0409 55adae9c 1664x752 8,4' in contents[n]
            data=contents['Credits/ru-tpr1.manifest'].decode().split()
            assert len(data)==8 and sha(contents[root+'data/'+data[2]])==data[5]
            assert sha(contents[root+'data/'+data[2]+'.idx'])==data[7]
        print('PASS',name,len(names),'entries, checksums, distribution boundaries and text-only diagnostics')
subprocess.run(['java','-Xverify:all','-cp',os.pathsep.join(map(str,[JAR,INPUT/'headers.jar'])),
                ROOT/'tests/VerifyLegacy.java','Bridge','Dash','Y5','Y5Country','Y5Trace','Y5Gfx','Y5Hud','RebindWatch'],check=True)
assert len(error_hashes)==1
print("PASS one common red screen, identical in all three archives")
