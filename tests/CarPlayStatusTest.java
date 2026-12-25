package vwcn;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import de.vw.mib.asl.api.bap.observer.BAPValueObserver;
import de.vw.mib.asl.api.bap.observer.BAPValueObserverable;
import de.vw.mib.bap.mqbab2.generated.navsd.serializer.InfoStates_Status;

/** Drive the packaged BAP and WLAN callbacks without opening any services. */
public final class CarPlayStatusTest {
    static Field field(Object owner,String name)throws Exception{
        Field f=owner.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }
    static void info()throws Exception{
        Y5Trace trace=new Y5Trace();
        BAPValueObserverable source=new BAPValueObserverable(){
            public void addObserver(BAPValueObserver o,Object data){}
            public void removeObserver(BAPValueObserver o){}
        };
        InfoStates_Status message=new InfoStates_Status();
        message.states=6;
        trace.bapValueChanged(source,message,null,null);
        assert CarPlayWindow.lastInfo==-1;
        int[] ids=(int[])field(trace,"ids").get(trace);
        BAPValueObserverable[] sources=(BAPValueObserverable[])field(trace,"sources").get(trace);
        for(int i=0;i<ids.length;i++)if(ids[i]==38)sources[i]=source;
        for(int value:new int[]{6,0,3,6}){
            message.states=value;
            trace.bapValueChanged(source,message,null,null);
            assert CarPlayWindow.lastInfo==value && message.states==value;
            assert CarPlayWindow.lastGuidance==-1;
        }
    }
    static void mapRoute()throws Exception{
        // P2869 run 4: map already present, three starts before any HUD data.
        Path rx=Path.of("data/tp_map_rx");
        assert !CameraHud.ownsRoute();
        RouteFixture.active=true;
        assert RouteFixture.route();
        for(String mode:new String[]{"1","2","1"}){
            Files.writeString(rx,mode);
            long now=System.currentTimeMillis();
            ClusterPower.prepare(now);
            assert ClusterPower.mapSession(now);
            assert !ClusterPower.mapSession(now+4000) && !ClusterPower.mapSession(now-4000);
            assert !RouteFixture.route() && CarPlayWindow.lastGuidance==2;
            RouteFixture.active=false;
            assert !RouteFixture.route() && CarPlayWindow.lastGuidance==0;
            RouteFixture.active=true;
        }
        for(String off:new String[]{"0","?","","1"}){
            Files.writeString(rx,off);
            if(off.equals("1"))assert rx.toFile().setLastModified(System.currentTimeMillis()-5000);
            ClusterPower.prepare(System.currentTimeMillis());
            assert RouteFixture.route();
        }
        Files.writeString(rx,"1");
        ClusterPower.prepare(System.currentTimeMillis());
        assert !RouteFixture.route();
        Files.delete(rx);
        ClusterPower.prepare(System.currentTimeMillis());
        assert RouteFixture.route();
        System.out.println("PASS CarPlay map before first HUD cue, pause, stop, expiry and disconnect");
    }
    static void wlan()throws Exception{
        Y5Wifi wifi=new Y5Wifi();
        wifi.updateFiveGHzAllowed(true,1);
        wifi.updateFiveGHzStatus(1,1);
        long start=System.currentTimeMillis();
        field(wifi,"sent").set(wifi,"RUS");
        field(wifi,"started").setLong(wifi,start);
        field(wifi,"waiting").setBoolean(wifi,true);
        wifi.report(start);
        assert WlanCadence.interval("RUS")==5000;
        wifi.responseSetCurrentCountry(0);
        wifi.report(start+5000);
        assert WlanCadence.interval("RUS")==12000;
        assert WlanCadence.interval(null)==5000 && WlanCadence.interval("KAZ")==5000;
        wifi.updateFiveGHzAllowed(false,1);
        wifi.report(start+17000);
        assert WlanCadence.interval("RUS")==5000;
        for(int i=0;i<6;i++){
            WlanCadence.sample("RUS",i==0?-1:0,i==1?0:1,i==2?0:1,i==3,i==4,i==5);
            assert WlanCadence.interval("RUS")==5000;
        }
    }
    static void packets()throws Exception{
        QnxHud hud=new QnxHud(1);
        java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream();
        field(hud,"output").set(hud,out);
        Field input=field(hud,"input");
        for(int i=0;i<3;i++){
            byte[] replies=("ready\nok "+i+"\n").getBytes("US-ASCII");
            input.set(hud,new java.io.ByteArrayInputStream(replies){
                public int available(){return Math.min(4,super.available());}
                public int read(){throw new AssertionError("single-byte read");}
            });
            assert hud.frame(i,i==0?1:2,-1,i==0?"\u0102\u0304":"");
        }
        assert java.util.Arrays.equals(out.toByteArray(),new byte[]{
            'T',0,0,1,2,1,2,3,4,'T',0,0,2,0,'F'});
        input.set(hud,new java.io.ByteArrayInputStream("ok 5\n".getBytes("US-ASCII")));
        try{hud.frame(3,2,-1,"");throw new AssertionError("out-of-order ack");}
        catch(java.io.IOException expected){}
        System.out.println("PASS fragmented HUD replies, exact frame lengths, repeat and wrong ack");
    }
    public static void main(String[] args)throws Exception{
        info();
        mapRoute();
        wlan();
        packets();
        System.out.println("PASS passive BAP 38 observations, WLAN response and country cadence");
    }
}
