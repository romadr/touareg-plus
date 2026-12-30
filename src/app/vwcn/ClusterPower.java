package vwcn;

import java.io.File;
import java.io.FileOutputStream;
import java.io.FileInputStream;
import de.vw.mib.graphics.display.DisplayManager;

/** Display 4 only. C11 serializes these actions with the native-map handoff. */
final class ClusterPower {
    private static final String HOLD="hold58,33;";
    private static final File RX=new File("/tmp/tp_map_rx");
    private static volatile long mapStamp;
    private static final int RX_MAX_AGE=3500;
    private static int session,changes,restores,denied;
    private static boolean diagnostics,wasLive;
    private static final File HIDDEN=new File("/tmp/tp_map_hidden");
    private static ClusterVisibility observer;
    private static long retry,report,loss;
    private static int last=-2,events;
    private static volatile int layer=-1;
    private static volatile long dualLayerAt;
    private static volatile int rate=-1;
    private static boolean hidden,primary;
    private static volatile long rateAt,askedAt,replyAt;
    private static volatile int wanted=-1;
    private static volatile String replied="unknown";
    private static long liveAt;

    private static void log(String s){if(dozor.Diagnostics.active())Log.log("TP25 "+s);}
    static void result(int display,int[] ids){
        if(display==4){
            layer=ids==null || ids.length==0?-1:ids[0];
            dualLayerAt=ids!=null && ids.length==2 && ids[0]==58 && ids[1]==33?
                System.currentTimeMillis():0;
        }
    }
    static void rate(int value){rate=value;rateAt=System.currentTimeMillis();}
    private static long age(long now,long then){return then>0 && now>=then?now-then:-1;}
    private static void request(int id,long now){
        wanted=id;askedAt=now;
        if(dozor.Diagnostics.active())log("layout request="+(id==58?"58,33":"33")+" sinceLiveMs="+age(now,liveAt));
    }
    // Called by the existing listener, including for rejected display requests.
    static void reply(int display,int[] ids,int rc,long now){
        if(display!=4 || !dozor.Diagnostics.active())return;
        String actual=CameraHud.describe(ids);
        if(rc==0){replied=actual;replyAt=now;}
        int target=wanted;
        long delay=age(now,askedAt);
        boolean match=rc==0 && ids!=null &&
            (ids.length==1 && ids[0]==target || target==58 && ids.length==2 && ids[0]==58 && ids[1]==33);
        log("layout reply="+actual+" rc="+rc+" wanted="+target+" match="+match+
            " afterRequestMs="+delay+" sinceLiveMs="+age(now,liveAt));
    }
    private static void layers(long now){
        int visible=-1,instance=-1;
        String cached="unknown";
        try{
            if(Rebind.mvc!=null){
                visible=Rebind.mvc.getMapViewerClusterVisibility()?1:0;
                instance=Rebind.mvc.getMapViewerClusterInstanceStatus();
            }
        }catch(Throwable unavailable){}
        try{
            DisplayManager dm=Rebind.dm();
            if(dm!=null)cached=CameraHud.describe(dm.getActiveDisplayables(4));
        }catch(Throwable unavailable){}
        log("layers rx="+session+" primary="+primary+" lvds="+last+
            " hold="+CameraHud.describe(Rebind.hold)+" cache="+cached+" reply="+replied+
            " replyAgeMs="+age(now,replyAt)+" vwVisible="+visible+" vwInstance="+instance+
            " rate="+rate+" rateAgeMs="+age(now,rateAt)+" changes="+changes+
            " handoffs="+restores+" rejected="+denied);
    }
    private static void lease(File f,boolean on){
        try{
            if(on){
                FileOutputStream w=new FileOutputStream(f);
                try{w.write(1);}finally{w.close();}
            }else if(f.exists() && !f.delete())if(dozor.Diagnostics.active())log("expire="+f.getName());
        }catch(Exception e){if(dozor.Diagnostics.active())log("lease="+f.getName()+" error="+e.getClass().getName());}
    }
    private static int visibility(long now){
        if(observer==null && now>=retry){
            retry=now+10000;
            try{
                ClusterVisibility sub=new ClusterVisibility();
                sub.open();observer=sub;
                if(dozor.Diagnostics.active())log("BAP 50/44 subscribed");
            }catch(Throwable unavailable){if(dozor.Diagnostics.active())log("BAP unavailable="+unavailable.getClass().getName());}
        }
        if(observer==null)return -1;
        int value=observer.value(now);
        if(diagnostics && events!=observer.events){
            events=observer.events;
            if(dozor.Diagnostics.active())log("BAP events="+events+" raw="+observer.raw+" lvds="+value+" error="+observer.error);
        }
        if(observer.error!=0){
            observer.close();observer=null;retry=now+5000;
            return -1;
        }
        return value;
    }
    private static boolean recent(File f,long now,long max){
        long t=f.lastModified();
        return t>0 && now>=t && now-t<=max;
    }
    // The BAP callback cannot wait for the display worker or touch the filesystem.
    // A paused receiver still has a map session and renews the same heartbeat.
    static boolean mapSession(long now){
        long stamp=mapStamp;
        return stamp>0 && now>=stamp && now-stamp<=RX_MAX_AGE;
    }
    private static int readSession(long now,boolean publish){
        int next=0;
        long stamp=0;
        try{
            stamp=RX.lastModified();
            if(stamp>0 && now>=stamp && now-stamp<=RX_MAX_AGE){
                FileInputStream in=new FileInputStream(RX);
                try{
                    int code=in.read();
                    next=code=='1'?1:code=='2'?2:0;
                }finally{in.close();}
            }
        }catch(Exception e){next=0;}
        if(publish)mapStamp=next==0?0:stamp;
        return next;
    }
    static void prepare(long now){
        int next=readSession(now,true);
        diagnostics=dozor.Diagnostics.active();
        if(session!=next){
            dualLayerAt=0;
            liveAt=next==1?now:0;
            if(dozor.Diagnostics.active())log("session="+next+" previous="+session+" hold="+(Rebind.hold!=null));
            session=next;report=0;
        }
    }
    static boolean connected(){return session!=0;}
    // Check the receiver again at the point of a possible display write.
    static boolean mayRepeat(long now){
        if(session!=1 || hidden || primary || readSession(now,false)!=1)return false;
        // A BAP change can arrive between one-second watcher polls.
        if(observer!=null && observer.value(now)==0)return false;
        if(diagnostics){changes++;request(58,now);}
        return true;
    }
    static String filter(String request,File source,long now){
        if(request.length()==0)return "";
        if(request.equals(Rebind.applied))return "";
        boolean back=request.startsWith("unhold;33;");
        if(!back && (hidden || observer!=null && observer.value(now)==0) &&
           session==1 && request.startsWith(HOLD) && recent(source,now,10000))
            return ""; // defer the initial bind until visible or expired
        if(session!=0 && readSession(System.currentTimeMillis(),false)==session &&
           (back?Rebind.hold!=null:session==1 && request.startsWith(HOLD) && recent(source,System.currentTimeMillis(),10000))){
            int[] held=Rebind.hold;
            long acknowledged=age(now,dualLayerAt);
            if(!back && !hidden && !primary && request.startsWith(HOLD+"rate10;st;#") &&
                    held!=null && held.length==2 && held[0]==58 && held[1]==33 &&
                    acknowledged>=0 && acknowledged<=3300){
                // Classic repeats the boot layout after frames start. A
                // recent exact acknowledgement already covers this retry.
                Rebind.applied=request;
                if(diagnostics)log("layout duplicate=58,33 afterAckMs="+acknowledged);
                return "";
            }
            if(diagnostics)log("layout queued="+(back?"33":"58,33")+" fileAgeMs="+age(now,source.lastModified()));
            return request;
        }
        // Consume requests left on disk, including stale releases and the C11 "1" shortcut.
        if(diagnostics)denied++;
        Rebind.applied=request;
        if(dozor.Diagnostics.active())log("ignored session="+session+" stale_or_unowned=true release="+back);
        return "";
    }
    private static void release(){
        // Only undo our own display-4 hold. Never replay a cached C11 FULL
        // command at boot, or on the next change of the stock navigation page.
        if(Rebind.hold!=null && Rebind.hold.length>0 && Rebind.hold[0]==58){
            request(33,System.currentTimeMillis());
            boolean released=command("unhold;33;st");
            if(dozor.Diagnostics.active()){
                restores++;
                log("handoff=unhold;33 ok="+released);
            }
            Rebind.hold=null;Rebind.holdSvc=null;
        }
        lease(HIDDEN,false);
        hidden=false;layer=-1;
        dualLayerAt=0;
    }
    static String sequence(String seq){
        // Keep the VW map underneath CarPlay until the stream releases it.
        if(seq.startsWith(HOLD)){
            request(58,System.currentTimeMillis());
            layer=-1;
            dualLayerAt=0;
            if(hidden)return HOLD+"st";
        }
        if(seq.startsWith("unhold;33;")){
            request(33,System.currentTimeMillis());
            if(hidden || session==2)return "unhold;33;st";
        }
        return seq;
    }
    static void applied(String seq){
        if(diagnostics)changes++;
        if(seq.startsWith("unhold;") || hidden){
            layer=-1;
        }
        if(dozor.Diagnostics.active())log("bind hidden="+hidden+" primary="+primary+" hold="+(Rebind.hold!=null));
    }
    private static boolean command(String seq){
        try{
            boolean ok=Rebind.rebind(seq);
            if(dozor.Diagnostics.active())log("request="+seq+" accepted="+ok);
            return ok;
        }catch(Throwable error){if(dozor.Diagnostics.active())log("request_failed="+error.getClass().getName());return false;}
    }
    static void tick(long now,boolean vw){
        try{
            if(!connected()){
                if(wasLive || Rebind.hold!=null){
                    release();wasLive=false;last=-2;report=0;
                }
                if(!diagnostics){
                    if(observer!=null){observer.close();observer=null;}
                    return;
                }
                // Passive baseline. No BAP writes, forced VW rate, native-map
                // leases, display holds or visibility commands without stream 111.
                int value=visibility(now);
                if(value!=last || primary!=vw || now>=report || now<report-5000){
                    last=value;primary=vw;report=now+5000;
                    layers(now);
                    if(dozor.Diagnostics.active())log("idle rx=0 primary="+vw+" lvds="+value+" cache="+cache()+
                        " rate="+rate+" hold="+(Rebind.hold!=null)+" changes="+changes+
                        " handoffs="+restores+" rejected="+denied);
                }
                return;
            }
            wasLive=true;
            int lvds=visibility(now);
            boolean edge=lvds!=last || primary!=vw;
            primary=vw;
            last=lvds;
            hidden=lvds==0;
            if(hidden || primary)dualLayerAt=0;
            lease(HIDDEN,hidden);
            int[] ids=Rebind.hold;
            boolean holding=ids!=null && ids.length>0 && ids[0]==58;
            // Observe the display only during diagnostics.
            int cache=diagnostics && holding?cache():-1;
            boolean top=diagnostics && session==1 && holding && !vw && !hidden &&
                (cache==58 || layer==58) && (cache<0 || cache==58) && (layer<0 || layer==58);
            // No raw video sampling in the public build.
            // Observe short view changes passively. Only the receiver's
            // existing four-second timer can pause the second phone stream.
            if(diagnostics && (edge || now>=report || now<report-5000)){
                report=now+5000;
                layers(now);
                if(dozor.Diagnostics.active())log("map lvds="+lvds+" primary="+vw+" hold="+holding+" response="+layer+
                    " cache="+cache+" top="+top+" rate="+rate+
                    " changes="+changes+" jvmFree="+Runtime.getRuntime().freeMemory());
            }
            loss=0;
        }catch(Throwable e){
            hidden=false;lease(HIDDEN,false);
            if(now>=loss){loss=now+10000;if(dozor.Diagnostics.active())log("map_error="+e.getClass().getName());}
        }
    }
    private static int cache(){
        try{
            DisplayManager dm=Rebind.dm();
            int[] active=dm==null?null:dm.getActiveDisplayables(4);
            if(active!=null && active.length>0)return active[0];
        }catch(Throwable noCache){}
        return -1;
    }
    static void close(){
        mapStamp=0;
        if(observer!=null)observer.close();
        observer=null;
        if(wasLive || Rebind.hold!=null)release();
        session=0;wasLive=false;last=-2;
    }
}
