package vwcn;

import java.io.*;
import java.lang.reflect.Field;
import java.util.*;
import de.vw.mib.asl.api.bap.observer.*;
import de.vw.mib.bap.mqbab2.generated.navsd.serializer.*;
import de.vw.mib.graphics.display.DisplayManager;
import de.vw.mib.display.DisplayManagementService;

class Log {
    static void log(String line){System.out.println(line);}
}
class Rebind {
    static de.vw.mib.asl.api.navigation.map.instrumentcluster.MapViewerClusterService mvc;
    static volatile int[] hold;
    static volatile DisplayManagementService holdSvc;
    static String applied="",DEFAULT_SEQ="33;vis1;rate10;st";
    static boolean stop;
    static final int CLUSTER_DISPLAY=4;
    static List<String> writes=new ArrayList<>();
    static DisplayManager dm(){return null;}
    static boolean rebind(String seq){
        writes.add(seq);
        if(seq.startsWith("unhold;"))hold=null;
        if(seq.startsWith("hold")){assert seq.startsWith("hold58,33;");hold=new int[]{58,33};}
        return true;
    }
}
public class ClusterPowerTest implements BAPValueObserverable {
    public void addObserver(BAPValueObserver v,Object o){}
    public void removeObserver(BAPValueObserver v){}
    static File rx=new File("test/tp_map_rx"),req=new File("test/vwcn_rebind");
    static File hidden=new File("test/tp_map_hidden"),top=new File("test/tp_map_top");
    static File diag=new File("test/c11_yandex_diag.dozor");
    static long now(){return System.currentTimeMillis();}
    static void set(Object o,Class<?> c,String name,Object value) throws Exception {
        Field f=c.getDeclaredField(name);f.setAccessible(true);f.set(o,value);
    }
    static void put(File file,int mode) throws Exception {
        try(FileOutputStream w=new FileOutputStream(file)){w.write('0'+mode);}
    }
    static MapViewAndOrientation_Status flag(boolean visible){
        MapViewAndOrientation_Status m=new MapViewAndOrientation_Status();
        m.mapVisibility=new MapViewAndOrientation_MapVisibility();
        m.mapVisibility.lvdsMapIsVisible=visible;return m;
    }
    static void tick(boolean vw){
        long n=now();ClusterPower.prepare(n);ClusterPower.tick(n,vw);
    }
    static final String hold="hold58,33;rate10;st;#1",back="unhold;33;vis1;rate10;st;#2";
    static void idle() throws Exception {
        int n=Rebind.writes.size();
        for(String s:new String[]{hold,back,"1"}){
            tick(true);assert ClusterPower.filter(s,req,now()).isEmpty();
            assert !ClusterPower.mayRepeat(now());tick(false);
            assert !top.exists() && !hidden.exists() && Rebind.hold==null;
        }
        assert Rebind.writes.size()==n;
    }
    static void primary(boolean vw,boolean cp,boolean allow) throws Exception {
        File lease=new File("test/touarego_native_map");
        RebindWatch.updatePrimaryDisplay(id->id==3?vw:id==4 && cp,lease,now());
        assert RebindWatch.canApply(hold)==allow;
        assert lease.exists()==(vw && !cp && ClusterPower.connected());
    }
    static void radio() throws Exception {
        primary(true,false,false);
        put(rx,1);tick(false);
        primary(false,false,true); // Radio/menu, no foreground smartphone layer.
        assert ClusterPower.filter(hold,req,now()).equals(hold);
        assert ClusterPower.filter("hold58;rate10;st;",req,now()).equals("");
        assert ClusterPower.sequence(hold).equals(hold);
        primary(true,true,true);
        primary(true,false,false);
        assert RebindWatch.canApply(back);
        primary(false,false,true);
        System.out.println("PASS background CarPlay over cluster map with radio on main, stock map exception unchanged");
    }
    static void perf()throws Exception{
        for(int i=0;i<2;i++){
            byte[] data=java.nio.file.Files.readAllBytes(new File("test/tp_perf_"+(i==0?"rx":"out")).toPath());
            byte[] b=Arrays.copyOf(data,384);
            String s=MapPerf.decode(i,b,data.length);
            assert s!=null;
            assert i==0?s.contains("frames=4 bytes=92 published=3 idrs=2 skipped=1") && s.contains("resumeMs=150"):
                s.contains("post=3 refresh=1 gap=260 g100=2 g250=1") && s.contains("firstMs=50 ageMs=90 ready=1025");
            assert MapPerf.decode(i,b,data.length-1)==null;
            b[1]='x';assert MapPerf.decode(i,b,data.length)==null;
        }
        assert ProcessLoad.parse(" 123 01:02:03 /bin/navStartup").equals(" navStartup=123/3723");
        assert ProcessLoad.parse("123 00:01:99 screen")==null && ProcessLoad.parse("1 01:00:00 unknown")==null;
        System.out.println("PASS native and Java performance schema, truncated records and CPU allowlist");
    }
    static void hiddenRepeat(ClusterVisibility v,ClusterPowerTest source) throws Exception {
        int[] calls={0};
        Rebind.holdSvc=(display,ids)->{assert display==4 && ids[0]==58 && ids.length==2 && ids[1]==33;calls[0]++;};
        set(null,RebindWatch.class,"registered",true);
        long start=now();
        RebindWatch.poll(start);
        RebindWatch.result(4,new int[]{33},start+50);
        v.bapValueChanged(source,flag(false),flag(true),null);tick(false);
        RebindWatch.poll(start+600);
        assert calls[0]==0;
        v.bapValueChanged(source,flag(true),flag(false),null);tick(false);
        RebindWatch.poll(start+900);
        assert calls[0]==0; // Keep the 500 ms minimum interval.
        RebindWatch.poll(start+1100);
        assert calls[0]==1;

        RebindWatch.result(4,new int[]{33},start+1200);
        v.bapValueChanged(source,flag(false),flag(true),null);tick(false);
        RebindWatch.poll(start+1700);
        RebindWatch.result(4,new int[]{58},start+1800);
        v.bapValueChanged(source,flag(true),flag(false),null);tick(false);
        RebindWatch.poll(start+2400);
        assert calls[0]==1; // The layer returned while hidden.
        System.out.println("PASS deferred cluster restore after a short hide, matching reply cancels it");
    }
    static void repeat() throws Exception {
        int[] calls={0};
        Rebind.holdSvc=(display,ids)->{assert display==4 && ids[0]==58 && ids.length==2 && ids[1]==33;calls[0]++;};
        set(null,RebindWatch.class,"registered",true); // Fake active DSI subscription
        long start=now();
        RebindWatch.poll(start);
        RebindWatch.result(4,new int[]{33},start+50);
        RebindWatch.poll(start+600);
        assert calls[0]==1;
        RebindWatch.result(4,new int[]{33},start+650);
        put(rx,0); // race: callback pending before the next one-second state refresh
        RebindWatch.poll(start+1200);
        assert calls[0]==1;
        System.out.println("PASS queued C11 fallback suppressed on stream end");
    }
    public static void main(String[] args)throws Exception {
        perf();
        ClusterVisibility v=new ClusterVisibility();
        ClusterPowerTest source=new ClusterPowerTest();
        set(v,ClusterVisibility.class,"source",source);
        set(null,ClusterPower.class,"observer",v);
        put(diag,1);put(req,1);
        v.bapValueChanged(source,flag(false),null,null);assert v.value(now())==-1;
        idle();assert Rebind.writes.isEmpty();
        v.bapValueChanged(source,flag(true),null,null);idle();
        put(rx,1);assert rx.setLastModified(now()-9000);idle();
        assert !dozor.Diagnostics.active() && !top.exists();
        set(v,ClusterVisibility.class,"source",source);
        set(null,ClusterPower.class,"observer",v);
        v.bapValueChanged(source,flag(true),null,null);
        radio();assert ClusterPower.connected();
        assert ClusterPower.filter(hold,req,now()).equals(hold);
        Rebind.rebind(ClusterPower.sequence(hold));ClusterPower.applied(hold);tick(false);
        assert Arrays.equals(Rebind.hold,new int[]{58,33});
        ClusterPower.tick(now()+2000,false);assert Rebind.writes.size()==1;
        ClusterPower.result(4,new int[]{58,33});ClusterPower.tick(now()+2200,false);
        assert ClusterPower.filter("hold58,33;rate10;st;#boot-repeat",req,now()).isEmpty();
        assert !top.exists() && Rebind.writes.size()==1;
        ClusterPower.result(4,new int[]{103,58});tick(false);
        assert !top.exists() && Rebind.writes.size()==1;
        ClusterPower.result(4,new int[]{58,33});
        for(int i=0;i<3;i++){
            v.bapValueChanged(source,flag(false),flag(true),null);
            assert !ClusterPower.mayRepeat(now());
            tick(false);
            assert hidden.exists() && !top.exists();
            assert ClusterPower.filter(hold+"0",req,now()).isEmpty();
            v.bapValueChanged(source,flag(true),flag(false),null);tick(false);
            assert !hidden.exists() && !top.exists();
            assert ClusterPower.filter(hold+"0",req,now()).equals(hold+"0");
        }
        assert Rebind.writes.size()==1;
        System.out.println("PASS three rapid BAP hide/show cycles with no visibility, rate or layout requests");
        hiddenRepeat(v,source);
        v.bapValueChanged(source,flag(false),flag(true),null);tick(false);
        assert hidden.exists() && Rebind.writes.size()==1;
        assert v.value(now()+180001)==-1;
        assert ClusterPower.sequence(back).equals("unhold;33;st");
        assert !ClusterPower.mayRepeat(now());
        put(rx,2);tick(false);assert ClusterPower.filter(hold,req,now()).isEmpty();
        put(rx,0);tick(false);
        assert Rebind.writes.size()==2 && Rebind.writes.get(1).equals("unhold;33;st");
        v.bapValueChanged(source,flag(true),null,null);idle();
        put(rx,1);tick(false);
        Rebind.rebind(hold);ClusterPower.applied(hold);tick(false);
        ClusterPower.result(4,new int[]{58,33});ClusterPower.tick(now()+2000,false);
        assert !top.exists();
        repeat();assert !ClusterPower.mayRepeat(now());
        tick(false);
        assert Rebind.writes.get(Rebind.writes.size()-1).equals("unhold;33;st");
        idle();
        put(rx,1);tick(false);primary(false,false,true);
        assert ClusterPower.filter(hold,req,now()).equals(hold);
        Rebind.rebind(ClusterPower.sequence(hold));ClusterPower.applied(hold);
        primary(true,false,false);tick(true);
        assert !ClusterPower.mayRepeat(now()) && ClusterPower.filter(back,req,now()).equals(back);
        Rebind.rebind(ClusterPower.sequence(back));ClusterPower.applied(back);
        assert Rebind.hold==null && Rebind.writes.get(Rebind.writes.size()-1).startsWith("unhold;33;");
        primary(false,false,true);tick(false);
        Rebind.rebind(ClusterPower.sequence(hold));ClusterPower.applied(hold);
        assert Arrays.equals(Rebind.hold,new int[]{58,33});
        put(rx,0);tick(false);assert Rebind.hold==null;
        assert Rebind.writes.get(Rebind.writes.size()-1).equals("unhold;33;st");
        System.out.println("PASS CarPlay and radio hold 58 over 33, VW and disconnect return to 33");
        int n=Rebind.writes.size();
        diag.delete();tick(false);ClusterPower.close();assert Rebind.writes.size()==n;
        System.out.println("PASS cold boot, stale files, BAP, OEM layer loss, hidden disconnect, reconnect and idle");
    }
}
