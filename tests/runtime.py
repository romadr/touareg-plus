"""Run the packaged P2869 UI and worker with local VW interface fixtures only."""
import os,sys,subprocess,struct,zlib
from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import ZipFile
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'tools'))
from release import ROOT, INPUT, OUT, JAR, INSTALL, PREFIX, verify_inputs
from services import extend

def run(tmp):
    home=tmp/'internal/modkit/touareg_dozor/v1'
    (tmp/'data').mkdir()
    (tmp/'internal/app').mkdir(parents=True)
    BUNDLE=OUT/INSTALL
    with ZipFile(BUNDLE) as z:
        prefix=PREFIX+'Update/data/'
        for n in z.namelist():
            if n.startswith(prefix) and not n.endswith('/'):
                relative=n[len(prefix):]
                path=home/relative
                path.parent.mkdir(parents=True,exist_ok=True)
                path.write_bytes(z.read(n))
    sample,=home.glob('tp-*.tpr')
    dbcount=struct.unpack_from('>I',sample.read_bytes(),12)[0]
    # Isolated straight approaches, using the actual bundled PCM and player.
    road=tmp/'alerts'
    road.mkdir()
    (road/'pcm-v6').symlink_to(home/'pcm-v6')
    (road/'READY').touch()
    (road/'hud-selected-69').touch()
    (road/'settings.csv').write_text('1,1,0,1,0,0,70,0,0,0,255,1,0')
    kinds=[b'BG',b'BP',b'SC']
    rows=b''.join(struct.pack('>iiii2sHHHBBBBB3x',n+1,(52+n)*1000000,50000000,0,
        kind,0,250,250,0,0,18,1,0) for n,kind in enumerate(kinds))
    header=struct.pack('>4sIIII',b'TPR1',20261213,20261213,len(kinds),32)
    (road/'tp-202612131857-20261213.tpr').write_bytes(header+struct.pack('>I',zlib.crc32(header+rows))+rows)
    # Synthetic pairs for section replay. No legacy database in the build inputs.
    markers=[
        (500158,52000000,50000000,499983,b'AS',0,600,250,0,60,10,1,1),
        (499983,52010000,50000000,0,b'AE',0,600,250,0,60,12,1,3),
        (612599,54000000,50000000,0,b'DM',180,250,250,0,40,14,2,3),
        (538284,54006000,50000000,612599,b'DM',180,360,200,0,40,19,2,1),
    ]
    rows=b''.join(struct.pack('>iiii2sHHHBBBBB3x',*record) for record in markers)
    (home/'ru-20261213185700001.bin').write_bytes(b'DZR1'+bytes(52))
    header=struct.pack('>4sIIII',b'TPR1',20261213,20261213,len(markers),32)
    (tmp/'sections.tpr').write_bytes(header+struct.pack('>I',zlib.crc32(header+rows))+rows)
    (home/'ru-20990101123400000.bin').write_bytes(b'broken')
    (home/'READY').write_text('fixture')
    classes=tmp/'classes'
    jar=JAR
    with ZipFile(jar) as z:
        if jar==JAR:
            assert not any(n.startswith(('dozor/HudTheme','dozor/PositionTrace','dozor/PositionTiming',
                                         'dozor/SoundTrace','dozor/Heat','dozor/RadarPrefs')) for n in z.namelist())
            for n in z.namelist():
                if n.startswith('dozor/') and n.endswith('.class'):
                    assert all(key not in z.read(n) for key in (b'setHUDColour',b'setHUDAutoSkinSwitch',b'setHUDPresets',
                        b'chooseDatabase',b'database.bin')),n
        assert not set(z.namelist()) & {'dozor/TripHistory.class','dozor/ratings.bin','dozor/heat.bin',
                                      'dozor/hm.idx','dozor/ru.idx','dozor/Export.class'}
        assert not any(n.startswith(('vwcn/HudTrace','dozor/HudCheck','vwcn/hud/test-')) for n in z.namelist())
        assert all(b'radarbase.info' not in z.read(n) for n in z.namelist())
        assert all(b'trip-' not in z.read(n) for n in z.namelist() if n.startswith('dozor/') and n.endswith('.class'))
        for n in z.namelist():
            if n.startswith('dozor/') and n.endswith('.class'):
                assert not n.startswith(('dozor/WiperTimer','dozor/Departure'))
                assert all(key not in z.read(n) for key in (b'setWiper',b'touareg-plus-wipers',b'wipers=',b'cycleWipers'))
            if not n.endswith('.class') or not (n.startswith('dozor/') or n in
                    ['vwcn/QnxHud.class','vwcn/CameraHud.class','vwcn/CameraDisplay.class','vwcn/PhoneTurn.class',
                     'vwcn/ClusterPower.class','vwcn/MapPerf.class']):continue
            path=classes/n
            path.parent.mkdir(parents=True,exist_ok=True)
            code=z.read(n)
            mapped=code.replace(b'/mnt/ota/',b'internal/').replace(b'/tmp/',b'data/')
            if n=='dozor/Announcement.class':
                mapped=mapped.replace(b'/usr/bin/wave',b'data/wavplay1').replace(b'/mnt/app/',b'internal/')
            assert len(code)==len(mapped)
            path.write_bytes(mapped)
    # Resolve the class resource to the local double. Never execute ARM on the host.
    from qnx_screen_test import compile_mock
    compile_mock(classes/'vwcn/hud/qnx-arm')
    gateway='de/vw/mib/asl/internal/navigation/gateway/INavGateway.java'
    stubs={
        gateway:(ROOT/'kit/headers'/gateway).read_text(),
        'de/vw/mib/hmi/internal/CommonHmiServices.java':'''package de.vw.mib.hmi.internal;
          public interface CommonHmiServices {de.vw.mib.threads.MIBInvoker getHmiThreadInvoker();}''',
        'vwcn/Y5.java':'''package vwcn; public class Y5 {
          public static boolean free=true; static boolean dozorHudFree(){return free;}
          static boolean isYandex(){return !Boolean.getBoolean("noPhone");}
          static String field(String data,String key){
              for(String s:data.split("\\n"))if(s.startsWith(key+":"))return s.substring(key.length()+3);
              return "";
          }
          static long number(String data,String key){
              try{return Long.parseLong(field(data,key));}catch(NumberFormatException e){return -1;}
          } }''',
        'vwcn/Bridge.java':'''package vwcn; public class Bridge {
          public static String readFile(String path) {
              try {return java.nio.file.Files.readString(java.nio.file.Path.of(path));}
              catch(java.io.IOException e){return null;}
          }}''',
        'vwcn/Log.java':'''package vwcn; public class Log {
          public static final java.util.List<String> lines=new java.util.concurrent.CopyOnWriteArrayList<>();
          public static void log(String s){lines.add(s);System.out.println(s);}
        }'''
    }
    stubs['org/dsi/ifc/displaymanagement/DSIDisplayManagementListener.java']='''package org.dsi.ifc.displaymanagement;
      public interface DSIDisplayManagementListener extends org.dsi.ifc.base.DSIListener{
         void createImageDisplayableResponse(int id,int rc);
         void requestUpdateImageDisplayableResponse(int id,int rc);
         void destroyImageDisplayableResponse(int id,int rc);
         void getDisplaySizeResult(int id,int w,int h,int result);
         void getAvailableDisplaysResult(int[] ids);
         void getExtents(int id,int w,int h);
         void getUpdateRateResult(int id,int rate);
         void setUpdateRateResult(int id,int status);
         void getDisplayTypeResult(int id,int type);
         void showDisplayablesResult(int id,int[] layout,int rc,int tag);
      }'''
    stubs['generated/de/vw/mib/asl/internal/ListManager.java']="""package generated.de.vw.mib.asl.internal;
       import de.vw.mib.asl.internal.list.impl.GenericASLList;
       public class ListManager {
          public static GenericASLList getGenericASLList(int id){return new GenericASLList(id);}
       }"""
    stubs['de/vw/mib/asl/internal/list/impl/GenericASLList.java']="""package de.vw.mib.asl.internal.list.impl;
       public class GenericASLList {
          private int id;
          public GenericASLList(int id){this.id=id;}
          public void updateList(Object[] rows){
              assert rows.length==0 && (id==751 || id==838);
              vwcn.Bridge.cleared|=id==751?1:2;
              vwcn.Bridge.descriptor=false;
          }
       }"""
    stubs['vwcn/Bridge.java']=stubs['vwcn/Bridge.java'][:-1]+"""
      public static int main,dir,metres,started,ended;
      public static volatile boolean descriptor; public static int cleared;
      public static String street;
      void pushManeuver(int m,int d){main=m;dir=d;descriptor=true;cleared=0;}
      public static final java.util.List<Integer> pushed=new java.util.ArrayList<>();
      void pushDistance(int m,int on,int bar){assert descriptor || (m==0 && cleared==3) : "P2869 empty maneuver list invalidates distance";metres=m;pushed.add(m);}
      public static volatile Runnable onActivate;
      void activate(){if(onActivate!=null)onActivate.run();started++;}
      void pushTurnTo(String name,String sign){street=name;}
      public static volatile Runnable onEnd;
      void deactivate(String reason){if(onEnd!=null)onEnd.run();descriptor=false;ended++;}
    }"""
    stubs['de/vw/mib/widgets/ui/WidgetUI.java']='package de.vw.mib.widgets.ui;public interface WidgetUI {}'
    skin='generated/de/vw/mib/nav/view/internal/Nom.java'
    stubs[skin]=(INPUT/Path(skin).name).read_text().replace('protected de.vw.mib.graphics.image.Image[] getImageArray(int id){return null;}',
      'public static de.vw.mib.graphics.image.Image[] icons; protected de.vw.mib.graphics.image.Image[] getImageArray(int id){assert id==720;return icons;}')
    # A real constructible class is needed for the skin's reflective child factory.
    import re
    props=set(re.findall(r'property\(\w+,"(\w+)"\)',(ROOT/'src/app/dozor/RowDetail.java').read_text()))
    stubs['dozor/DetailFixture.java']=(ROOT/'tests/DetailFixture.java').read_text().replace('/* getters */',
        ''.join('public int get_'+k+'(){return 1;}' for k in sorted(props))).replace('/* text init */',
        ','.join('Object p'+str(i+1) for i in range(40))).replace('/* image init */',
        ','.join('Object p'+str(i+1) for i in range(24)))
    extend(tmp,stubs)
    stubs['de/vw/mib/dsi/nav/DSIPositionInformation.java']='''package de.vw.mib.dsi.nav;
      public interface DSIPositionInformation extends org.dsi.ifc.base.DSIBase {int ATTR_SOPOSPOSITION=1;}'''
    stubs['de/vw/mib/dsi/nav/DSIPositionInformationListener.java']='''package de.vw.mib.dsi.nav;
      public interface DSIPositionInformationListener extends org.dsi.ifc.base.DSIListener {
        void updateSoPosPosition(PosPosition p,int valid);
      }'''
    stubs['de/vw/mib/event/dispatcher/SystemEventDispatcher.java']='''package de.vw.mib.event.dispatcher;
    public interface SystemEventDispatcher { void createAndSubmitHMIEvent(int id); }'''
    stubs['de/vw/mib/asl/framework/internal/framework/ServiceManager.java']='''package de.vw.mib.asl.framework.internal.framework;
    public class ServiceManager {public static de.vw.mib.genericevents.GenericEvents eventMain;
        public static de.vw.mib.event.dispatcher.SystemEventDispatcher eventDispatcher;}'''
    stubs['de/vw/mib/bap/mqbab2/common/api/carplay/CarPlayService.java']='''package de.vw.mib.bap.mqbab2.common.api.carplay;
    public interface CarPlayService { boolean isCarPlayRouteGuidanceActive(); boolean isCarPlayActive(); }'''
    stubs['vwcn/RouteFixture.java']='''package vwcn;
    public final class RouteFixture {
        public static boolean active;
        private static int calls;
        public static void map(boolean connected)throws Exception{
            java.nio.file.Files.writeString(java.nio.file.Path.of("data/tp_map_rx"),connected?"1":"0");
            ClusterPower.prepare(System.currentTimeMillis());
        }
        private static final NoRGCarPlay filter=new NoRGCarPlay(
            new de.vw.mib.bap.mqbab2.common.api.carplay.CarPlayService(){
                public boolean isCarPlayRouteGuidanceActive(){calls++;return active;}
                public boolean isCarPlayActive(){return true;}
            });
        public static boolean route(){
            assert filter.isCarPlayActive();
            assert CarPlayWindow.lastActive==1;
            int before=calls;
            boolean result=filter.isCarPlayRouteGuidanceActive();
            assert calls==before+1;
            assert CarPlayWindow.lastGuidance==(result?1:active?2:0);
            return result;
        }
    }'''
    ge='de/vw/mib/genericevents/EventDispatcherHSM.java'
    stubs[ge]=(INPUT/Path(ge).name).read_text().replace('}',' Target getTarget(int id);}')
    stream='de.vw.mib.asl.internal.mapstream.'
    for name,definition in [
        ('mosthud.controller.MostHudController','implements de.vw.mib.genericevents.Target {public Object _categoryManager; public de.vw.mib.genericevents.GenericEvents getMainObject(){return null;}public int getTargetId(){return 1490006;}public void setTargetId(int i){} public void gotEvent(de.vw.mib.genericevents.EventGeneric e){} }'),
        ('common.api.displaymanagement.asl.DisplayManagementService2','{}'),
        ('common.api.displaymanagement.DisplayManagementAdapter2','{ public int _displayId=5,activeContext=4; }')]:
        stubs[(stream+name).replace('.','/')+'.java']='package '+stream+name.rsplit('.',1)[0]+';public class '+name.split('.')[-1]+' '+definition
    wave=tmp/'data/wavplay1'
    wave.write_text(wave.read_text().replace('[ "$#" = 1 ]', '''[ "$#" = 2 ] && [ "$1" = "-aANN_M" ] || exit 8
shift
[ "$#" = 1 ]'''))
    stubs['generated/de/vw/mib/gridmenu/view/internal/Gm.java']='''package generated.de.vw.mib.gridmenu.view.internal;
        public class Gm extends generated.de.vw.mib.nav.view.internal.Nom {
            public de.vw.mib.widgets.models.ViewModel menu;
            public de.vw.mib.widgets.models.ViewModel getView(){return menu;}
        }'''
    stubs['vwcn/Dash.java']='package vwcn; public class Dash { public static volatile boolean stop; public static int count; public static void start(){count++;} }'
    stubs['vwcn/Bridge.java']=stubs['vwcn/Bridge.java'].replace('public static int main','public static volatile int main')
    for n,s in stubs.items():
        path=tmp/n
        path.parent.mkdir(parents=True,exist_ok=True)
        path.write_text(s)
    # One list for compilation and execution. A test must not silently become
    # a compile-only dependency (as happened to DriveTest and LiveTest).
    tests=['dozor.NavigationStart','vwcn.Country','vwcn.CarPlayStatus','vwcn.CarPlayAudio','dozor.Guidance','dozor.RadarOff','dozor.Drive','dozor.Home','dozor.Plus','dozor.Update','dozor.Stream','vwcn.HudText','dozor.NavSpeech',
           'dozor.Voice','dozor.Road','dozor.Pair','dozor.Tracking','dozor.Traffic','dozor.Skin','dozor.Projection','dozor.Live']
    fixtures='Resident Panel Menu Column Scroll'.split()
    sources=[ROOT/'tests'/(name.split('.')[-1]+'Test.java') for name in tests+fixtures]
    separate={'ClusterPowerTest','ReleaseTest','PagedTest','SdTest','MapSha256Test','AdaptiveTest'}
    missing={p.stem for p in (ROOT/'tests').glob('*Test.java')}-separate-{p.stem for p in sources}
    assert not missing,('Unregistered tests',sorted(missing))
    sources.append(ROOT/'tests/CountryInput.java')
    sources.append(ROOT/'tests/PairReplay.java')
    sources.append(ROOT/'tests/RoadFixture.java')
    cp=os.pathsep.join(map(str,[classes,INPUT/'headers.jar',jar]))
    subprocess.run(['javac','-encoding','UTF-8','-cp',cp,'-d',classes,*stubs,
                    *sorted(p for p in (ROOT/'kit/headers').rglob('*.java') if p.relative_to(ROOT/'kit/headers').as_posix() not in stubs),
                    *sources],cwd=tmp,check=True)
    java=['java',f'-Ddbcount={dbcount}','-Xverify:all','-Xmx8m','-ea','-cp',cp]
    for name in tests:
        subprocess.run([*java,name+'Test'],cwd=tmp,check=True,timeout=40)
    subprocess.run([*java,'-DrequirePairs=true','dozor.PairReplay',home/'pcm-v6'],cwd=tmp,check=True,timeout=25)
    subprocess.run([*java,'dozor.ProjectionTest','split'],cwd=tmp,check=True,timeout=25)
    subprocess.run([*java,'dozor.ProjectionTest','current'],cwd=tmp,check=True,timeout=25)
    from route_state import compile_test
    with TemporaryDirectory(dir=tmp) as native:
        compile_test(Path(native))
        subprocess.run(['./check','--late-file'],cwd=native,check=True)
        (tmp/'data/native.state').write_bytes((Path(native)/'cluster_cp.state').read_bytes())
    subprocess.run([*java,'dozor.ProjectionTest','map'],cwd=tmp,check=True,timeout=20)
    subprocess.run([*java,'dozor.ProjectionTest','slow'],cwd=tmp,check=True,
                   env=dict(os.environ,MOCK_HUD='slow'),timeout=20)
    subprocess.run([*java,'dozor.ProjectionTest','recovery'],cwd=tmp,check=True,timeout=20)
    for fault in ('denied','short','postfail'):
        subprocess.run([*java,'-DhudFault=true','dozor.ProjectionTest'],cwd=tmp,check=True,
                       env=dict(os.environ,MOCK_HUD=fault),timeout=20)

if __name__=='__main__':
    verify_inputs()
    with TemporaryDirectory(dir=OUT) as d:run(Path(d))
