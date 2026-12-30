package vwcn;

import de.vw.mib.asl.api.navigation.util.ASLNavigationUtilFactory;
import de.vw.mib.asl.internal.navigation.gateway.INavGateway;
import dozor.Resident;
import dozor.Settings;
import dozor.CameraApp;
import generated.de.vw.mib.asl.internal.ListManager;
import de.vw.mib.asl.framework.api.dsiproxy.DSIProxyFactory;
import org.dsi.ifc.komoview.*;

/** One owner for live HUD text, distance and the optional window. */
public final class CameraHud implements Runnable {
    private static final int FULL_RATE=10;
    private static final int MAX_TURN_METRES=1000;
    private static final int PICTURE_RETRY_MS=5000, PICTURE_RETRY_MAX_MS=30000;
    private static int sequence=64000;
    private static CameraHud current;
    // Queried by the CarPlay service on a different thread. Never take the
    // HUD lock or call back into VW from this getter.
    private static volatile CameraHud publisher;
    static boolean ownsRoute(){
        CameraHud h=publisher;
        if(h==null || h.cancelled || h.conflict || h.finished)return false;
        return h.reading.inTime(System.currentTimeMillis());
    }
    private static Reading radar,turn;
    private static Frame preview;
    private static int mode;
    private static final int HOLD_MS=1500;
    private long splitUntil;
    private static int received,gaps,held,expired,stops,retryPhase;
    private static long retryAt;
    private final int tag;
    private final long requested;
    private static long blockedAt;
    private CameraDisplay display;
    private dozor.HudWatch gfx;
    private volatile int shown=-1,back=-1;
    private volatile boolean cancelled,conflict,textOnly;
    private boolean overlay;

    private CameraHud(Frame next){
        reading=next;requested=next.at;tag=sequence;sequence+=2;
    }
    private volatile int[] original;
    static boolean base(int[] ids){return ids!=null && ids.length==1 && ids[0]==60;}
    boolean unchanged(int[] ids){return original!=null && base(ids);}
    int[] restoreIds(){return (int[])original.clone();}
    int[] overlayIds(){return new int[]{155,60};}
    boolean isOurLayout(int[] ids){
        return original!=null && ids!=null && ids.length==2 && ids[0]==155 && ids[1]==60;
    }
    static String describe(int[] ids){
        if(ids==null)return "unknown";
        if(ids.length==0)return "empty";
        String s=""+ids[0];
        for(int i=1;i<ids.length && i<8;i++)s+=","+ids[i];
        return s;
    }
    void result(int[] ids,int rc,int session) {
        if(session==tag)shown=rc==0 && isOurLayout(ids)?0:1;
        else if(session==tag+1)back=rc==0 && unchanged(ids)?0:1;
        else if(rc==0){
            conflict=true;
            if(dozor.Diagnostics.active())log("layout_other ids="+describe(ids)+" tag="+session);
        }
    }
    private static void log(String s){if(dozor.Diagnostics.active())Resident.report("hud="+s);}
    private static boolean idle(){
        INavGateway g=ASLNavigationUtilFactory.getNavigationUtilApi().getNavGateway();
        if(g==null || !g.isRgActiveValid() || g.isRgActive() || !g.isRgRouteCalculationStateValid())return false;
        int state=g.getRgRouteCalculationState();
        return state==0 || state==2;
    }
    private static RouteInfoElement empty(){
        RouteInfoElement e=new RouteInfoElement();
        e.destinationIndex=e.distance=-1;
        e.etaTimeFormat=2;
        e.trafficInfo=new TrafficInfo();
        e.signPostInfo="";
        e.maneuverDescriptor=new ManeuverElement[0];
        e.elementIconIDs=new int[0];
        e.pOIElementNames=new String[0];
        return e;
    }
    private int[] beforeOverlay(){
        int[] active=display.active();
        if(active==null && dozor.HudSource.map())active=new int[]{60};
        return active;
    }
    private void restoreSign(){
        try {
            if(overlay){
                for(int i=0;i<12 && shown<0 && !conflict;i++)Thread.sleep(50);
                for(int i=0;i<3 && back!=0 && !conflict;i++){
                    if(!isOurLayout(display.active()))break;
                    display.restore(tag+1);
                    for(int j=0;j<7 && back<0;j++)Thread.sleep(100);
                }
            }
        }catch(Throwable ignored){if(dozor.Diagnostics.active())log("release_error");}
    }
    private boolean releaseLayout() {
        if(!overlay)return true;
        if(!conflict && shown>=0 && unchanged(display.active())) {
            overlay=false;
            return true;
        }
        restoreSign();
        overlay=false;
        if(dozor.Diagnostics.active())log("return id="+tag+" back="+back+" active="+describe(display.active()));
        return !conflict && back==0 && unchanged(display.active());
    }

