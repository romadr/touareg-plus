package dozor;

import java.lang.reflect.Method;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;
import org.dsi.ifc.carvehiclestates.*;
import org.dsi.ifc.global.*;
import vwcn.*;

/** Exercise the packaged guidance reader, mux, helper transport and stationary previews. */
public final class ProjectionTest extends LiveTest {
    static final Path state=Path.of("data/cluster_cp.state");
    static final Path radarState=Path.of("data/tp_cluster_demo_test");
    static String sample(int metres,int type){
        return "@cluster_cp\nsession_active:b:true\nroute_state:n:1\nsource_supports_rg:n:1\n"+
            "dist_to_maneuver:n:"+metres+"\nslot_0_iap_idx:n:7\nslot_0_type:n:"+type+
            "\nslot_0_road:s:Тестовая улица\nslot_0_driving_side:n:0\nslot_0_junction_type:n:0"+
            "\nslot_0_exit_angle:n:1000\nslot_0_junction_angles:s:-90,0,90\nslot_count:n:1\ncurrent_slot:n:0\n";
    }
    static void phone(String data)throws Exception{
        Files.writeString(state,data);
        CameraHud.phone(true);
    }
    static boolean logged(String s){return Log.lines.stream().anyMatch(l->l.contains(s));}
    void mapRoute()throws Exception{
        setup();
        RouteFixture.map(true);
        RouteFixture.active=true;
        CameraHud.phone(false);
        assert !RouteFixture.route() && Bridge.started==0;
        // The native publisher recovered after the boot file appeared.
        String packet=Files.readString(Path.of("data/native.state"));
        Files.writeString(state,packet);
        CameraHud.phone(false,false,true);
        long received=System.currentTimeMillis();
        var clusterTurn=CameraHud.clusterTurn(received);
        assert clusterTurn.clusterArrow()==(1<<17 | 2<<11 | 511) && clusterTurn.metres==140;
        assert CameraHud.clusterTurn(received+5001)==null;
        assert layout.length==1 && Bridge.started==0;
        phone(packet);
        until(()->layout.length==2 && logged("guidance type=2 "));
        assert distance==1400 && Bridge.started==1 && !RouteFixture.route();
        phone(packet.substring(0,packet.indexOf("snapshot_end:")));
        assert CameraHud.voiceStamp()<0 && !RouteFixture.route();
        phone(packet.replace("route_state:n:1","route_state:n:0"));
        until(()->layout.length==1 && Bridge.ended==1);
        RouteFixture.map(true);
        assert !RouteFixture.route();
        RouteFixture.map(false);
        assert RouteFixture.route();
        System.out.println("PASS cluster map, delayed native 140 m right turn on HUD, incomplete read, stop and release");
    }
    void dropouts(boolean original)throws Exception{
        setup();
        assert !RouteFixture.route();
        RouteFixture.active=true;
        assert RouteFixture.route();
        // Run 67. Same turn, slot zero, 460 m. The first empty read lands
        // during startup. No route or street data from the car.
        String first=sample(460,1).replace("idx:n:7","idx:n:0").replace("Тестовая улица","Тестовая");
        for(int i=0;i<4;i++){
            phone(first);
            Thread.sleep(350);
            for(int j=0;j<4;j++){
                phone(j==2?first.substring(0,first.indexOf("slot_count")):"");
                Thread.sleep(65);
            }
        }
        System.out.println("HUD gaps starts="+Bridge.started+" stops="+Bridge.ended+" overlays="+pictures);
        if(original){
            assert Bridge.started>=2 && Bridge.ended>=2 && pictures==0;
            System.out.println("PASS reproduced repeated cancellation before overlay in r26");
            return;
        }
        assert Bridge.started==1 && Bridge.ended==0 && pictures==1 && distance==4600;
        assert !RouteFixture.route();
        phone(sample(459,2));until(()->distance==4590);
        phone("");phone(first.substring(0,first.length()-1));
        assert !RouteFixture.route();
        assert Bridge.started==1 && pictures==1;
        phone("@cluster_cp\nsession_active:b:true\nroute_state:n:0\n");
        until(()->Bridge.ended==1 && layout.length==1);
        assert RouteFixture.route();
        phone("");Thread.sleep(120);assert Bridge.started==1;
        phone(first);until(()->layout.length==2);
        phone("@cluster_cp\nsession_active:b:false\n");
        until(()->Bridge.ended==2 && layout.length==1);
        phone(first);until(()->layout.length==2);
        phone(first.replace("route_state:n:1","route_state:n:2"));
        until(()->Bridge.ended==3 && layout.length==1);
        phone(first);until(()->layout.length==2);
        for(int i=0;i<27;i++){phone("");Thread.sleep(100);}
        until(()->Bridge.ended==4 && layout.length==1);
        assert Bridge.started==4;
        phone(first);until(()->layout.length==2);
        Files.delete(state);CameraHud.phone(true);
        until(()->Bridge.ended==5 && layout.length==1);
        phone(first);until(()->layout.length==2);
        phone("");CameraHud.live(44,205,60,"Камера");
        until(()->distance==2050);
        CameraHud.live(0,0,0,null);until(()->distance==4600);
        phone("");route=true;
        // The picture and the BAP publisher observe takeover on separate threads.
        until(()->layout.length==1 && radarSink==null && RouteFixture.route());
        Thread.sleep(150);route=false;phone("");
        assert Bridge.started==6 && Bridge.ended==5 && layout.length==1;
        CameraHud.clearLive();
        assert failure==null:failure;
        System.out.println("PASS one overlay across gaps, new turn, stop, disconnect, expiry, deletion, radar and VW priority");
    }
    void split()throws Exception{
        setup();
        String base="1,1,0,1,0,1,65,1,0,1,G"+AlertLimits.ALL+",1,1,0";
        Settings cfg=new Settings(base);
        CameraHud.configure(cfg,CameraApp.HUD_ADAPTIVE);
        phone(sample(180,2));
        until(()->layout.length==2 && distance==1800 && logged("guidance type=2 "));
        assert !logged("split turn=") && CameraHud.radarAvailable();
        CameraHud.live(44,405,60,"Камера");
        until(()->logged("sign=60") && "Камера 405 м".equals(Bridge.street));
        assert distance==1800 && Bridge.metres==180 && Bridge.descriptor;
        int pushed=Bridge.pushed.size();
        CameraHud.live(44,360,60,"Камера");
        until(()->"Камера 360 м".equals(Bridge.street));
        assert Bridge.pushed.size()==pushed;
        assert Log.lines.stream().filter(v->v.contains("split turn=")).count()==1;
        CameraHud.live(0,0,0,null);
        until(()->logged("sign=255") && "Тестовая".equals(Bridge.street));
        Thread.sleep(450);
        phone(sample(155,2));
        assert Log.lines.stream().filter(v->v.contains("guidance type=2 ")).count()==2;
        until(()->Log.lines.stream().filter(v->v.contains("guidance type=2 ")).count()==3);
        assert distance==1550;
        CameraHud.live(45,235,0,"Камера");
        until(()->logged("sign=0") && "Камера 235 м".equals(Bridge.street));
        phone("@cluster_cp\nsession_active:b:false\n");
        until(()->distance==-1 && logged("split turn=0 sign=0"));
        assert !Bridge.descriptor && "Камера 235 м".equals(Bridge.street);
        until(()->logged("radar tile=0 "));
        CameraHud.configure(cfg,CameraApp.HUD_SPLIT);
        CameraHud.live(44,165,80,"Камера");
        until(()->logged("split turn=0 sign=80") && "Камера 165 м".equals(Bridge.street));
        assert !Bridge.descriptor && distance==-1;
        phone(sample(55,1));until(()->distance==550 && Bridge.descriptor);
        CameraHud.live(0,0,0,null);
        until(()->"Тестовая".equals(Bridge.street));
        Thread.sleep(1650);
        assert !logged("radar tile=80 ") && pictures==1 && Bridge.started==1 && Bridge.ended==0;
        assert Log.lines.stream().filter(v->v.contains("guidance type=1 ")).count()==1;
        phone("@cluster_cp\nsession_active:b:false\n");
        until(()->distance==-1 && "".equals(Bridge.street) && logged("split turn=0 sign=255"));
        Thread.sleep(400);
        assert pictures==1 && layout.length==2 && Bridge.ended==0;
        CameraHud.live(50,90,60,"Камера");
        until(()->logged("split turn=0 sign=60") && "Камера 90 м".equals(Bridge.street));
        assert pictures==1 && Bridge.started==1 && distance==-1;
        long start=System.nanoTime();
        for(int i=0;i<5;i++){CameraHud.live(0,0,0,null);Thread.sleep(150);}
        until(()->Bridge.ended==1 && layout.length==1);
        long held=(System.nanoTime()-start)/1000000;
        assert held>=1450 && held<2100:held;
        phone(sample(40,1));until(()->layout.length==2 && distance==400);
        assert logged("stage=cached") && Bridge.started==2;
        CameraHud.live(55,45,60,"Камера");until(()->"Камера 45 м".equals(Bridge.street));
        route=true;
        until(()->layout.length==1 && radarSink==null);
        assert Bridge.ended==1;
        CameraHud.clearLive();route=false;
        assert failure==null:failure;
        System.out.println("PASS adaptive, fixed, distance clearing, resume, still one overlay, timer "+held+" ms, cached helper, VW takeover");
        Thread.sleep(150);
        Files.deleteIfExists(state);
        HudDemo demo=new HudDemo(new ClusterRadar(radarState.toFile()));
        startPreview(demo,1,System.currentTimeMillis(),-1);
        assert "Камера 600 м".equals(Bridge.street) && !Bridge.descriptor;
        long at=System.currentTimeMillis();
        demo.press(2);parked(1);demo.tick(at);
        until(()->distance==2700 && logged("sign=60") && "Камера 600 м".equals(Bridge.street));
        parked(1);demo.tick(at+4200);
        until(()->Bridge.street.startsWith("Тест ") && distance==2700);
        demo.close();
        until(()->layout.length==1 && radarSink==null);
        CameraHud.clearLive();
        assert failure==null:failure;
        System.out.println("PASS split parked radar and navigation previews");
    }
    void coldStart()throws Exception{
        setup();
        phone(sample(810,1));
        until(()->logged("stage=exec_return"));
        long start=System.nanoTime();
        phone(sample(790,2));
        until(()->distance==7900);
        long ms=(System.nanoTime()-start)/1000000;
        assert !logged("stage=first_ack") && layout.length==1;
        until(()->layout.length==2 && logged("guidance type=2 "));
        assert Bridge.started==1 && pictures==1 && !logged("guidance type=1 ");
        CameraHud.clearLive();
        until(()->Bridge.ended==1 && layout.length==1);
        System.out.println("PASS distance updated in "+ms+" ms during 1 s graphics stall, first frame uses latest turn");
    }
    void guidance()throws Exception{
        setup();
        phone(sample(299,255));phone(sample(299,1).replace("current_slot:n:0",""));
        phone(sample(299,1).replace("route_state:n:1","route_state:n:0"));
        for(int type:new int[]{3,5,11}){
            Files.writeString(state,sample(300,type));
            CameraHud.phone(true,true,true);
            assert CameraHud.clusterTurn(System.currentTimeMillis())==null && CameraHud.voiceTurn().type==type;
            assert Bridge.started==0;
        }
        Files.writeString(state,sample(1001,1));
        CameraHud.phone(true,true,true);
        assert CameraHud.clusterTurn(System.currentTimeMillis())==null && CameraHud.voiceTurn().metres==1001;
        assert Bridge.started==0;
        Files.writeString(state,sample(1000,1));
        CameraHud.phone(true,true,true);
        assert CameraHud.clusterTurn(System.currentTimeMillis()).metres==1000;
        if(Boolean.getBoolean("hudFault")){
            until(()->"Налево".equals(Bridge.street));
            assert layout.length==1 && distance==10000;
            CameraHud.clearLive();until(()->Bridge.ended==1);return;
        }
        until(()->layout.length==2 && logged("guidance type=1 "));
        assert distance==10000 && Bridge.street.equals("Тестовая");
        phone(sample(809,1).replace("Тестовая улица","\nslot_0_description:s:Берёзовый пер."));
        until(()->distance==8090 && "Берёзовый".equals(Bridge.street));
        CameraHud.live(42,2100,60,"Камера");
        until(()->distance==21000 && "Камера".equals(Bridge.street));
        CameraHud.live(42,2101,60,"Камера");
        until(()->distance==8090);
        CameraHud.live(42,485,60,"Камера");
        until(()->distance==4850 && logged("radar tile=60 "));
        phone(sample(300,2));Thread.sleep(170);assert distance==4850;
        assert CameraHud.radarAvailable();
        phone(sample(299,3));Thread.sleep(150);assert distance==4850;
        phone(sample(45,5));Thread.sleep(150);assert distance==4850;
        String pair=sample(299,1).replace("slot_count:n:1","slot_count:n:2")+
            "slot_1_iap_idx:n:8\nslot_1_type:n:2\nslot_1_junction_type:n:0\n";
        phone(pair);until(()->distance==2990 && logged("next=2"));
        assert !CameraHud.radarAvailable();
        phone(sample(180,30).replace("1000","-90"));until(()->distance==1800 && logged("exit=3 "));
        phone(sample(80,22)+"lane_active:b:true\nlane_count:n:2\nlane_guidance_showing:n:1\n"+
            "lane_0_pos:n:1\nlane_0_status:n:2\nlane_0_dir:n:-45\nlane_0_angles:s:-45,0\n"+
            "lane_1_pos:n:2\nlane_1_status:n:0\nlane_1_dir:n:0\nlane_1_angles:s:0\n");
        until(()->logged("lanes=2 arms=3") && distance==800);
        StringBuilder eight=new StringBuilder(sample(70,22)+"lane_active:b:true\nlane_count:n:8\n");
        for(int i=0;i<8;i++){
            String key="lane_"+i+"_";
            eight.append(key+"pos:n:"+i+"\n"+key+"status:n:"+(i<2?2:0)+"\n");
            eight.append(key+"dir:n:"+(i<2?-45:i==7?90:0)+"\n"+key+"angles:s:"+(i==1?"0":"")+"\n");
        }
        phone(eight.toString());until(()->logged("lanes=8 arms=3") && distance==700);
        phone(eight.toString().replace("lane_7_pos:n:7","lane_7_pos:n:-1").replace("maneuver:n:70","maneuver:n:60"));
        until(()->logged("type=22 exit=0 lanes=0 arms=3") && distance==600);
        assert pictures==1 && Bridge.started==1 && disposed==0;
        CameraHud.live(42,50,60,"Камера");
        phone(sample(515,2));until(()->distance==500);
        CameraHud.live(0,0,0,null);until(()->distance==5150 && logged("guidance type=2 "));
        Files.setLastModifiedTime(state,FileTime.fromMillis(System.currentTimeMillis()-6000));
        CameraHud.phone(true);until(()->Bridge.ended==1 && layout.length==1);
        phone(sample(10,1));until(()->layout.length==2);
        CameraHud.phone(false);until(()->Bridge.ended==2 && layout.length==1);
        phone(sample(180,2));until(()->layout.length==2);
        route=true;until(()->layout.length==1 && radarSink==null);
        assert Bridge.ended==2;
        CameraHud.clearLive();route=false;Files.delete(state);
        assert failure==null:failure;
        System.out.println("PASS 1001/1000 m, radar, 300/299, pair, circle, lanes, next turn, stale input, switch, VW priority");
    }
    void hudRecovery()throws Exception{
        setup();
        failSink=true;
        phone(sample(990,1));
        until(()->layout.length==1 && "Налево".equals(Bridge.street) && logged("hud=picture_retry"));
        failSink=false;
        long due=System.nanoTime()+8500000000L;
        while(layout.length==1 && System.nanoTime()<due){
            phone(sample(990,1));
            Thread.sleep(200);
        }
        assert layout.length==2 && pictures==1 && Bridge.started==1 && Bridge.ended==0;
        until(()->"Тестовая".equals(Bridge.street));
        Files.writeString(state,sample(1001,1));
        CameraHud.phone(true,true,true);
        until(()->layout.length==1 && Bridge.ended==1);
        assert CameraHud.clusterTurn(System.currentTimeMillis())==null && CameraHud.voiceTurn().metres==1001;
        CameraHud.clearLive();
        Files.delete(state);
        assert failure==null:failure;
        System.out.println("PASS HUD text survives missing picture, same turn recovers on confirmed sink, the arrow clears above 1 km");
    }
    private VehicleInput motion;
    private void parked(int gear){motion(gear,0);}
    private void motion(int gear,float kmh){
        var high=new DynamicVehicleInfoHighFrequent();
        high.speed=new CarBCSpeed();high.speed.state=1;high.speed.value=kmh;
        var mid=new DynamicVehicleInfoMidFrequent();mid.selector=gear;
        motion.updateDynamicVehicleInfoMidFrequent(mid,1);
        motion.updateDynamicVehicleInfoHighFrequent(high,1);
    }
    @Override public Object invoke(Object obj,Method m,Object[] args){
        String n=m.getName();
        if(obj instanceof DSICarVehicleStates && n.endsWith("Notification")){
            if(n.startsWith("set")){motion=(VehicleInput)args[1];parked(1);}
            else motion=null;
            return null;
        }
        return super.invoke(obj,m,args);
    }
    // Keep providing fresh parked samples and the resident's preview tick
    // while the host launches a cold graphics process. Freeze scenario time
    // so the first frame and its distance are still verified together.
    void startPreview(HudDemo demo,int kind,long at,int metres)throws Exception{
        demo.press(kind);demo.tick(at);
        long end=System.nanoTime()+4500000000L;
        while(layout.length!=2 && System.nanoTime()<end){
            Thread.sleep(100);
            assert motion!=null:demo.label(kind);
            parked(1);demo.tick(at);
        }
        assert layout.length==2;
        until(()->distance==(metres<0?-1:metres*10));
    }
    void previews()throws Exception{
        setup();
        HudDemo demo=new HudDemo(new ClusterRadar(radarState.toFile()));
        int old=Bridge.started,before=pictures;
        long at=System.currentTimeMillis();
        locked=true;demo.press(1);demo.tick(at);
        assert Bridge.started==old && demo.label(1).equals("Только в P");locked=false;
        startPreview(demo,1,at,600);
        assert Bridge.street.equals("Тест Камера"):Bridge.street;
        parked(1);demo.tick(at+700);until(()->distance==5000);
        int[] tiles={60,0,80,206,217,40,203};
        for(int i=0;i<tiles.length;i++){
            final String key="radar tile="+tiles[i]+" ";
            parked(1);demo.tick(at+4200*i+1400);
            until(()->logged(key) && distance==3000);
            parked(1);demo.tick(at+4200*i+3500);
            until(()->distance==300);
        }
        at+=29400;
        demo.press(2);
        int[] turns={1,23,50,30,22,3,4,12};
        for(int i=0;i<turns.length;i++){
            final String key="guidance type="+turns[i]+" ";
            parked(1);demo.tick(at+4200*i);until(()->logged(key) && distance==2700);
            parked(1);demo.tick(at+4200*i+2100);until(()->distance==900);
        }
        assert logged("type=22 exit=0 lanes=8 arms=0") && logged("type=3 exit=0 lanes=0 arms=0 next=2");
        assert pictures==before+1 && Bridge.started==old+1 && failure==null:failure;
        at+=33600;
        demo.tick(at);until(()->layout.length==1 && radarSink==null);
        assert motion==null && demo.label(2).equals("Запустить");
        Thread.sleep(150);
        startPreview(demo,2,at,270);
        parked(4);demo.tick(at+350);until(()->layout.length==1 && radarSink==null);
        assert motion==null && demo.label(2).equals("Только в P");
        Thread.sleep(150);
        startPreview(demo,1,at,600);
        demo.press(1);demo.tick(at+350);until(()->layout.length==1 && radarSink==null);
        assert motion==null;
        Thread.sleep(150);
        startPreview(demo,2,at,270);
        CameraHud.live(52,115,60,"Камера");
        demo.tick(at+350);
        until(()->distance==1150 && Bridge.street.equals("Камера"));
        demo.close();CameraHud.clearLive();until(()->layout.length==1 && radarSink==null);
        assert motion==null && failure==null:failure;
        System.out.println("PASS 7 radar examples, 8 maneuvers, countdown, one window, end, P guard, cancel and live preemption");
    }
    void clusterPreviews()throws Exception{
        setup();
        ClusterRadar output=new ClusterRadar(radarState.toFile());
        HudDemo demo=new HudDemo(output);
        int old=Bridge.started,before=pictures;
        long start=System.currentTimeMillis();
        try {
            locked=true;demo.press(HudDemo.CLUSTER);demo.tick(start);output.flush(start,0,0);
            assert !Files.exists(radarState) && demo.label(HudDemo.CLUSTER).equals("Только в P");
            locked=false;
            demo.press(HudDemo.CLUSTER);demo.tick(start);output.flush(start,0,0);
            int[] tiles={60,60,217,217,206,206};
            for(int i=0;i<tiles.length;i++){
                long at=start+4200*i;
                int arrow=(1<<17)|(new int[]{1,23,50,30,22,3}[i]<<11)|511,tile=tiles[i]+1;
                parked(1);demo.tick(at);output.flush(at,0,0);
                assert Files.readString(radarState).equals(arrow+" "+tile+" 1240 "+at+" 1860\n");
                assert demo.label(HudDemo.CLUSTER).equals("Стоп · "+(i+1)+"/6");
                at+=2800;
                parked(1);demo.tick(at);output.flush(at,0,0);
                assert Files.readString(radarState).equals(arrow+" "+tile+" 70 "+at+" 160\n");
                at+=700;
                parked(1);demo.tick(at);output.flush(at,0,0);
                assert !Files.exists(radarState);
            }
            long at=start+4200*tiles.length;
            demo.tick(at);output.flush(at,0,0);
            assert !Files.exists(radarState) && motion==null && demo.label(HudDemo.CLUSTER).equals("Запустить");

            at+=350;
            demo.press(HudDemo.CLUSTER);demo.tick(at);output.flush(at,0,0);
            assert Files.exists(radarState);
            demo.stopHud(); // Navigating away from the test UI must not interrupt it.
            parked(1);demo.tick(at+350);output.flush(at+350,0,0);
            assert Files.exists(radarState);
            parked(4);demo.tick(at+700);output.flush(at+700,0,0);
            assert !Files.exists(radarState) && motion==null && demo.label(HudDemo.CLUSTER).equals("Только в P");

            at+=1050;
            demo.press(HudDemo.CLUSTER);demo.tick(at);output.flush(at,0,0);
            assert Files.exists(radarState);
            motion(1,2);demo.tick(at+350);output.flush(at+350,0,0);
            assert !Files.exists(radarState) && motion==null && demo.label(HudDemo.CLUSTER).equals("Только в P");

            at+=700;
            demo.press(HudDemo.CLUSTER);demo.tick(at);output.flush(at,0,0);
            assert Files.exists(radarState);
            output.offer(80,240,at+350);
            parked(1);demo.tick(at+350);output.flush(at+350,0,0);
            assert Files.readString(radarState).equals("133631 61 1240 "+at+" 1860\n");
            demo.press(HudDemo.CLUSTER);demo.tick(at+700);output.flush(at+700,0,0);
            assert motion==null && demo.label(HudDemo.CLUSTER).equals("Запустить");
            assert Files.readString(radarState).equals("0 81 240 "+(at+700)+" 0\n");
            assert Bridge.started==old && pictures==before && failure==null:failure;
        }finally{demo.close();output.close();}
        System.out.println("PASS six Classic parked scenes, both sides, distance, empty frames, P guard, cancel and live restoration");
    }
    public static void main(String[] args)throws Exception{
        java.io.File disk=new java.io.File("data").getCanonicalFile();
        Diagnostics diag=new Diagnostics(disk,new String[]{disk.toString()});
        diag.toggle();until(Diagnostics::active);
        try{
        ProjectionTest t=new ProjectionTest();
        if(args.length>0 && args[0].equals("split")){t.split();return;}
        if(args.length>0 && args[0].equals("map")){t.mapRoute();return;}
        if(args.length>0 && args[0].equals("slow")){t.coldStart();return;}
        if(args.length>0 && args[0].equals("recovery")){t.hudRecovery();return;}
        if(args.length>0){t.dropouts(args[0].equals("r26"));return;}
        t.guidance();if(!Boolean.getBoolean("hudFault")){t.previews();t.clusterPreviews();}
        }finally{diag.toggle();}
    }
}
