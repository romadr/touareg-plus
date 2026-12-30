package dozor;

import java.lang.reflect.Method;
import java.nio.file.*;
import java.util.Arrays;
import java.util.function.BooleanSupplier;
import de.vw.mib.appadapter.nav.NavAdapter;
import de.vw.mib.asl.api.navigation.util.*;
import de.vw.mib.asl.api.system.ASLSystemFactory;
import de.vw.mib.asl.api.phone.ASLPhoneFactory;
import de.vw.mib.asl.framework.api.dsiproxy.*;
import de.vw.mib.asl.framework.internal.framework.ServiceManager;
import de.vw.mib.dsi.nav.*;
import de.esolutions.fw.comm.agent.Agent;
import de.esolutions.fw.comm.asi.navigation.esoposproviderfull.*;
import de.esolutions.fw.comm.asi.navigation.esoposproviderfull.impl.EsoPosProviderFullProxy;
import org.dsi.ifc.carvehiclestates.*;
import org.dsi.ifc.komoview.*;
import org.dsi.ifc.komogfxstreamsink.*;
import org.dsi.ifc.global.*;
import vwcn.*;

public class LiveTest extends ScrollTest {
    volatile boolean demo, failImage, failSink;
    volatile DSIKOMOGfxStreamSinkListener radarSink;
    volatile int pictures, distance, empty, uploads;
    volatile Throwable failure;
    volatile DSIPositionInformationListener nav;
    volatile VehicleInput vehicle;

