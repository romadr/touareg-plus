"""Measure the actual card error timer with a fake display and an isolated SD."""
from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import ZipFile
from shutil import which
import subprocess,sys,time
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'tools'))
from release import OUT,INSTALL,RECOVERY,PREFIX
with TemporaryDirectory() as tmp:
    root=Path(tmp)
    with ZipFile(OUT/INSTALL) as main,ZipFile(OUT/RECOVERY) as rec:
        script=main.read(PREFIX+'Update/common.sh')
        assert script==main.read(PREFIX+'Next/common.sh')==rec.read('Recovery/common.sh')
        data=main.read(PREFIX+'Next/error.jpg')
        assert data==rec.read('Recovery/error.jpg')
        (root/'Update').mkdir()
        (root/'Next').mkdir()
        (root/'Next/error.jpg').write_bytes(data)
    local=script.decode().replace('/tmp/dash.state',str(root/'dash.state'))
    (root/'common.sh').write_text(local)
    for speed in ('0','0.00','0.5','-0.1','20'):
        (root/'dash.state').write_text('spd='+speed+' rpm=700\n')
        result=subprocess.run([which('ksh'),'-c','. ./common.sh; moving'],cwd=root)
        assert result.returncode==(1 if float(speed)==0 else 0)
    (root/'dash.state').unlink()
    show=root/'show'
    show.write_text('#!/bin/sh\necho "$@" >> "$TRACE"\n')
    show.chmod(0o755)
    cmd='''. ./common.sh
    sync(){ :; }
    KIT=$PWD/Update
    CARD=$PWD
    SHOW=$PWD/show
    STATE=$PWD/local
    export TRACE=$PWD/trace
    fail FIXTURE
    '''
    start=time.monotonic()
    proc=subprocess.run([which('ksh'),'-c',cmd],cwd=root,env=dict(PWD=str(root.resolve()),PATH='/bin:/usr/bin'),capture_output=True,timeout=18)
    took=time.monotonic()-start
    assert proc.returncode==1 and 9.9<=took<16,(took,proc.stderr)
    first,last=(root/'trace').read_text().splitlines()
    assert first.startswith('s 0 ') and Path(first[4:]).read_bytes()==data and last=='h 0'
    assert (root/'TouaregPlus-status.txt').read_text().strip()=='FIXTURE stage=precheck'
    print('PASS one red screen, automatic hide at %.2f s, error stage on SD'%took)