    private static final class Reading {
        final int id,tile,metres;
        final long at=System.currentTimeMillis();
        final long sourceStamp;
        final String caption,direction,geometry;
        private String speedTitle,alertTitle;
        final dozor.HudWatch.Park guard;
        Reading(int id,int metres,int tile,String caption,String direction,String geometry){
            this(id,metres,tile,caption,direction,geometry,null,0);
        }
        Reading(int id,int metres,int tile,String caption,String direction,String geometry,dozor.HudWatch.Park guard){
            this(id,metres,tile,caption,direction,geometry,guard,0);
        }
        Reading(int id,int metres,int tile,String caption,String direction,String geometry,dozor.HudWatch.Park guard,long stamp){
            this.guard=guard;
            sourceStamp=stamp;
            this.geometry=geometry;
            this.id=id;this.tile=tile;this.metres=metres;
            this.caption=HudText.fit(caption);
            this.direction=direction==null?null:HudText.fit(direction);
        }
        boolean inTime(long now){
            return now>=at && (sourceStamp==0 || now>=sourceStamp && now-sourceStamp<=PhoneTurn.MAX_AGE)
                && now-at<=(guard==null?2600:1050);
        }
        boolean fresh(long now){return inTime(now) && (guard==null || guard.ready());}
        String fallbackTitle(){
            if(direction!=null)return direction;
            if(tile<=0 || tile>160)return caption;
            if(speedTitle==null)speedTitle=HudText.speed(caption,tile);
            return speedTitle;
        }
        String alertTitle(){
            if(alertTitle==null)alertTitle=HudText.alert(caption,metres);
            return alertTitle;
        }
    }

    // One immutable selection for the independent text and graphics workers.
    // The timer retains layout only. Never renew a reading to bridge a pause.
    private static final class Frame {
        final Reading nav,alert;
        final int metres,tile,right;
        final long at,until;
        final String caption,geometry;
        final dozor.HudWatch.Park guard;
        Frame(Reading nav,Reading alert,boolean split,long until){
            this.nav=nav;this.alert=alert;this.until=until;
            Reading main=nav!=null?nav:alert;
            guard=main==null?null:main.guard;
            at=System.currentTimeMillis();
            geometry=nav==null?"":nav.geometry;
            tile=split?(nav==null?0:nav.tile):main.tile;
            right=split?(alert==null?255:alert.tile):-1;
            metres=nav!=null?nav.metres:alert!=null && mode==CameraApp.HUD_ALTERNATE?alert.metres:-1;
            caption=alert!=null && mode!=CameraApp.HUD_ALTERNATE?alert.alertTitle():main==null?"":main.caption;
        }
        boolean blank(){return nav==null && alert==null;}
        boolean inTime(long now){
            if(blank())return now>=at && now<until && until-now<=HOLD_MS;
            return (nav==null || nav.inTime(now)) && (alert==null || alert.inTime(now));
        }
        boolean fresh(long now){return inTime(now) && (guard==null || guard.ready());}
        String title(boolean fallback){
            if(!fallback || blank())return caption;
            return (nav!=null?nav:alert).fallbackTitle();
        }
        boolean samePicture(Frame f){
            return tile==f.tile && right==f.right && geometry.equals(f.geometry);
        }
        boolean sameTarget(Frame f){
            return samePicture(f) && (nav==null?f.nav==null:f.nav!=null && nav.id==f.nav.id)
                && (alert==null?f.alert==null:f.alert!=null && alert.id==f.alert.id);
        }
    }
    private volatile Frame reading;
    private Frame successor;

