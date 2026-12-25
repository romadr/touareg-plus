"""Exercise the vendor caller inside the remapped installation fixture."""
from pathlib import Path
from shutil import which
from zipfile import ZipFile
import re, subprocess
from release import OUT, INSTALL

def check_failures(root,card,staged,boot):
    # The Update fixture still has a damaged cl.conf. Check what happens
    # after Update exits, including the service copy in the caller.
    service=root/'mnt/app/eso/bin/servicemgrmibhigh'
    saved=service.read_bytes()
    original=b'\x7fELFfixture'
    service.write_bytes(original)
    (card/'Logs').mkdir(exist_ok=True)
    with ZipFile(OUT/INSTALL) as z:
        def entry(filename):
            member,=[n for n in z.namelist() if n.startswith('Data/') and n.endswith('/'+filename)]
            return z.read(member)
        body=entry('modkit_install.sh').decode()
        body=re.sub(r'^export RELEASE_VERSION=.*$', '# supplied by fixture',body,flags=re.M)
        body=body.replace('/mnt/',str(root)+'/mnt/').replace('local ','typeset ')
        body=body.replace('rm -rf "$modkitPersistPath/Logs/*"','echo simulated-clear-logs')
        assert 'rm -' not in body and '/mnt/' not in body.replace(str(root)+'/mnt/','')
        script=staged/'modkit_install.sh'
        script.write_text('mount(){ :; }\n'+body)
        for train,want in [('Other','WRONG_TRAIN'),('MH2p_ER_VWG36_P2869','MEDIA_DAMAGED')]:
            for n in ('servicemgrmibhigh.sh','modkit_persist.sh'):
                (staged/n).write_bytes(entry(n))
            env=dict(PATH='/usr/bin:/bin:/usr/sbin:/sbin',MEDIA_PATH=str(card),RELEASE_VERSION=train)
            r=subprocess.run([which('ksh'),script],cwd=root,env=env,capture_output=True,timeout=90)
            assert (card/'TouaregPlus-status.txt').read_text().startswith(want)
            assert r.returncode==1 and b'servicemgrmibhigh.sh not found' in r.stdout,(r.stdout,r.stderr)
            assert not (staged/'servicemgrmibhigh.sh.tp-held').exists()
            assert not boot.exists() and not (root/'mnt/ota/modkit/modkit_persist.sh').exists()
            assert not Path(str(service)+'0').exists() and service.read_bytes()==original
    service.write_bytes(saved)
    print('PASS ModKit caller stops before service and Post on wrong train or card damage',flush=True)
