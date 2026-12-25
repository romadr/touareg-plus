"""Run packaged Java classes and the receiver policy against a private mock /tmp."""
from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import ZipFile
import os, subprocess, sys
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'tools'))
from release import ROOT,INPUT,KIT,JAR

def test(base):
    def run(*cmd):
        subprocess.run(cmd,check=True,cwd=base)
    # Test the original dispatcher before the policy test replaces it with a mock.
    stubs={}
    stubs['org/osgi/framework/ServiceReference.java']='package org.osgi.framework;public interface ServiceReference {}'
    stubs['org/osgi/framework/BundleContext.java']='''package org.osgi.framework;
      public interface BundleContext {
        ServiceReference getServiceReference(String name);
        Object getService(ServiceReference reference);
      }'''
    for pkg,iface in [('de.vw.mib.asl.api.navigation.map.instrumentcluster','MapViewerClusterListener'),
                      ('de.vw.mib.display','DisplayManagementResponse')]:
        stubs[pkg.replace('.','/')+'/'+iface+'.java']='package '+pkg+';public interface '+iface+' {}'
    for name,value in stubs.items():
        path=base/name
        path.parent.mkdir(parents=True,exist_ok=True)
        path.write_text(value)
    dispatch=os.pathsep.join(map(str,[base,JAR,INPUT/'headers.jar']))
    run('javac','-cp',dispatch,'-d',base,*stubs,*sorted((KIT/'headers').rglob('*.java')),
        ROOT/'tests/ClusterDispatch.java')
    run('java','-ea','-cp',dispatch,'vwcn.ClusterDispatch')
    (base/'test').mkdir()
    video=ROOT/'src/video'
    for header in ('map_receiver.h','metrics.h','perf.h'):
        (base/header).write_text((video/header).read_text().replace('/tmp/','test/'))
    run('cc','-std=c11','-Wall','-Werror','-I',base,'-I',video,ROOT/'tests/map_receiver.c','-o','test_rx')
    run('./test_rx')
    for f in (base/'test').iterdir():
        if not f.name.startswith('tp_perf_'):f.unlink()
    (base/'vwcn').mkdir(exist_ok=True)
    with ZipFile(JAR) as package:
        for name in ('ClusterPower','ClusterVisibility','RebindWatch','RebindWatch$Events','MapPerf'):
            f='vwcn/'+name+'.class'
            (base/f).write_bytes(package.read(f).replace(b'/tmp/',b'test/'))
    cp=os.pathsep.join(map(str,[base,INPUT/'headers.jar',JAR]))
    run('javac','-encoding','UTF-8','-cp',cp,'-d',base,*sorted((KIT/'headers').rglob('*.java')),
        ROOT/'tests/ClusterPowerTest.java')
    run('java','-ea','-cp',cp,'vwcn.ClusterPowerTest')

if __name__=='__main__':
    with TemporaryDirectory() as temp:test(Path(temp))