    public static synchronized void configure(Settings cfg,int selected){
        boolean changed=mode!=selected;
        mode=selected;
        if(!cfg.guidance)turn=null;
        if(!cfg.enabled || !cfg.hud)radar=null;
        if(changed)preview=null;
        if(current!=null && (changed || !cfg.guidance || !cfg.enabled || !cfg.hud)){
            current.splitUntil=0;
            select(false);
        }
    }
    public static synchronized void clearLive(){
        PhoneTurn.reset();retryPhase=0;
        voiceTurn=clusterTurn=null;radar=turn=null;preview=null;
        select(false);
        QnxHud.releaseCache();
    }
    public static synchronized void live(int id,int metres,int tile,String caption){
        live(id,metres,tile,caption,0);
    }
    public static synchronized void live(int id,int metres,int tile,String caption,int limit){
        if(caption!=null && limit>0 && limit<=200 && tile!=limit)caption=HudText.speed(caption,limit);
        radar=id==0 || metres<1 || metres>dozor.Detector.MAX_DISTANCE || caption==null?null:
            new Reading(id,metres,tile,caption,null,"");
        select();
    }
    private static PhoneTurn voiceTurn,clusterTurn;
    private static long clusterTurnAt;
    public static synchronized PhoneTurn clusterTurn(long now){
        return clusterTurn!=null && clusterTurn.type!=0 &&
            now>=clusterTurnAt && now-clusterTurnAt<=PhoneTurn.MAX_AGE ? clusterTurn:null;
    }
    public static synchronized PhoneTurn voiceTurn(){return voiceTurn;}
    public static synchronized long voiceStamp(){return PhoneTurn.changingSince>=0?0:PhoneTurn.gap?-1:PhoneTurn.lastStamp;}
    public static int phone(boolean enabled){return phone(enabled,false);}
    public static int phone(boolean enabled,boolean speech){return phone(enabled,speech,false);}
    public static synchronized int phone(boolean enabled,boolean speech,boolean cluster){
        PhoneTurn p=null;
        long now=System.currentTimeMillis();
        if(enabled || speech || cluster)try{p=PhoneTurn.read(now);}catch(Throwable unavailable){
            PhoneTurn.reset();
            PhoneTurn.failed(now,unavailable);
        }
        else PhoneTurn.reset();
        boolean visibleTurn=p!=null && p.metres<=MAX_TURN_METRES && !PhoneTurn.straight(p.type);
        if(!cluster)clusterTurn=null;
        else if(!PhoneTurn.gap){
            clusterTurn=visibleTurn?p:null;
            clusterTurnAt=PhoneTurn.lastStamp;
        }
        voiceTurn=speech && p!=null && p.type!=0?p:null;
        if(!enabled){if(turn!=null){turn=null;select(false);}return PhoneTurn.gap?55:350;}
        if(PhoneTurn.gap){
            gaps++;
            // Never advance the timestamp, launch from old data or wait on
            // the resident thread. Stagger retries against periodic writers.
            if(turn!=null && !turn.fresh(now)){expired++;turn=null;select();}
            if(current==null || current.cancelled || current.conflict)turn=null;
            if(turn!=null)held++;
            int wait=25+retryPhase;
            retryPhase=(retryPhase+1)%41;
            return wait;
        }
        retryPhase=0;
        if(p!=null)received++;
        else if(turn!=null)stops++;
        turn=!visibleTurn?null:
            new Reading(p.index,p.metres,p.type==0?-1:PhoneTurn.straight(p.next)?p.clusterArrow():p.tile,
                p.caption,p.direction,p.geometry,null,PhoneTurn.lastStamp);
        select();
        return 350;
    }
    public static synchronized void phoneStats(){
        if(received+gaps+stops==0)return;
        if(dozor.Diagnostics.active())log("phone received="+received+" gaps="+gaps+" held="+held+" expired="+expired+" cleared="+stops);
        received=gaps=held=expired=stops=0;
    }
    public static synchronized boolean demo(dozor.HudWatch.Park guard,int metres,int tile,String label,String data,int exampleDistance){
        if(guard==null || !guard.ready() || !idle() || !Y5.dozorHudFree())return false;
        if(current!=null && (current.reading.guard!=guard || current.cancelled || current.conflict))return false;
        if(data!=null){
            PhoneTurn p=PhoneTurn.parse(data+metres+"\n");
            if(p==null)return false;
            String title=HudText.demo(p.direction);
            Reading nav=new Reading(-1,metres,p.tile,title,title,p.geometry,guard);
            Reading example=mode==CameraApp.HUD_ALTERNATE || exampleDistance<=0?null:
                new Reading(-1,exampleDistance,60,"Камера",null,"",guard);
            preview=new Frame(nav,example,mode==CameraApp.HUD_SPLIT || example!=null,0);
        }else{
            Reading sign=new Reading(-1,metres,tile,mode==CameraApp.HUD_ALTERNATE?HudText.demo(label):label,null,"",guard);
            preview=new Frame(null,sign,mode==CameraApp.HUD_SPLIT,0);
        }
        select();
        if(current!=null && current.reading==preview && !current.cancelled)return true;
        preview=null;
        return false;
    }
    public static synchronized void stopDemo(dozor.HudWatch.Park guard){
        if(preview!=null && preview.guard==guard){preview=null;select();}
    }
    private static boolean nearTurn(){
        if(turn==null || turn.metres>=300 || turn.tile<0)return false;
        int type=(turn.tile>>11)&63;
        return type!=3 && type!=5 && type!=11;
    }
    // Audio fallback when VW, a close turn or a failed renderer owns the HUD.
    // A cold start may accept the first sign before its graphics worker starts.
    public static synchronized boolean radarAvailable(){
        long now=System.currentTimeMillis();
        if(mode==CameraApp.HUD_ALTERNATE && nearTurn() && turn.fresh(now))return false;
        CameraHud h=current;
        if(h!=null)return !h.finished && !h.cancelled && !h.conflict && !h.textOnly;
        if(now<retryAt && retryAt-now<=5000)return false;
        try{return idle() && Y5.dozorHudFree();}catch(Throwable unavailable){return false;}
    }
    private static void select(){select(true);}
    private static void select(boolean hold){
        long now=System.currentTimeMillis();
        if(turn!=null && !turn.fresh(now))turn=null;
        if(radar!=null && !radar.fresh(now))radar=null;
        CameraHud h=current;
        Reading nav=turn,alert=radar;
        if(mode==CameraApp.HUD_ALTERNATE){
            if(nearTurn())alert=null;
            else if(alert!=null)nav=null;
        }else if(nav!=null && nav.tile<0)nav=null; // No maneuver description yet.
        boolean pair=nav!=null && alert!=null;
        if(h!=null && mode==CameraApp.HUD_ADAPTIVE){
            if(pair || !hold)h.splitUntil=0;
            else if(h.reading.nav!=null && h.reading.alert!=null)h.splitUntil=now+HOLD_MS;
        }
        Frame next=null;
        if(nav!=null || alert!=null){
            preview=null;
            long until=h!=null && mode==CameraApp.HUD_ADAPTIVE && now<h.splitUntil &&
                h.splitUntil-now<=HOLD_MS?h.splitUntil:0;
            next=new Frame(nav,alert,mode==CameraApp.HUD_SPLIT || pair || until!=0,until);
        }else if(preview!=null && preview.fresh(now))next=preview;
        else{
            preview=null;
            if(hold && h!=null && !h.cancelled && !h.finished && h.reading.guard==null){
                Frame old=h.reading;
                if(!old.blank())next=new Frame(null,null,true,now+HOLD_MS);
                else if(old.inTime(now))next=old;
            }
        }
        if(h==null){
            if(next!=null)launch(next);
        }else if(next==null || h.cancelled || h.finished || h.reading.guard!=next.guard ||
                 (next.guard==null && !next.blank() && h.textOnly && next.tile>=0 && !h.reading.sameTarget(next))){
            h.successor=next;h.cancelled=true;
        }else h.reading=next;
    }
    private static String owner(Frame r){
        return r.guard!=null?"demo":r.nav!=null?"phone":r.alert!=null?"radar":"hold";
    }
    private static void blocked(Frame r,String why,long now){
        if(!dozor.Diagnostics.active() || blockedAt>0 && now>=blockedAt && now-blockedAt<3000)return;
        blockedAt=now;
        log("blocked owner="+owner(r)+" reason="+why);
    }
    private static void launch(Frame next){
        long now=System.currentTimeMillis();
        if(next.blank() || !next.fresh(now))return;
        if(now<retryAt && retryAt-now<=5000){blocked(next,"retry",now);return;}
        try{
            if(!idle()){blocked(next,"vw_navigation",now);return;}
            if(!Y5.dozorHudFree()){blocked(next,"busy",now);return;}
            CameraHud h=new CameraHud(next);
            if(dozor.Diagnostics.active())log("launch id="+h.tag+" owner="+owner(next)+" queuedMs="+(now-next.at));
            Thread worker=new Thread(h,"Touareg HUD");
            worker.setDaemon(true);worker.setPriority(Thread.MIN_PRIORITY);
            current=h;
            worker.start();
        }catch(Throwable failure){current=null;retryAt=now+5000;blocked(next,"service_error",now);}
    }
    private boolean liveAllowed(){
        if(cancelled || conflict)return false;
        long now=System.currentTimeMillis();
        Frame f=reading;
        if(!f.inTime(now) || f.until!=0 && now>=f.until){
            synchronized(CameraHud.class){
                if(current==this && !cancelled && reading==f)select();
            }
        }
        return !cancelled && !conflict && reading.fresh(System.currentTimeMillis()) && idle() && Y5.dozorHudFree();
    }
    private RouteInfoElement[] routeInfo(Frame r,String title){
        int metres=r.metres;
        RouteInfoElement a=empty(),b=empty();
        b.routeInfoElementType=DSIKOMOView.ROUTEINFOELEMENTTYPE_RIE_MANEUVER;
        b.streetIconID=b.exitIconId=-1;
        b.prio1EventText=b.trafficDelayText="";
        b.turnToStreet=title;
        if(metres<0){
            a.distanceToManeuver=b.distanceToManeuver=b.distanceToElement=b.distanceUnit=b.decimalMark="";
            return new RouteInfoElement[]{a,b};
        }
        b.distance=metres*10;
        boolean km=metres>=1000;
        b.distanceFormat=km?DSIKOMOView.DISTANCEFORMAT_KILOMETER:DSIKOMOView.DISTANCEFORMAT_METER;
        b.distanceUnit=km?"км":"м";b.decimalMark=",";
        int tenth=(metres+50)/100;
        String label=km?tenth/10+","+(tenth%10)+" км":metres+" м";
        a.distanceToManeuver=b.distanceToManeuver=b.distanceToElement=label;
        return new RouteInfoElement[]{a,b};
    }
    private void traceDistance(Frame r){
        if(!dozor.Diagnostics.active())return;
        long now=System.currentTimeMillis();
        long stamp=r.nav==null?0:r.nav.sourceStamp;
        log("distance id="+tag+" owner="+owner(r)+" m="+r.metres+" tile="+r.tile+
            " queueMs="+(now-r.at)+" sourceAgeMs="+(stamp>0?now-stamp:-1));
    }
    private QnxHud sign;
    private int sent;
    private boolean attachSign() throws Exception {
        if(!graphicsAllowed())return false;
        display.open();
        int[] ids=beforeOverlay();
        if(!base(ids) || ids.length!=1)return false;
        original=(int[])ids.clone();
        display.probeWindow();
        display.requestRate();
        // Overlap extraction and permissions with the asynchronous VW
        // replies. Launch Screen only after the owner and rate checks.
        sign=new QnxHud(tag);
        sign.prepare();
        for(int i=0;i<8 && !display.probeDone() && graphicsAllowed();i++)Thread.sleep(40);
        if(!display.probeDone() || display.windowBusy(tag))return false;
        // The owner already owns the caption and distance. Never manufacture
        // a turn, raise the frame rate, or select an unconfirmed graphics sink.
        for(int i=0;i<16;i++){
            if(!graphicsAllowed() || gfx.unavailable())return false;
            if(gfx.full()){
                if(display.rate()!=FULL_RATE)readRate();
                if(display.rate()==FULL_RATE)break;
            }
            Thread.sleep(50);
        }
        if(!gfx.full() || display.rate()!=FULL_RATE || !graphicsAllowed())return false;
        if(!unchanged(beforeOverlay()) || !sign.start())return false;
        // Every frame is acknowledged. Prime three buffers with the newest
        // reading and recheck the owner before making any layer visible.
        for(int i=0;i<3;i++){
            Frame initial=reading;
            if(initial.tile<0 || !graphicsAllowed() || !gfx.full() || !unchanged(beforeOverlay()) || !sign.frame(sent,initial.tile,initial.right,initial.geometry))return false;
            sent++;
            if(i<2)Thread.sleep(70);
        }
        if(dozor.Diagnostics.active())log("primed id="+tag+" frames="+sent);
        if(!readRate() || display.rate()!=FULL_RATE || !gfx.full() ||
           !graphicsAllowed() || !unchanged(beforeOverlay()))return false;
        overlay=true;
        display.overlay(tag);
        for(int i=0;i<12 && shown<0 && graphicsAllowed();i++)Thread.sleep(40);
        return shown==0 && graphicsAllowed() && gfx.full() && isOurLayout(display.active());
    }
    private void detachSign(){
        try{
            if(overlay && !releaseLayout())conflict=true;
        }catch(Throwable failure){conflict=true;}
        if(sign!=null){sign.finish();sign=null;}
        display.close();
        if(gfx!=null){gfx.close();gfx=null;}
        if(dozor.Diagnostics.active())log("live_end id="+tag+" posts="+sent+" conflict="+conflict);
    }
    // Keep all graphics operations on one worker. Text and live distance
    // must continue while QNX starts the helper, waits for a frame or exits.
    private volatile boolean finished;
    private boolean graphicsAllowed(){
        return !finished && reading.tile>=0 && liveAllowed();
    }
    private boolean streamPicture() throws Exception {
        Frame prior=null;
        int ticks=0;
        while(graphicsAllowed()){
            Frame m=reading;
            if(m.tile<0)break;
            if(!gfx.full() || !isOurLayout(display.active()))return false;
            if(prior==null || !prior.samePicture(m) || ++ticks%2==0){
                if(!sign.frame(sent,m.tile,m.right,m.geometry))return false;
                if(dozor.Diagnostics.active() && prior!=null && !prior.samePicture(m))
                    log("change id="+tag+" owner="+owner(m)+" ackMs="+(System.currentTimeMillis()-m.at));
                sent++;
            }
            prior=m;
            Thread.sleep(100);
        }
        return true;
    }
    private void render() throws InterruptedException {
        int retry=PICTURE_RETRY_MS;
        while(!finished && liveAllowed()){
            if(reading.tile<0 || reading.blank()){Thread.sleep(60);continue;}
            long start=System.currentTimeMillis();
            display=new CameraDisplay(this);
            shown=back=-1;sent=0;
            gfx=new dozor.HudWatch();
            boolean lost=false;
            try{
                gfx.open();
                boolean picture=attachSign();
                if(dozor.Diagnostics.active()){
                    long now=System.currentTimeMillis();
                    log("live id="+tag+" tile="+reading.tile+" picture="+picture+" owner="+owner(reading)+
                        " setupMs="+(now-start)+" sessionMs="+(now-requested)+" rate="+display.rate()+" shown="+shown);
                }
                if(picture){
                    textOnly=false;
                    lost=!streamPicture();
                    if(sent>=50)retry=PICTURE_RETRY_MS;
                }else lost=graphicsAllowed();
            }catch(InterruptedException stopped){throw stopped;}
            catch(Exception failure){
                lost=true;
                log("picture_error id="+tag+" type="+failure.getClass().getName());
            }finally{
                if(lost)textOnly=true;
                detachSign();
            }
            if(lost){
                if(reading.guard!=null || finished || cancelled || conflict)return;
                log("picture_retry id="+tag+" delayMs="+retry);
                // Stay with the live text session. A cancelled owner exits
                // promptly without polling display services during backoff.
                for(int waited=0;waited<retry && !finished && !cancelled && !conflict;waited+=200){
                    Thread.sleep(200);
                }
                retry=Math.min(PICTURE_RETRY_MAX_MS,retry*2);
            }
        }
    }
    private Thread startGraphics(){
        Thread t=new Thread(new Runnable(){
            public void run(){
                try{render();}
                catch(Throwable failure){
                    textOnly=true;
                    if(dozor.Diagnostics.active())log("live_error id="+tag+" type="+failure.getClass().getName());
                }
            }
        },"Touareg HUD picture");
        t.setDaemon(true);t.setPriority(Thread.MIN_PRIORITY);t.start();
        return t;
    }
    // P2869 validates BAP distance only with a maneuver descriptor. Clear
    // both lists as Bridge.deactivate does, without ending route guidance.
    private static final Object[] NO_MANEUVER=new Object[0];
    private static void distance(Bridge b,int metres,boolean restore){
        if(metres<0){
            ListManager.getGenericASLList(751).updateList(NO_MANEUVER);
            ListManager.getGenericASLList(838).updateList(NO_MANEUVER);
            b.pushDistance(0,0,0);
        }else{
            if(restore)b.pushManeuver(0,0);
            b.pushDistance(metres,0,0);
        }
    }
    public void run(){
        Bridge b=null;
        DSIKOMOView view=null;
        boolean wrote=false,requested=false;
        Thread graphics=null;
        try{
            if(!liveAllowed())return;
            try{view=(DSIKOMOView)DSIProxyFactory.getDSIProxyAPI().getDSIProxy()
                .getService(null,DSIKOMOView.class,DSIKOMOView.INSTANCEID_HUD);}
            catch(Throwable unavailable){}
            b=new Bridge();
            if(!liveAllowed())return;
            Frame last=reading;
            publisher=this;
            wrote=true;
            distance(b,last.metres,true);
            traceDistance(last);
            if(!liveAllowed())return;
            b.activate();
            if(!liveAllowed())return;
            b.pushTurnTo(last.caption,"");
            if(!liveAllowed())return;
            if(view!=null)try{requested=true;view.setRouteInfo(routeInfo(last,last.caption));}
                catch(Throwable ignored){}
            try{graphics=startGraphics();}catch(Throwable unavailable){textOnly=true;}
            String caption=last.caption;
            while(liveAllowed()){
                Frame m=reading;
                String title=m.title(textOnly);
                if(m.metres!=last.metres || !title.equals(caption)){
                    if(m.metres!=last.metres)distance(b,m.metres,last.metres<0);
                    traceDistance(m);
                    if(!liveAllowed())return;
                    if(!title.equals(caption))b.pushTurnTo(title,"");
                    if(!liveAllowed())return;
                    if(view!=null)try{requested=true;view.setRouteInfo(routeInfo(m,title));}
                        catch(Throwable ignored){}
                    caption=title;
                }
                last=m;
                Thread.sleep(100);
            }
        }catch(Throwable failed){
            retryAt=System.currentTimeMillis()+5000;
            if(dozor.Diagnostics.active())log("publish_error id="+tag+" type="+failed.getClass().getName());
        }
        finally{
            finished=true;
            if(publisher==this)publisher=null;
            // Do not hand the layout to a successor until the old layer is gone.
            if(graphics!=null)while(graphics.isAlive()){
                try{graphics.join(100);}catch(InterruptedException ignored){}
            }
            if(requested)try{if(!conflict && idle() && Y5.dozorHudFree())view.setRouteInfo(new RouteInfoElement[]{empty(),empty()});}
                catch(Throwable ignored){}
            if(wrote)try{if(!conflict && idle() && Y5.dozorHudFree())b.deactivate("Dozor");}catch(Throwable ignored){}
            synchronized(CameraHud.class){
                if(current==this){
                    current=null;
                    if(successor!=null && !conflict)try{launch(successor);}catch(Throwable unavailable){}
                }
            }
        }
    }
    private boolean readRate() throws Exception {
        display.requestRate();
        for(int i=0;i<10 && display.rate()<0 && liveAllowed();i++)Thread.sleep(40);
        return display.rate()>=0;
    }
}