    static void until(BooleanSupplier ready)throws Exception{
        long end=System.nanoTime()+4500000000L;
        while(!ready.getAsBoolean() && System.nanoTime()<end)Thread.sleep(10);
        assert ready.getAsBoolean();
    }
    public Object invoke(Object obj,Method m,Object[] args) {
        try{
            String n=m.getName();
            if(n.equals("isEtcDemoModeStateValid"))return true;
            if(n.equals("getEtcDemoModeState"))return demo;
            if(n.equals("isSoPosPositionValid"))return false;
            if(n.equals("getService")){
                if(args[1]==DSIPositionInformation.class)return mock(DSIPositionInformation.class);
                if(args[1]==DSICarVehicleStates.class)return mock(DSICarVehicleStates.class);
                if(args[1]==DSIKOMOGfxStreamSink.class)return mock(DSIKOMOGfxStreamSink.class);
                if(args[1]==DSIKOMOView.class){
                    assert args[0]==null && (int)args[2]==1;
                    return mock(DSIKOMOView.class);
                }
            }
            if(n.equals("setNotification") || n.equals("clearNotification")){
                boolean add=n.equals("setNotification");
                if(obj instanceof DSIKOMOGfxStreamSink){
                    radarSink=add?(DSIKOMOGfxStreamSinkListener)args[1]:null;
                    if(add){
                        radarSink.updateGfxState(1,1);
                        radarSink.updateRequestSync(0,1);
                        radarSink.updateDataRate(failSink?1:2,1);
                    }
                }else if(obj instanceof DSIPositionInformation){
                    assert Arrays.equals((int[])args[0],new int[]{1});
                    nav=add?(DSIPositionInformationListener)args[1]:null;
                }else if(obj instanceof DSICarVehicleStates){
                    assert Arrays.equals((int[])args[0],new int[]{14,15});
                    vehicle=add?(VehicleInput)args[1]:null;
                }
                return null;
            }
            if(n.equals("setRouteInfo")){
                RouteInfoElement e=((RouteInfoElement[])args[0])[1];
                assert !route && e.maneuverDescriptor.length==0;
                if(e.distance<0 && e.routeInfoElementType==DSIKOMOView.ROUTEINFOELEMENTTYPE_RIE_MANEUVER){
                    assert e.distance==-1 && !Bridge.descriptor && Bridge.metres==0;
                    assert "".equals(e.distanceToElement) && "".equals(e.distanceToManeuver);
                    assert "".equals(e.distanceUnit) && e.turnToStreet.equals(Bridge.street);
                    distance=-1;
                }else if(e.distance<0)empty++;
                else{
                    assert e.distance==10*Bridge.metres && e.turnToStreet.equals(Bridge.street);
                    assert e.turnToStreet.length()<=12 && e.turnToStreet.indexOf('…')<0:e.turnToStreet;
                    distance=e.distance;uploads++;
                }
                return null;
            }
            var dm=((ResidentTest)this).listener;
            if(n.equals("getExtents")){
                dm.getExtents((int)args[0],1920,1020);return null;
            }
            if(n.equals("getDisplaySize")){
                dm.getDisplaySizeResult((int)args[0],1920,1020,0);return null;
            }
            if(n.equals("getUpdateRate")){
                dm.getUpdateRateResult(5,10);return null;
            }
            if(n.equals("showDisplayables")){
                assert (int)args[0]==5;
                int[] next=(int[])args[1];
                boolean select=Arrays.equals(next,new int[]{155,60});
                assert select || Arrays.equals(next,new int[]{60});
                int rc=select && failImage?1:0;
                if(rc==0)layout=next;
                dm.showDisplayablesResult(5,next,rc,(int)args[2]);
                if(select)pictures++;else disposed++;
                return null;
            }
            if(n.equals("createImageDisplayable") || n.equals("setUpdateRate"))
                throw new AssertionError("unexpected "+n);
            return super.invoke(obj,m,args);
        }catch(Throwable problem){failure=problem;throw new AssertionError(problem);}
    }
    void setup(){
        ASLSystemFactory.instance=()->()->locked;
        ASLNavigationUtilFactory.instance=mock(ASLNavigationUtilAPI.class);
        DSIProxyFactory.other=()->mock(DSIProxy.class);
        Rebind.manager=id->layout;
        ServiceManager.eventMain=this;
        ASLPhoneFactory.instance=()->call;
        NavAdapter.instance=menuServices();
    }
    void sources()throws Exception{
        Inputs in=new Inputs();
        long ms=System.currentTimeMillis();
        in.refresh(ms);
        var c=EsoPosProviderFullProxy.last;
        assert nav!=null && vehicle!=null && c.calls==1 && c.proxy.alive;
        var high=new DynamicVehicleInfoHighFrequent();
        high.speed=new CarBCSpeed();high.speed.state=1;high.speed.unit=0;high.speed.value=62.4f;
        var mid=new DynamicVehicleInfoMidFrequent();
        mid.selector=4;vehicle.updateDynamicVehicleInfoMidFrequent(mid,1);
        vehicle.updateDynamicVehicleInfoHighFrequent(high,1);
        sPosition p=new sPosition();p.timestamp=1234;p.latitude=53;p.longitude=50;p.used=9;p.spread=2;
        c.sink.updatePosition(p,null);p.timestamp+=1000;c.sink.updatePosition(p,null);
        ms=System.currentTimeMillis();
        assert in.next(ms) && in.out.source==LiveFeed.GPS && Math.abs(in.out.speed-62.4)<.01 && in.out.forwardGear;
        p.latitude=0;assert in.out.y==53;
        p.latitude=53;c.sink.updatePosition(p,null);assert !in.next(System.currentTimeMillis());
        in.feed.navigation(ms+50,2,11930464*53,11930464*50,16,1.2,1500);
        assert !in.next(ms+50);
        p.spread=Float.NaN;c.sink.updatePosition(p,null);
        assert in.next(ms+400) && in.out.source==LiveFeed.NAV && Math.abs(in.out.speed-54)<.01;
        assert in.out.y==53 && in.out.x==50;
        for(int k=0;k<3;k++){
            high.speed.unit=k==0?1:0;high.speed.state=k==1?0:1;
            vehicle.updateDynamicVehicleInfoHighFrequent(high,k==2?0:1);
            long now=System.currentTimeMillis();
            in.feed.navigation(now,2,11930464*53,11930464*50,16,1.2,1500);
            assert in.feed.take(now,in.out)==1 && Math.abs(in.out.speed-54)<.01;
        }
        mid.selector=2;vehicle.updateDynamicVehicleInfoMidFrequent(mid,1);
        vehicle.updateDynamicVehicleInfoHighFrequent(high,1);
        in.feed.navigation(ms+600,2,12,13,15,1.5,1600);
        assert in.next(ms+600) && in.out.backward && in.out.speed==0;
        in.feed.direct(ms+700,9000,53,50,12,1.5);
        in.feed.direct(ms+1700,10000,53,50,12,1.5);
        assert in.next(ms+1700) && in.out.source==LiveFeed.GPS;
        in.feed.noGps();
        assert !in.next(ms+1800); // previous NAV observation is still fresh but older
        demo=true;
        assert in.next(ms+601) && in.out.state==Gps.DEMO;
        demo=false;
        long quiet=System.currentTimeMillis();
        in.feed.vehicle(quiet,1,1,0,0);in.feed.selector(quiet-2500,4);
        VehicleInput original=vehicle;in.refresh(quiet);
        assert vehicle!=original; // re-read a quiet selector without extending its old timestamp
        VehicleInput reread=vehicle;in.refresh(quiet+500);
        assert vehicle==reread; // an unanswered refresh is bounded to one request per second
        mid.selector=5;vehicle.updateDynamicVehicleInfoMidFrequent(mid,1);
        high.speed.value=0;vehicle.updateDynamicVehicleInfoHighFrequent(high,1);
        long fresh=System.currentTimeMillis();in.feed.polled(in.out,fresh,0);
        assert in.out.forwardGear && in.out.vehicleSpeed && in.out.speed==0;
        var oldNav=nav;
        in.refresh(fresh+16000);
        var next=EsoPosProviderFullProxy.last;
        assert next!=c && next.proxy.alive && !c.proxy.alive && nav!=oldNav && vehicle!=reread;
        assert !in.feed.stationary(fresh+16000);
        in.close();
        assert Agent.instance.listener==null && !c.proxy.alive && nav==null && vehicle==null;
        Gps g=new Gps();
        for(int i=0;i<3;i++)g.sample(1000+i*1070,53+i*.0001,50,2,10,Double.NaN,true,62.4,true);
        assert Math.abs(g.latestSpeed()-62.4)<.01 && Detector.exceeded(g.latestSpeed(),60,0);
        System.out.println("PASS live GPS + car speed, fallback, repeated timestamp, invalid state, stale, gear, demo and disconnect");
    }
    void drive()throws Exception{
        DriveTest out=new DriveTest();
        CameraApp app=out.route("drive-live");
        LiveFeed feed=new LiveFeed();
        LiveFeed.Fix fix=new LiveFeed.Fix();
        long now=100000;
        for(int i=1;i<=35;i++){
            double y=DriveTest.latitude(i),x=50;
            for(int j=0;j<=(i==21?67:0);j++,now+=1000){
                feed.vehicle(now,1,1,0,j==0?63f:0f);
                feed.direct(now,now,y,x,12,2.1);
                int result=feed.take(now,fix);
                if(i==1){assert result==0;continue;}
                assert result==1 && fix.source==LiveFeed.GPS;
                app.consume(fix);
                if(j>0)assert !app.hasMotion();
            }
        }
        app.database().closeReads();
        assert out.announcements==1 && out.points>10:out.announcements+" / "+out.points;
        System.out.println("PASS EPP and vehicle speed through detector, 67 s stop, one announcement");
    }
    public static final class SensorPacket extends DynamicVehicleInfoHighFrequent {
        public int wheelAngle=-90;
        public float yawRate=-8,lateralAcceleration=-.08f;
    }
    void replaySensors()throws Exception{
        Path disk=Files.createDirectory(Path.of("motion")).toRealPath();
        Files.createDirectories(disk.resolve("TouaregPlus"));
        Files.createFile(disk.resolve("TouaregPlus/replay.on"));
        Diagnostics d=new Diagnostics(disk.toFile(),new String[]{disk.toString()});
        Inputs in=new Inputs();
        SensorPacket p=new SensorPacket();
        p.speed=new CarBCSpeed();p.speed.value=16;p.speed.state=1;
        assert !Diagnostics.replay();
        LiveFeed feed=new LiveFeed();
        VehicleInput radar=new VehicleInput(feed,true);
        long now=System.currentTimeMillis();
        feed.selector(now-220,4);
        feed.direct(now-220,1,52,50,11,1);
        feed.vehicle(now-220,1,1,0,16,-60,-5);
        radar.updateDynamicVehicleInfoHighFrequent(p,1);
        now=System.currentTimeMillis();
        feed.direct(now,2,52.0001,50,11,1);
        LiveFeed.Fix out=new LiveFeed.Fix();
        assert feed.take(now,out)==1 && out.projected && out.turn<0 && out.yaw==-8;
        radar.close();
        d.toggle();
        try{
            until(Diagnostics::replay);
            in.refresh(System.currentTimeMillis());
            DynamicVehicleInfoMidFrequent mid=new DynamicVehicleInfoMidFrequent();
            mid.selector=4;vehicle.updateDynamicVehicleInfoMidFrequent(mid,1);
            new VehicleInput(new LiveFeed()).updateDynamicVehicleInfoHighFrequent(p,1);
            vehicle.updateDynamicVehicleInfoHighFrequent(p,0);
            p.speed.unit=1;vehicle.updateDynamicVehicleInfoHighFrequent(p,1);
            p.speed.unit=0;p.wheelAngle=120;p.yawRate=12;p.lateralAcceleration=.14f;
            vehicle.updateDynamicVehicleInfoHighFrequent(p,1);
            assert in.feed.guidanceSpeed(System.currentTimeMillis())==16;
        }finally{in.close();d.toggle();}
        Path file=disk.resolve("TouaregPlus/Logs/run-1/events.log");
        until(()->{
            try{return Files.exists(file) && Files.readString(file).contains("replay motion ");}
            catch(java.io.IOException e){return false;}
        });
        String text=Files.readString(file);
        assert text.indexOf("replay motion ")==text.lastIndexOf("replay motion ");
        assert text.contains("kmh=16.0 steer_deg=120.0 yaw_dps=12.0 ax_ms2=NaN ay_g=0.14 brake_bar=NaN lever=4");
        System.out.println("PASS one valid radar speed callback logs motion, preview and invalid data skipped");
    }
    Detector.Event fix(Resident r,long now,int latitude,int ahead){
        return r.app.position(now,latitude-ahead/Gps.METRES,50,72,0);
    }
    void alerts()throws Exception{
        java.io.File disk=new java.io.File("data").getCanonicalFile();
        Diagnostics diag=new Diagnostics(disk,new String[]{disk.toString()});
        diag.toggle();until(Diagnostics::active);
        int firstLog=Log.lines.size();
        TripLog trace=new TripLog();
        Resident r=new Resident(Path.of("alerts").toFile(),trace);
        assert r.open();
        r.diagnostics(System.currentTimeMillis());assert trace.enabled();
        Path sample=Path.of("data/sample.wav"), hang=Path.of("data/hang");
        Files.createFile(hang);
        long now=System.currentTimeMillis();
        // The 250 m series now acquires on the first in-range fix at 72 km/h.
        assert fix(r,now-2000,52,255)==null;
        Detector.Event first=fix(r,now-1000,52,235);
        assert first.kind==65 && first.announce;
        assert !fix(r,now,52,215).announce;
        until(()->Files.exists(sample) && target!=null);
        var revoke=newEvent(4000015);revoke.value=117;target.gotEvent(revoke);
        waitAudio(r);
        Files.delete(hang);
        assert !first.voice.completed && releases==0 && requests==1;
        r.diagnostics(System.currentTimeMillis());
        var stages=Log.lines.stream().skip(firstLog).filter(s->s.startsWith("DZ1 audio "))
            .collect(java.util.stream.Collectors.toList());
        assert stages.stream().anyMatch(s->s.contains("stage=request_nav"));
        assert stages.stream().anyMatch(s->s.contains("stage=error"));
        assert stages.stream().allMatch(s->!s.contains("lat=") && !s.contains("lon="));
        diag.toggle();
        r.diagnostics(System.currentTimeMillis()+6000);assert !trace.enabled();
        System.out.println("PASS SD audio stages only during active diagnostics");
        // GPS time advances by 1.5s regardless of host process shutdown time.
        assert !fix(r,now+1500,52,185).announce;
        for(int i=1;i<=9;i++)assert !fix(r,now+1500+i*1000,52,185-i*20).announce;
        assert fix(r,now+11500,52,-15)==null && requests==1 && !r.playing();

        // A rejected camera gets one short retry and no false all-clear.
        now=System.currentTimeMillis();
        reply=1;r.app.lost();
        assert fix(r,now,54,185).announce;
        waitAudio(r);
        Detector.Event retry=fix(r,now+2600,54,130);
        assert retry.announce && retry.brief;
        waitAudio(r);
        assert !fix(r,now+5200,54,85).announce;
        assert fix(r,now+7700,54,35).notice==null && fix(r,now+9900,54,-9)==null;
        assert requests==3;
        r.app.lost();
        assert fix(r,now,53,65).kind==64;
        waitAudio(r);
        assert !fix(r,now+2500,53,15).announce && requests==4;
        assert fix(r,now+3500,53,-5)==null;
        r.app.lost();reply=0;
        assert fix(r,now,54,85).announce;
        waitAudio(r);
        assert !fix(r,now+3000,54,25).announce;
        assert "cam_stop_voice.mp3".equals(fix(r,now+4500,54,-5).notice);
        waitAudio(r);
        assert Files.size(sample)==44+Files.size(Path.of("alerts/pcm-v6/cam_stop_voice.pcm"));
        assert fix(r,now+5500,54,-25)==null && requests==6;
        r.app.database().closeReads();
        r.app.lost();
        Files.deleteIfExists(sample);
        Files.createFile(hang);
        // A real NAV request is in flight. Passing before the grant must
        // wake the wait, release exactly once and never start the player.
        reply=-1;
        int initialRelease=releases;
        long queuedAt=System.currentTimeMillis();
        Detector.Event queued=fix(r,queuedAt,54,85);
        until(()->target!=null && observing && requests==7);
        assert fix(r,queuedAt+2000,54,-10)==null;
        until(()->target==null && !observing && !r.playing());
        assert queued.voice.passed && !queued.voice.completed && !Files.exists(sample);
        assert releases==initialRelease+1;
        // The player is already running, with a second 12 s mock process.
        // The same pass must also cancel in the middle of playback.
        r.app.lost();reply=0;
        long startedAt=System.currentTimeMillis();
        Detector.Event running=fix(r,startedAt,54,85);
        until(()->Files.exists(sample) && target!=null && r.playing());
        assert fix(r,startedAt+2000,54,-10)==null;
        until(()->target==null && !observing && !r.playing());
        assert running.voice.passed && !running.voice.completed && releases==initialRelease+2;
        Files.delete(sample);
        r.app.lost();
        System.out.println("PASS passing during NAV wait and during playback releases the channel once");
        int beforeRelease=releases;
        Detector.Event interrupted=fix(r,System.currentTimeMillis(),54,85);
        assert interrupted.announce;
        until(()->Files.exists(sample) && target!=null && r.playing());
        r.app.select(0);
        until(()->target==null && !observing && !r.playing());
        Files.delete(hang);
        assert releases==beforeRelease+1 && !interrupted.voice.completed;
        Files.deleteIfExists(sample);
        assert r.app.database().count==0 && fix(r,now+6000,54,65)==null;
        assert requests==9;
        System.out.println("PASS OFF during active warning stops player and releases VW NAV channel");
        System.out.println("PASS one denied camera retry, no bump replay after revoke, no false pass, camera exit at 5 m");
    }
    void road()throws Exception{
        Resident r=new Resident(Resident.HOME,new TripLog());assert r.open();
        assert r.app.settings().hud && r.app.settings().enabled;
        Detector.Event ev=new Detector.Event();ev.id=77;ev.kind=1;ev.limit=80;ev.distance=360;
        route=true;r.show(ev);Thread.sleep(150);assert Bridge.started==0;
        route=false;Y5.free=false;r.show(ev);Thread.sleep(150);assert Bridge.started==0;
        Y5.free=true;r.show(ev);
        until(()->pictures==1 && layout.length==2);
        assert Bridge.main==0 && Bridge.dir==0 && "Камера".equals(Bridge.street) && distance==3600;
        ev.next=new Detector.Event();ev.next.kind=1;ev.next.id=78;ev.next.distance=315;ev.next.limit=60;
        ev.distance=215;r.show(ev);until(()->distance==2150);
        assert "Камера".equals(Bridge.street) && pictures==1;
        Thread.sleep(600);
        assert Log.lines.stream().anyMatch(v->v.contains("radar tile=80 "));
        ev.next=null;ev.distance=180;r.show(ev);until(()->distance==1800);
        assert !Bridge.street.contains("315 м");
        ev.next=new Detector.Event();ev.next.kind=730;ev.next.id=80;ev.next.distance=210;
        r.show(ev);until(()->"Кам.+перекр.".equals(Bridge.street));
        assert pictures==1 && distance==1800 && Bridge.started==1 && Bridge.descriptor;
        ev.next.distance=250;r.show(ev);until(()->"Камера".equals(Bridge.street));
        ev.next=null;
        r.show(null);until(()->empty==1 && Bridge.ended==1 && disposed==1 && ((ResidentTest)this).listener==null);
        Thread.sleep(80);
        assert Arrays.equals(layout,new int[]{60});
        failImage=true;
        ev.distance=130;r.show(ev);until(()->distance==1300 && pictures==2 && "Камера 80".equals(Bridge.street));
        ev.distance=95;r.show(ev);until(()->distance==950);
        until(()->Bridge.ended==2 && empty==2);
        Thread.sleep(100);
        assert Bridge.main==0;
        r.app.select(CameraApp.TOGGLE_HUD);
        assert !r.app.settings().hud;
        assert Files.exists(Path.of("internal/app/touareg-radar/hud-selected-69"));
        assert r.app.settings().guidance;
        r.app.select(CameraApp.TOGGLE_GUIDANCE);
        Resident copy=new Resident(Resident.HOME,new TripLog());assert copy.open() && !copy.app.settings().hud;
        assert !copy.app.settings().guidance;
        r.app.select(CameraApp.TOGGLE_GUIDANCE);
        assert r.app.settings().guidance && !r.app.settings().hud;
        r.show(ev);Thread.sleep(150);assert Bridge.started==2;
        int before=uploads;
        Bridge.onActivate=()->route=true;
        r.app.select(CameraApp.TOGGLE_HUD);until(()->Bridge.started==3);
        Thread.sleep(350);assert route && uploads==before && Bridge.ended==2 && empty==2;
        Bridge.onActivate=null;route=false;
        failImage=false;ev.id=77;ev.distance=70;r.show(ev);until(()->distance==700);
        until(()->layout.length==2);
        int starts=Bridge.started,overlays=pictures,ends=Bridge.ended;
        ev.id=78;ev.kind=730;ev.limit=0;ev.distance=25;r.show(ev);
        until(()->distance==250 && "Перекрёсток".equals(Bridge.street));
        assert Bridge.started==starts && Bridge.ended==ends && pictures==overlays && Bridge.descriptor;
        ev.kind=1;ev.limit=80;
        r.show(null);until(()->Bridge.ended==3 && empty==3);
        assert Log.lines.stream().anyMatch(v->v.contains("end rc=0 posted=") &&
            Integer.parseInt(v.substring(v.lastIndexOf('=')+1))>6);
        ev.id=79;ev.distance=155;ev.kind=3;ev.controls=3;ev.limit=0;r.show(ev);
        until(()->layout.length==2 && "Стоп+размет.".equals(Bridge.street));
        assert Log.lines.stream().anyMatch(v->v.contains("radar tile=0 "));
        radarSink.updateDataRate(1,1);until(()->layout.length==1);
        ev.distance=115;r.show(ev);until(()->distance==1150);
        ev.kind=725;ev.voiceLimit=110;r.show(ev);
        until(()->layout.length==2 && "Лимит".equals(Bridge.street));
        assert Log.lines.stream().anyMatch(v->v.contains("radar tile=110 "));
        ev.rear=true;r.show(ev);until(()->Bridge.ended==5 && layout.length==1);
        ev.rear=false;ev.kind=1;ev.limit=0;r.show(ev);
        until(()->layout.length==2);
        assert Log.lines.stream().anyMatch(v->v.contains("radar tile=0 "));
        // No 95 tile. Keep the exact speed and update the same alert in place.
        ev.limit=95;ev.distance=105;r.show(ev);
        until(()->distance==1050 && "Камера 95".equals(Bridge.street));
        r.app.select(CameraApp.TOGGLE_HUD);until(()->Bridge.ended==6 && radarSink==null);
        assert layout.length==1;
        r.show(null);r.app.select(CameraApp.TOGGLE_HUD);
        var phone=Path.of("data/cluster_cp.state");
        Files.writeString(phone,"@state\nsession_active:b:true\nroute_state:n:1\nsource_supports_rg:n:1\n");
        int count=Bridge.started;
        CameraHud.phone(true);
        r.show(ev);until(()->Bridge.started==count+1 && layout.length==2);
        r.show(null);until(()->Bridge.ended==7 && layout.length==1);
        Files.delete(phone);
        int covered=0;
        for(int k=0;k<764;k++)if(AlertLimits.group(k)!=0){
            String label=HudSign.title(k);
            assert label.length()<=12 && !label.equals("Предупреждение"):k+" "+label;
            int tile=HudSign.tile(k,0);
            assert tile==0 || tile>=201 && tile<=234;
            covered++;
        }
        assert covered>65;
        assert HudSign.tile(1,95)==0;
        CameraHud.clearLive();
        assert new java.io.File("data").list((d,f)->f.startsWith("tp-hud-")).length==0;
        System.out.println("PASS live tiles, "+covered+" alert kinds, one title, held frames, text fallback, route, sink, phone, HUD off and target change");
        assert failure==null:failure;
        System.out.println("PASS automatic HUD 360 to 215, no fake turn, failure of image 130 to 95, timeout, persisted switch and handover");
    }
    void early()throws Exception{
        EarlyDash.start();Resident.pulse();Resident.pulse();
        until(()->Log.lines.stream().anyMatch(s->s.contains("grid_registered=0")));
        until(()->Log.lines.stream().filter(s->s.contains("ready storage=")).count()>=3);
        assert Dash.count==1 && registrations==1 && items.size()==1;
        press(1);until(()->page!=null && page.attached());
        assert rows[2].text.contains("Дальность") && lastCell.visible && !optionalCell.visible;
        assert rows[7].text.contains("Подсказки на приборке");
        assert rows[4].text.contains("Типы предупреждений") && title.text.startsWith("Радар");
        assert label.text.equals("Сигнал при превышении") && detail.visible;
        System.out.println("PASS compact Radar page, native value and single projection menu");
        until(()->Agent.instance.listener!=null && nav!=null && vehicle!=null);
        rows[0].press();
        assert rows[0].text.contains("Выкл.");
        until(()->Agent.instance.listener==null && nav==null && vehicle==null);
        rows[6].press();assert title.text.startsWith("Радар") && rows[0].text.contains("Выкл.");
        assert rows[6].text.endsWith("Вкл.");
        rows[6].press();assert rows[6].text.endsWith("Выкл.");
        rows[0].press();
        until(()->Agent.instance.listener!=null && nav!=null && vehicle!=null);
        System.out.println("PASS menu master switch removes and restores GPS, VW navigation and vehicle speed listeners");
        rows[1].press();
        assert !lastCell.visible && optionalCell.visible && rows[6].text.contains("Говорить «Камер нет»");
        assert rows[1].text.contains("Схема сигналов") && rows[1].text.contains("Звонкий");
        String voice=rows[0].text;
        rows[1].press();assert rows[1].text.contains("Акцент") && voice.equals(rows[0].text);
        rows[0].press();assert rows[1].text.contains("Акцент") && !voice.equals(rows[0].text);
        for(int i=0;i<3;i++)rows[0].press();
        rows[1].press();assert voice.equals(rows[0].text) && rows[1].text.contains("Звонкий");
        optionalCell.press();optionalCell.press();
        System.out.println("PASS eight sound controls without parked HUD trials");
        rows[6].press();assert rows[6].text.contains("Выкл.");
        rows[6].press();assert rows[6].text.contains("Вкл.");
        back();back();
        assert title.text.equals("Touareg+") && "Touareg+".equals(titles.get(item));
        assert icons==1 && Files.isRegularFile(Path.of("data/touareg-plus.png"));
        for(int id:new int[]{1,2,4,1}){
            skin=id;
            for(var icon:item.visualizationService.getVisualization(730).getIcons())
                assert icon.image.id==(id==1?2025:2026);
        }
        back();
        restored();
        assert Thread.getAllStackTraces().keySet().stream().filter(t->t.getName().equals("Dozor resident")).count()==1;
        Dash.stop=true;until(()->Agent.instance.listener==null && nav==null && vehicle==null);
        assert failure==null:failure;
        System.out.println("PASS early dashboard start plus Y5, one worker, one tile and live menu");
    }
    public static void main(String[] args)throws Exception{
        LiveTest t=new LiveTest();t.setup();
        try{
            t.mostFallback();t.sources();t.replaySensors();t.drive();t.alerts();
            java.io.File disk=new java.io.File("data").getCanonicalFile();
            Diagnostics diag=new Diagnostics(disk,new String[]{disk.toString()});
            diag.toggle();until(Diagnostics::active);
            try{t.road();t.early();}finally{diag.toggle();}
        }
        finally{if(t.failure!=null)t.failure.printStackTrace();}
    }
}
