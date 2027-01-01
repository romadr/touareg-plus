"""Run a normal ModKit v2 startup with only the Update SD in the fixture."""
from pathlib import Path
from shutil import rmtree, which
from zipfile import ZipFile
import subprocess
from release import OUT, UPGRADE, UPDATE_PREFIX, PREFIX, NUMBER, trailer

def check_upgrade(root,card,rec,service,service0,persist,state,pc,boot):
    # Simulate the prior release with a different JAR and a valid TP1 list.
    jar=root/'mnt/app/eso/hmi/lsd/jars/VWClusterNav_v6.jar'
    desired=jar.read_bytes()
    jar.write_bytes(b'previous application')
    previous=str(NUMBER-1)
    live=state/('live.'+str(NUMBER))
    legacy=state/('live.'+previous)
    legacy.write_text(live.read_text().replace(trailer(desired)+' '+str(jar),
                                             trailer(jar.read_bytes())+' '+str(jar)))
    Path(str(legacy)+'.crc').write_text(trailer(legacy.read_bytes()))
    live.unlink()
    Path(str(live)+'.crc').unlink()
    (state/'installed').write_text(previous)
    for path in (service,service0):path.chmod(0o755)
    def protected():
        files=[service,service0,persist,root/'600',root/'22AD',root/'writes']
        files.extend(p for p in (state/'initial').rglob('*') if p.is_file())
        return {p:(p.read_bytes(),p.stat().st_ino,p.stat().st_mtime_ns) for p in files}
    before=protected()
    first=root/'first-card'
    card.rename(first)
    rec.rename(root/'recovery-card')
    def mapped(body):
        return body.replace('/mnt/',str(root)+'/mnt/').replace('/fs/',str(root)+'/fs/')
    with ZipFile(OUT/UPGRADE) as z:
        z.extractall(card)
    folder=card/UPDATE_PREFIX
    update=folder/'Update'
    entry=card/'failsafe.sh'
    common=(update/'common.sh').read_text()
    assert entry.read_text().count(common)==1
    body=mapped(entry.read_text().replace(common,'@FIXTURE@'))
    for name in ('Update/vhpatch','Update/tp-carplay-view','Update/common.sh','Next/common.sh','Next/install.sh'):
        (folder/name).write_bytes((first/PREFIX/name).read_bytes())
    body=body.replace('@FIXTURE@',(update/'common.sh').read_text())
    inventory=update/'inventory'
    old=trailer(inventory.read_bytes())
    inventory.write_text(''.join(trailer((update/n).read_bytes())+' '+n+'\n'
        for n in [line.split()[1] for line in inventory.read_text().splitlines()]))
    entry.write_text(body.replace(old,trailer(inventory.read_bytes())))
    # Run the actual v2 ordering, with all paths confined to the fixture.
    # The native daemon is tested separately and cannot run on the host.
    framework=root/'framework'
    body=mapped(persist.read_text()).replace('local ','typeset ')
    reset=root/'simulated-reset'
    body=body.replace('/dev/ooc/system',str(reset))
    body=body.replace('ksh "$dir/Persist/install.sh"','echo simulated-persist')
    assert 'simulated-persist' in body and '/dev/ooc/' not in body
    for script in (entry.read_text(),body):
        for prefix in ('/mnt/','/fs/'):
            assert prefix not in script.replace(str(root)+prefix,'')
    framework.write_text('mount(){ :; }\nwaitfor(){ :; }\nsleep(){ :; }\n'+body)
    logs=persist.parent/'Logs'
    logs.mkdir(exist_ok=True)
    (logs/'_ModKit_Persist.log').touch()
    def execute(script,**extra):
        env=dict(PATH='/usr/bin:/bin:/usr/sbin:/sbin',**extra)
        r=subprocess.run([which('ksh'),script],cwd=root,env=env,stdout=subprocess.PIPE,
                         stderr=subprocess.STDOUT,timeout=240)
        assert b'not found' not in r.stdout and b'No such file' not in r.stdout,r.stdout[-1800:]
        return r
    latch=folder/'Started'
    status=card/'TouaregPlus-status.txt'
    def reject(want,version='2'):
        r=execute(entry,MODKIT_VERSION=version)
        assert r.returncode==1 and status.read_text().startswith(want),(want,r.stdout[-1400:])
        assert latch.is_dir() and not boot.exists() and not (state/'pending').exists()
        assert (state/'installed').read_text()==previous
        assert execute(entry,MODKIT_VERSION='2').stdout==b''
        rmtree(latch)  # A fresh SD for the next independent scenario.
        print('PASS Update refuses',want,flush=True)
    reject('UNKNOWN_INSTALLATION','1')
    framework_bytes=persist.read_bytes()
    persist.write_bytes(framework_bytes+b'# changed')
    reject('UNKNOWN_INSTALLATION')
    persist.write_bytes(framework_bytes)
    (card/'Meta').mkdir()
    reject('MIXED_MEDIA')
    (card/'Meta').rmdir()
    saved=pc.read_bytes()
    pc.write_bytes(saved.replace(b'P2869',b'P0000'))
    reject('WRONG_TRAIN')
    pc.write_bytes(saved)
    bad=update/'cl.conf'
    data=bad.read_bytes()
    bad.write_bytes(data+b'!')
    reject('MEDIA_DAMAGED')
    bad.write_bytes(data)
    # The test itself changed the framework mtime. All other files are intact.
    assert {**before,persist:protected()[persist]}==protected()
    before=protected()
    # A previous boot died while reading the old installation. It did not
    # write pending, and its process cannot be running.
    latch.mkdir()
    (latch/'pid').write_text('2147483647\n')
    status.write_text('PRECHECK installed\n')
    r=execute(framework)
    post=(logs/'TouaregPlus-Post.log')
    assert r.returncode==0 and b'WAITING_FOR_POST' in r.stdout and post.exists(),r.stdout[-1800:]
    assert status.read_text().startswith('INSTALLED '+str(NUMBER)+' '),post.read_text()[-1500:]
    assert b'not found' not in post.read_bytes() and r.stdout.count(b'post update install TouaregPlus')==1
    assert reset.read_text().strip()=='gem-reset' and (latch/'Retry').is_dir()
    assert not boot.exists() and not (state/'pending').exists() and not legacy.exists()
    assert jar.read_bytes()==desired and (state/'installed').read_text().strip()==str(NUMBER)
    assert before==protected()
    reset.unlink()
    stamp=status.stat().st_mtime_ns
    r=execute(framework)
    assert r.returncode==0 and not reset.exists() and status.stat().st_mtime_ns==stamp
    rmtree(latch)
    r=execute(framework)
    assert r.returncode==0 and status.read_text().strip()=='ALREADY_INSTALLED',r.stdout[-1800:]
    assert not reset.exists() and not boot.exists() and before==protected()
    print('PASS installed ModKit v2, one Post and reset, unchanged framework, backup and 5F, repeat skipped',flush=True)
