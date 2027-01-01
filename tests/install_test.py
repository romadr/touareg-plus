"""Model P2869 paths on a temporary filesystem. No mounted disks, devices or real pc."""
from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import ZipFile
from shutil import which,rmtree
import json,os,subprocess,re,sys

sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'tools'))
from release import OUT, INSTALL, RECOVERY, PREFIX, NUMBER, trailer

def write(path,data):
    path.parent.mkdir(parents=True,exist_ok=True)
    path.write_bytes(data if isinstance(data,bytes) else data.encode())

def fixture(root,upgrade_only=False):
    card=root/'fs/sda0'
    rec=root/'fs/sdb0'
    for archive,folder in [(INSTALL,card),(RECOVERY,rec)]:
        with ZipFile(OUT/archive) as z:
            assert z.testzip() is None
            for n in z.namelist():
                if n.startswith((PREFIX,'Recovery/')) or n in ('failsafe.sh','TouaregPlus.card'):
                    assert '..' not in n and not n.startswith('/')
                    z.extract(n,folder)
    update=card/PREFIX/'Update'
    post=card/PREFIX/'Next'
    # Keep the original file inventory check. Use a host fixture in place of
    # the ARM ZIP helper. test_display.py checks the real byte changes separately.
    write(update/'vhpatch','''#!/bin/sh
case "$1:$(cat "$2"):${3##*/}" in
 apply:original:carplay.patch|apply:reference:carplay-skin4.patch) echo patched > "$4";;
 *) exit 2;;
esac
''')
    write(update/'tp-carplay-view','''#!/bin/sh
if [ "$1" = check ]; then
    case "$(cat "$2")" in
        original) echo stock;;
        patched) echo patched;;
        foreign|reference) echo unknown;;
        *) exit 2;;
    esac
else
    [ "$(cat "$1")" = foreign ] && [ "$(cat "$2")" = patched ] && echo patched > "$3"
fi
''')
    for folder in (update,post,rec/'Recovery'):
        p=folder/'common.sh'
        body=p.read_text()
        body=body.replace('/mnt/',str(root)+'/mnt/').replace('/fs/',str(root)+'/fs/')
        body=body.replace('/dev/nvsku/',str(root)+'/dev/nvsku/').replace('/tmp/dash.state',str(root)+'/dash.state')
        body+='\nmount() { return 0; }\nsync() { :; }\nsleep() { echo "SLEEP $1"; }\n'
        body+='rmdir() { return 127; }\n'  # Unavailable on P2869.
        body+='''
mv() {
    if [ -f "$STATE/interrupt" ]; then
        case "$1" in "$STATE/previous-data/pcm-v6/"*) return 1;; esac
    fi
    /bin/mv "$@"
}
'''
        body+='\nHD='+which('od')+'\nGZ='+which('gzip')+'\nAWK='+which('awk')+'\n'
        assert 'STATE='+str(root)+'/mnt/' in body and 'HOME_TP='+str(root)+'/mnt/' in body
        p.write_text(body)
    for exe in [update/'install.sh',rec/'failsafe.sh',post/'install.sh']:
        exe.write_text(exe.read_text().replace('/mnt/',str(root)+'/mnt/'))
        assert '/mnt/' not in exe.read_text().replace(str(root)+'/mnt/', '')
    script=post/'install.sh'
    script.write_text(script.read_text().replace('/fs/',str(root)+'/fs/'))
    inventory=update/'inventory'
    def rebuild_inventory():
        old=trailer(inventory.read_bytes())
        inventory.write_text(''.join(trailer((update/n).read_bytes())+' '+n+'\n'
            for n in [line.split()[1] for line in inventory.read_text().splitlines()]))
        p=update/'install.sh'
        p.write_text(p.read_text().replace(old,trailer(inventory.read_bytes())))
    rebuild_inventory()
    stock={
        'mnt/app/eso/bin/servicemgrmibhigh':'\x7fELFfixture',
        'mnt/app/eso/hmi/lsd/Resources/skin1/viewhandler.zip':'original',
        'mnt/app/eso/hmi/lsd/Resources/skin1/info.txt':'Layout.Carplay.Canvas_Dimension.width=1152\nLayout.Carplay.Canvas_Dimension.height=592\nLayout.AndroidAuto.Canvas_Dimension.width=1104\n',
        'mnt/system/etc/eso/production/smartphone_integrator.json':
            '{"carplay":{"envs":["LD_PRELOAD=/custom.so","KEEP=yes"]},"androidauto":{"envs":["DIO_CLUSTER_LOG=1"]}}',
        'mnt/app/eso/hmi/lsd/config/bundles.properties':'Bundle.Name.0 = Original\n',
        'dev/nvsku/serial_num':'test-only',
    }
    for n,v in stock.items():write(root/n,v)
    (root/'mnt/ota').mkdir(parents=True)
    original={'600':bytearray(25),'22AD':bytearray(30)}
    original['600'][19]=64   # USB 1 on, USB 2 off
    original['22AD'][8]=1    # wired CarPlay
    original['22AD'][17]=32
    for n,data in original.items():write(root/n,bytes(data))
    pc=root/'mnt/app/armle/usr/bin/pc'
    write(pc,'#!'+sys.executable+'\n'+'''from pathlib import Path
import sys
root=Path(__file__).resolve().parents[5]
args=sys.argv[1:]
if args[0]=="b:46924065:401":
 print(" "*60+"MH2p_ER_VWG36_P2869");sys.exit()
name=args[0].split(":")[2][2:]
p=root/name
data=bytearray(p.read_bytes())
if len(args)==2:
 i,b=map(int,args[0].split(":")[3].split("."))
 (root/"pc-write").touch()
 with (root/"writes").open("a") as out: print(args[0].split("0x")[-1],args[1],file=out)
 if (root/"fail-pc").exists() and i==23 and args[1]=="1":sys.exit(1)
 if args[1]=="1":data[i]|=1<<b
 else:data[i]&=255^(1<<b)
 if (root/"reset-earlier").exists() and i==23 and args[1]=="1":data[8]&=254
 p.write_bytes(data)
else:
 for off in range(0,len(data),16):
  print("%08X:  %-47s  abc"%(off,data[off:off+16].hex(" ")))
''')
    pc.chmod(0o755)
    state=root/'mnt/ota/touareg-plus'
    home=root/'mnt/ota/modkit/touareg_dozor/v1'
    staged=root/'mnt/persist_new'
    boot=root/'mnt/ota/modkit/Mods/TouaregPlus/Post'
    service=root/'mnt/app/eso/bin/servicemgrmibhigh'
    service0=Path(str(service)+'0')
    persist=root/'mnt/ota/modkit/modkit_persist.sh'
    si=root/'mnt/system/etc/eso/production/smartphone_integrator.json'
    with ZipFile(OUT/INSTALL) as z:
        carrier={name:z.read(next(n for n in z.namelist() if n.startswith('Data/') and n.endswith('/'+name)))
                 for name in ('servicemgrmibhigh.sh','modkit_persist.sh')}
    def run(folder,want,success=True,train='MH2p_ER_VWG36_P2869'):
        if folder==update:
            for name,data in carrier.items():write(staged/name,data)
        if folder==post:
            assert boot.is_dir() and not boot.is_symlink()
            folder=boot
        exe=folder/('failsafe.sh' if folder==rec else 'install.sh')
        env=dict(PATH='/usr/bin:/bin:/usr/sbin:/sbin',RELEASE_VERSION=train,MOD_PATH=str(folder),MEDIA_PATH=str(card))
        r=subprocess.run([which('ksh'),exe],cwd=root,env=env,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,timeout=180)
        if folder==boot:rmtree(boot)
        assert (r.returncode==0)==success and want in r.stdout.decode(),(want,r.returncode,r.stdout[-1800:])
        if folder==update:
            published=want=='WAITING_FOR_POST'
            assert (staged/'servicemgrmibhigh.sh').is_file()==published
            if published:
                for src in post.iterdir():assert (boot/src.name).read_bytes()==src.read_bytes()
                # The carrier backs up the stock ELF only on the first install.
                if service.read_bytes().startswith(b'\x7fELF'):write(service0,service.read_bytes())
                write(service,(staged/'servicemgrmibhigh.sh').read_bytes())
                write(persist,(staged/'modkit_persist.sh').read_bytes())
        if not success:
            assert b'stage=' in r.stdout and b'SLEEP 10' in r.stdout
            assert (post/'error.jpg').read_bytes()==(rec/'Recovery/error.jpg').read_bytes()
        print('PASS',want,flush=True)
    if upgrade_only:
        from upgrade import check_upgrade
        run(update,'WAITING_FOR_POST')
        run(post,'INSTALLED')
        check_upgrade(root,card,rec,service,service0,persist,state,pc,boot)
        return
    run(update,'WRONG_TRAIN',False,'Other')
    bad=update/'cl.conf'
    saved=bad.read_bytes()
    bad.write_bytes(saved+b'1')
    run(update,'MEDIA_DAMAGED',False)
    from carrier import check_failures
    check_failures(root,card,staged,boot)
    bad.write_bytes(saved)
    write(persist,carrier['modkit_persist.sh'])
    run(update,'UNKNOWN_INSTALLATION',False)
    write(service0,service.read_bytes())
    run(update,'UNKNOWN_INSTALLATION',False)
    persist.unlink()
    run(update,'UNKNOWN_INSTALLATION',False)
    service0.unlink()
    assert not boot.exists() and not state.exists()
    old=root/'mnt/app/eso/hmi/lsd/jars/VWClusterNav_v6.jar'
    write(old,b'unowned experimental build')
    run(update,'UNKNOWN_INSTALLATION',False)
    assert old.read_bytes()==b'unowned experimental build' and not state.exists() and not boot.exists()
    old.unlink()
    stray=['.DS_Store','pcm-v6/._READY','tp-209912312359-20991231-r4.tpr','settings.csv.a']
    for name in stray:write(update/'data'/name,'unlisted')
    # An interrupted first snapshot is disposable only before live changes.
    write(state/'owner.new','TP1 '+b'test-only'.hex())
    write(state/'initial-stage'/'list','unfinished')
    run(update,'WAITING_FOR_POST')
    assert not (state/'initial-stage').exists()
    assert (home/'tp-fetch').is_file() and (home/'github-ca.pem').is_file()
    assert not any((home/name).exists() for name in stray)
    # Recovery before the first 5F write must ignore a torn backup pair.
    write(state/'pending','5f '+str(NUMBER))
    write(state/'initial'/'5f','unfinished')
    run(rec,'RESTORED shared=0')
    assert not boot.exists() and not (root/'pc-write').exists()
    (rec/'TouaregPlus-restored').unlink()
    # A power loss between mkdir and the first owner stamp leaves an empty
    # directory. Unknown contents, even hidden or dangling, must be preserved.
    state.mkdir()
    for name in ('foreign','.hidden','..hidden'):
        marker=state/name
        marker.symlink_to('missing')
        run(update,'OTHER_UNIT',False)
        assert marker.is_symlink() and not (state/'owner').exists()
        marker.unlink()
    run(update,'WAITING_FOR_POST')
    info='mnt/app/eso/hmi/lsd/Resources/skin1/info.txt'
    write(root/info,stock[info])
    run(post,'ROLLED_BACK VERIFY_LIVE',False)
    assert not (root/'pc-write').exists() and not home.exists()
    run(update,'WAITING_FOR_POST')
    (root/'reset-earlier').touch()
    run(post,'ROLLED_BACK WRITE_5F',False)
    for n,v in original.items():assert (root/n).read_bytes()==v
    (root/'reset-earlier').unlink()
    run(update,'WAITING_FOR_POST')
    assert 'width=1664' in (root/'mnt/app/eso/hmi/lsd/Resources/skin1/info.txt').read_text()
    assert 'height=752' in (root/'mnt/app/eso/hmi/lsd/Resources/skin1/info.txt').read_text()
    assert 'width=1104' in (root/'mnt/app/eso/hmi/lsd/Resources/skin1/info.txt').read_text()
    run(update,'RECOVERY_REQUIRED',False)
    (root/'fail-pc').touch()
    run(post,'ROLLED_BACK WRITE_5F',False)
    for n,v in original.items():assert (root/n).read_bytes()==v
    assert not home.exists()
    (root/'fail-pc').unlink()
    write(root/'writes','')
    run(update,'WAITING_FOR_POST')
    run(post,'INSTALLED')
    assert (root/'writes').read_text().splitlines()==['600:24.3 1','22AD:8.2 1','22AD:23.3 1']
    assert (root/'600').read_bytes()[19]==64 and (root/'22AD').read_bytes()[8]==5
    assert 'scope wireless' in (state/'initial/5f').read_text()
    assert 'CARPLAY_CHECKED=1664x752@8,4 WIRELESS_5F=VERIFIED' in (card/'TouaregPlus-status.txt').read_text()
    assert 'APPLE_DIO_WIRELESS_BEFORE=0' in (card/'TouaregPlus-status.txt').read_text().split()
    assert (home/'CarPlay.checked').read_text().strip()=='TP1 Cm_0409 55adae9c 1664x752 8,4'
    assert (root/'22AD').read_bytes()[23]&8
    assert (root/'600').read_bytes()[24]&8
    assert not (state/'pending').exists()
    quiet=si.read_bytes()
    config=json.loads(quiet)
    assert config['androidauto']['envs']==['DIO_CLUSTER_LOG=1']
    cluster='/mnt/app/eso/bin/apps/cluster/'
    assert config['carplay']['envs']==['LD_PRELOAD=/custom.so:'+cluster+'dio_cluster.so:'+cluster+'cl_probe.so',
                                       'KEEP=yes','DIO_CLUSTER_LOG=0']
    run(update,'ALREADY_INSTALLED')
    index=next(home.glob('*.tpr.idx'))
    saved=index.read_bytes()
    index.unlink()
    run(update,'CURRENT_CHANGED',False)
    write(index,saved)
    wireless=(root/'22AD').read_bytes()
    write(root/'22AD',bytes(original['22AD']))
    run(update,'CURRENT_CHANGED',False)
    write(root/'22AD',wireless)
    live=root/'mnt/app/eso/bin/apps/cluster/cl.conf'
    original_live=live.read_bytes()
    write(live,'broken')
    run(update,'CURRENT_CHANGED',False)
    write(live,original_live)
    write(state/'installed',str(NUMBER+2))
    run(update,'NEWER_INSTALLED',False)
    # Model the previous release number on the unit, keeping the shipping
    # scripts and SD marker in sync for Post. Also exercise older TP1 lists.
    write(state/'installed','10000')
    # A legacy original includes all seven bits, with no scope marker.
    initial=state/'initial/5f'
    write(initial,initial.read_text().replace('scope wireless\n',''))
    write(state/'initial/5f.crc',trailer(initial.read_bytes()))
    usb=bytearray((root/'600').read_bytes())
    usb[19]=192
    write(root/'600',bytes(usb))
    (state/'initial/service-mode').unlink()
    current=state/('live.'+str(NUMBER))
    legacy=state/'live.10000'
    # Older installs enabled raw navigation packet dumps in the CarPlay env.
    si.write_bytes(quiet.replace(b'DIO_CLUSTER_LOG=0',b'DIO_CLUSTER_LOG=1'))
    records=''.join(line for line in current.read_text().splitlines(True) if str(home)+'/' not in line)
    legacy.write_text(records.replace(trailer(quiet)+' '+str(si),trailer(si.read_bytes())+' '+str(si)))
    write(Path(str(legacy)+'.crc'),trailer(legacy.read_bytes()))
    current.unlink()
    Path(str(current)+'.crc').unlink()
    before={n.name:n.read_bytes() for n in (state/'initial').iterdir()}
    pref=root/'mnt/ota/app/touareg-radar/diagnostics.on'
    write(pref,'on')
    assets=[home/'nav-v3.tpv',next((home/'pcm-v6').glob('*.pcm')),
            next((home/'pcm-v6/danil_rus').glob('*.pcm'))]
    keep={p:p.stat().st_ino for p in assets}
    # Stop in the middle of moving reusable files, then after publication.
    write(state/'interrupt','test')
    run(update,'ROLLED_BACK MOVE_ASSETS',False)
    (state/'interrupt').unlink()
    assert all(p.stat().st_ino==ino for p,ino in keep.items())
    assert (state/'installed').read_text()=='10000'
    run(update,'WAITING_FOR_POST')
    write(home/'READY','bad')
    run(post,'ROLLED_BACK VERIFY_LIVE',False)
    assert all(p.stat().st_ino==ino for p,ino in keep.items())
    assert (state/'installed').read_text()=='10000'
    assert b'DIO_CLUSTER_LOG=1' in si.read_bytes()
    for p in (root/info,(root/info).with_name('viewhandler.zip'),live):
        keep[p]=p.stat().st_ino
    write(root/'writes','')
    run(update,'WAITING_FOR_POST')
    run(post,'INSTALLED')
    assert (root/'writes').read_text()==''
    assert all(p.stat().st_ino==ino for p,ino in keep.items())
    assert (card/'TouaregPlus-status.txt').read_text().startswith('INSTALLED '+str(NUMBER)+' ')
    # The original snapshot has a zero. This upgrade started with the bit on.
    assert 'APPLE_DIO_WIRELESS_BEFORE=1' in (card/'TouaregPlus-status.txt').read_text().split()
    assert si.read_bytes()==quiet
    assert pref.read_text()=='on'
    assert not (state/'previous-data').exists() and not (state/'previous').exists()
    assert not legacy.exists() and not Path(str(legacy)+'.crc').exists()
    assert before=={n.name:n.read_bytes() for n in (state/'initial').iterdir()}
    unit=root/'dev/nvsku/serial_num'
    write(unit,'different')
    run(rec,'NO_VALID_BACKUP',False)
    write(unit,'test-only')
    write(state/'initial/view','corrupt')
    run(rec,'NO_VALID_BACKUP',False)
    write(state/'initial/view',before['view'])
    (state/'initial/service.crc').unlink()
    run(rec,'BACKUP_SERVICE_INVALID',False)
    write(state/'initial/service.crc',before['service.crc'])
    (state/'initial/5f.crc').unlink()
    run(rec,'NO_VALID_5F_BACKUP',False)
    write(state/'initial/5f.crc',before['5f.crc'])
    (rec/'TouaregPlus-restored.new').mkdir()
    run(rec,'CHECK_CARD',False)
    assert home.exists() and service0.exists() and persist.exists() and not (state/'pending').exists()
    (rec/'TouaregPlus-restored.new').rmdir()
    write(state/'pending','5f '+str(NUMBER))
    run(update,'RECOVERY_REQUIRED 5f',False)
    # Fail the final service switch, then retry from the parked TP1 tree.
    conflict=Path(str(service)+'.tp-tmp')
    conflict.mkdir()
    run(rec,'RESTORE_SERVICE',False)
    assert service0.exists() and persist.exists() and not (rec/'TouaregPlus-restored').exists()
    conflict.rmdir()
    run(rec,'RESTORED shared=0')
    assert not service0.exists() and not persist.exists()
    for n,v in original.items():assert (root/n).read_bytes()==v
    for n,v in stock.items():assert (root/n).read_text()==v,n
    assert not home.exists() and not state.exists()
    # Profile with all factory prerequisites and just wireless CarPlay off.
    ready={k:bytearray(v) for k,v in original.items()}
    ready['600'][19]=192
    ready['600'][24]=8
    ready['22AD'][8]=5
    for n,v in ready.items():write(root/n,bytes(v))
    write(root/'writes','')
    run(update,'WAITING_FOR_POST')
    run(post,'INSTALLED')
    assert (root/'writes').read_text()=='22AD:23.3 1\n'
    assert 'APPLE_DIO_WIRELESS_BEFORE=0' in (card/'TouaregPlus-status.txt').read_text().split()
    # USB coding outside TP scope can legitimately change after install.
    ready['600'][19]=64
    write(root/'600',bytes(ready['600']))
    run(update,'ALREADY_INSTALLED')
    # A toolkit shared by another local module must not be deleted.
    write(root/'mnt/ota/modkit/Mods/Other/Persist/install.sh','other')
    write(persist,'kept')
    (rec/'TouaregPlus-restored').unlink()
    run(rec,'RESTORED shared=1')
    assert persist.read_text()=='kept'
    assert (root/'writes').read_text()=='22AD:23.3 1\n22AD:23.3 0\n'
    for n,v in ready.items():assert (root/n).read_bytes()==v
    # A complete, independently installed ModKit keeps its own launchers.
    wrapper=carrier['servicemgrmibhigh.sh']+b'\n# shared\n'
    shared=carrier['modkit_persist.sh']+b'\n# shared\n'
    write(service,wrapper)
    write(persist,shared)
    run(update,'WAITING_FOR_POST')
    run(post,'INSTALLED')
    assert service.read_bytes()==wrapper and persist.read_bytes()==shared
    (rec/'TouaregPlus-restored').unlink()
    run(rec,'RESTORED shared=1')
    assert service.read_bytes()==wrapper and persist.read_bytes()==shared and service0.is_file()
    skin_zip=(root/info).with_name('viewhandler.zip')
    for width,height in ((1673,760),(1600,741)):
        legacy_info=(stock[info]
            .replace('Carplay.Canvas_Dimension.width=1152',f'Carplay.Canvas_Dimension.width={width}')
            .replace('Carplay.Canvas_Dimension.height=592',f'Carplay.Canvas_Dimension.height={height}')
            .replace('AndroidAuto.Canvas_Dimension.width=1104','AndroidAuto.Canvas_Dimension.width=1673'))
        write(skin_zip,'foreign')
        write(skin_zip.parent.parent/'skin4'/skin_zip.name,'reference')
        write(root/info,legacy_info)
        run(update,'WAITING_FOR_POST')
        run(post,'INSTALLED')
        assert skin_zip.read_text()=='patched\n'
        expected=(legacy_info
            .replace(f'Carplay.Canvas_Dimension.width={width}','Carplay.Canvas_Dimension.width=1664')
            .replace(f'Carplay.Canvas_Dimension.height={height}','Carplay.Canvas_Dimension.height=752'))
        assert (root/info).read_text()==expected
        (rec/'TouaregPlus-restored').unlink()
        run(rec,'RESTORED shared=1')
        assert skin_zip.read_text()=='foreign' and (root/info).read_text()==legacy_info
    print('PASS fresh, failure, original P2869 pair, update, one recovery and reinstall')

if __name__=='__main__':
    with TemporaryDirectory() as tmp:fixture(Path(tmp))
    with TemporaryDirectory() as tmp:fixture(Path(tmp),upgrade_only=True)
