package dozor;

import java.io.File;

/** Dashboard and Y5 share one event-driven background worker. */
public final class Resident implements Runnable,CameraApp.Output,Detector.Projection,Cadence.TimedPlayer {
    static final File HOME=new File("/mnt/ota/modkit/touareg_dozor/v1");
    private static boolean started;
    private static long last;
    final Announcement audio;
    private final Cadence.Rhythm signals=new Cadence.Rhythm();
    public Cadence.Rhythm rhythm(){return signals;}
    public void playTone(String clips,int volume,long now){audio.tone(clips,volume,now,signals);}
    public boolean freeForTone(){return !audio.playing();}
    public boolean radarAvailable(){return vwcn.CameraHud.radarAvailable();}
    private final NavSpeech prompts=new NavSpeech();
    private VehicleInput speechCar;
    private LiveFeed speechFeed;
    private long retrySpeed;
    final StartStop startStop;
    private volatile Inputs inputs;
    private CameraDB.Load active;
    private boolean idleReported;
    private final vwcn.CarPlayWindow phoneWindow=new vwcn.CarPlayWindow();
    final File root;
    final TripLog log;
    final Diagnostics diag;
    private final ClusterRadar clusterRadar;
    volatile CameraApp app;
    private volatile Detector.Event event;
    private volatile long eventTime;
    private volatile Grid grid;

    public static synchronized void pulse() {
        if (started) return;
        long now=System.currentTimeMillis();
        if (last!=0 && now>=last && now-last<10000) return;
        last=now;
        Thread t=new Thread(new Resident(HOME,new TripLog()),"Dozor resident");
        t.setPriority(Thread.MIN_PRIORITY);
        t.setDaemon(true);
        t.start();
        started=true;
    }
    Resident(File folder,TripLog logger) {
        root=folder; log=logger; diag=new Diagnostics(Diagnostics.preferences(folder)); startStop=new StartStop(folder); audio=new Announcement(new File(root,"pcm-v6"),log);
        clusterRadar=new ClusterRadar(folder.equals(HOME)?new File("/tmp/tp_cluster_radar"):new File(folder,"tp_cluster_radar"));
        demos=new HudDemo(clusterRadar);
    }
    public static void report(String s) {
        try { if(dozor.Diagnostics.active())vwcn.Log.log("DZ1 resident "+s); } catch(Throwable unused) {}
    }
    final HudDemo demos;
    public void demoPress(int which){demos.press(which);}
    public String demoLabel(int which){return demos.label(which);}
    public void stopDemo(){demos.stopHud();}
    public static boolean menuAllowed(){
        try{return !de.vw.mib.asl.api.system.ASLSystemFactory.getSystemApi()
                .getDriverDistractionPreventionService().isDriverDistractionPreventionRequired();}
        catch(Throwable unavailable){return false;}
    }
    private boolean initialize() throws java.io.IOException {
        if(!new File(root,"READY").isFile())return false;
        app=new CameraApp(root,this);diag.restore();
        vwcn.CameraHud.configure(app.settings(),app.hudMode());
        long max=Runtime.getRuntime().maxMemory();
        if(dozor.Diagnostics.active())report("menu_start freeKiB="+CameraDB.available()/1024+" maxKiB="+(max>0?String.valueOf(max/1024):"unknown"));
        return true;
    }
    // Default diagnostics omit coordinates and camera IDs.
    private long measuredAt=-1,phoneReport=-1,firstMove=-1,elapsed,maxMs;
    private long fixReport=-1;
    private int fixes,direct,nav,poll,car,motion,decisions,pairs;
    private void measured(LiveFeed.Fix fix,long now){
        if(Diagnostics.replay()){
            Detector.Event target=app.displayed();
            Diagnostics.replay("fix t="+fix.at+" stamp="+fix.stamp+" source="+fix.source+
                " y="+fix.y+" x="+fix.x+" state="+fix.state+" used="+fix.used+" hdop="+fix.hdop+
                " spread="+fix.spread+" kmh="+fix.speed+" vw="+fix.vehicleSpeed+
                " forward="+fix.forwardGear+" reverse="+fix.backward+" motion="+app.motionReason()+
                " target="+(target==null?0:target.id)+" m="+(target==null?0:target.distance)+
                " turn_deg="+(fix.projected?(float)fix.turn:Float.NaN));
        }
        if(fix.source==LiveFeed.GPS)direct++;
        else if(fix.source==LiveFeed.NAV)nav++;
        else poll++;
        if(fix.vehicleSpeed && !fix.backward)car++;
        if(app.hasMotion()){
            motion++;
            if(firstMove<0 && app.database().count>0)firstMove=now;
            if(event!=null && event.id!=0){decisions++;if(event.next!=null)pairs++;}
        }
        long took=Math.max(0,System.currentTimeMillis()-now);
        elapsed+=took;maxMs=Math.max(took,maxMs);fixes++;
        if(log.enabled() && (fixReport<0 || now<fixReport || now-fixReport>=900)){
            fixReport=now;
            Detector.Event e=event;
            log.write("DZ1 fix t="+fix.at+" source="+fix.source+" state="+fix.state+" used="+fix.used+
                " kmh="+(Math.round(fix.speed*10)*.1)+" vw="+(fix.vehicleSpeed?1:0)+
                " drive="+(fix.forwardGear?1:0)+" held="+(app.holding()?1:0)+" reason="+app.motionReason()+
                " kind="+(e==null?0:e.kind)+" m="+(e==null?0:e.distance)+" limit="+(e==null?0:e.limit));
        }
    }
    void diagnostics(long now){
        if(!log.check(now)){idleReported=false;return;}
        if(now>=phoneReport || now<phoneReport-10000){
            vwcn.CameraHud.phoneStats();phoneReport=now+10000;
            report("profile="+app.settings()+" speech="+app.speakTurns()+" hudMode="+app.hudMode());
        }
        if(app.radarSession()==null){
            if(!idleReported && inputs==null){
                if(dozor.Diagnostics.active())report("radar=off inputs=0 rows="+app.database().count+" fixes="+fixes+" freeKiB="+CameraDB.available()/1024);
                idleReported=true;
            }
            return;
        }
        idleReported=false;
        if(measuredAt>=0 && now>=measuredAt && now-measuredAt<10000)return;
        measuredAt=now;
        if(dozor.Diagnostics.active())report("radar=summary fixes="+fixes+" direct="+direct+" nav="+nav+" poll="+poll+
            " vehicleSpeed="+car+" moving="+motion+" firstMoveMs="+firstMove+" targets="+decisions+
            " pairs="+pairs+" consumeMs="+elapsed+" maxMs="+maxMs+" reads="+app.database().reads);
        if(dozor.Diagnostics.active())report("radar=gates "+app.diagnosticCounts());
        CameraDB db=app.database();
        if(db.count>0 && dozor.Diagnostics.active())report("radar=cache hits="+db.hits+
            " reads="+db.reads+" evictions="+db.evictions+" readMs="+db.readMs+" readMaxMs="+db.readMaxMs);

    }
    private long nextMenu;
    private void menu(long now) {
        if(grid==null && (now>=nextMenu || now<nextMenu-2000)) {
            nextMenu=now+2000;
            try {
                grid=Grid.attach(this);
                if(dozor.Diagnostics.active())report(grid==null?"menu_wait=adapter":"menu_attached");
            } catch(Throwable failure){if(dozor.Diagnostics.active())report("menu_attach="+failure.getClass().getName());}
        }
        if(grid!=null)try {grid.refresh();}
        catch(Throwable failure){if(dozor.Diagnostics.active())report("menu_refresh="+failure.getClass().getName());}
    }
    private long retry;
    void loadInBackground(long now){
        final CameraDB.Load token;
        synchronized(app){
            if(!app.reserveLoad())return;
            token=app.radarSession();
        }
        retry=now+60000;
        try{
            Thread loader=new Thread(new Runnable(){
                public void run(){
                    try{load(token);}finally{app.finishLoad();}
                }
            },"Dozor database");
            loader.setDaemon(true);
            loader.setPriority(Thread.MIN_PRIORITY);
            loader.start();
        }catch(Throwable failed){
            app.finishLoad();
            if(dozor.Diagnostics.active())report("db_start_failed="+failed.getClass().getName());
        }
    }
    private void load(CameraDB.Load token) {
        if(token==null || token.cancelled)return;
        if(CameraDB.available()<512*1024) {
            if(dozor.Diagnostics.active())report("db_delayed freeKiB="+CameraDB.available()/1024);
            return;
        }
        try {
            if(!app.loadDatabase(token))return;
            if(dozor.Diagnostics.active())report("ready storage=internal rows="+app.database().count+" audio=nav117 cacheKiB=128 freeKiB="+CameraDB.available()/1024);
        } catch(java.io.InterruptedIOException stopped){if(!token.cancelled)if(dozor.Diagnostics.active())report("db_interrupted");}
        catch(java.io.IOException bad){if(dozor.Diagnostics.active())report("db_unavailable");}
        catch(LinkageError missing){if(dozor.Diagnostics.active())report("db_unavailable="+missing.getClass().getName());}
        catch(RuntimeException bad){if(dozor.Diagnostics.active())report("db_error="+bad.getClass().getName());}
    }
    boolean open() throws java.io.IOException {
        if(!initialize())return false;
        load(app.radarSession());
        return true;
    }
    public void run() {
        try {
            // Allow the OTA filesystem and nav adapter to finish starting.
            for(int i=0;!new File(root,"READY").isFile();i++) {
                if(i>=45) {if(dozor.Diagnostics.active())report("storage_unavailable");return;}
                Thread.sleep(1000);
            }
            if(!initialize())return;
            // Do not let a slow UI or DSI subscription delay the first index read.
            active=app.radarSession();
            if(active!=null)loadInBackground(System.currentTimeMillis());
            long menuAt=0,carAt=0,hudAt=0,phoneAt=0;
            while(!vwcn.EarlyDash.stopped()){
                long now=System.currentTimeMillis();
                if(now>=carAt || now<carAt-1000){
                    startStop.tick(now);
                    carAt=now+startStop.interval();
                }
                if(now>=menuAt || now<menuAt-1000){
                    if(Diagnostics.active()){diagnostics(now);phoneWindow.tick(now,true);}
                    else if(log.started()){log.close();phoneWindow.close();idleReported=false;}
                    menu(now);menuAt=now+1000;
                }
                boolean phoneDue=now>=phoneAt || now<phoneAt-500;
                if(phoneDue){
                    Settings cfg=app.settings();
                    phoneAt=now+vwcn.CameraHud.phone(cfg.guidance,NavSpeech.enabled(cfg,app.speakTurns()),app.clusterRadarEnabled());
                }
                if(now>=hudAt || now<hudAt-500){
                    demos.tick(now);
                    hudAt=now+350;
                }
                CameraDB.Load token=app.radarSession();
                if(active!=token){
                    if(inputs!=null){inputs.close();inputs=null;}
                    active=token;retry=0;idleReported=false;
                }
                if(token!=null && !token.cancelled){
                    if(inputs==null)inputs=new Inputs();
                    inputs.refresh(now);
                    if(app.needsDatabase() && (now>=retry || now<retry-60000))loadInBackground(now);
                }
                now=System.currentTimeMillis();
                if(inputs!=null && !token.cancelled){
                    boolean position=inputs.next(now);
                    double speed=position?Double.NaN:inputs.feed.takeSpeed(now);
                    if(position || !Double.isNaN(speed)){
                        try {synchronized(app){
                            if(!token.cancelled){
                                if(position){
                                    app.consume(inputs.out);
                                    inputs.feed.watchSpeed(inputs.out,app.watchSpeed());
                                    if(Diagnostics.active())measured(inputs.out,now);
                                }else app.speedChanged(now,speed);
                            }
                        }}
                        catch(CameraDB.ReadFailure bad){app.dropDatabase();retry=now+60000;}
                        finally {if(position)app.database().closeReads();}
                    }
                }
                // Evaluate the radar first when both sources wake together.
                if(phoneDue)try{speech(System.currentTimeMillis());}
                catch(Throwable unavailable){prompts.clear(audio);closeSpeechCar();if(dozor.Diagnostics.active())report("turn_voice=unavailable");}
                long time=System.currentTimeMillis();
                vwcn.PhoneTurn clusterTurn=app.clusterRadarEnabled()?vwcn.CameraHud.clusterTurn(time):null;
                clusterRadar.flush(time,clusterTurn==null?0:clusterTurn.clusterArrow(),
                    clusterTurn==null?0:clusterTurn.metres);
                long delay=Math.max(20,Math.min(Math.min(hudAt,phoneAt)-time,Math.min(carAt-time,menuAt-time)));
                delay=Math.max(20,Math.min(delay,signals.tick(this,time)));
                // Keep the radar fallback cadence independent of ignition work.
                if(inputs==null)Thread.sleep(delay);else inputs.feed.await(time,Math.min(delay,250));
            }
        } catch(Throwable t) {if(dozor.Diagnostics.active())report("stopped="+t.getClass().getName());}
        finally {
            if(app!=null)app.close();
            clusterRadar.close();startStop.close();phoneWindow.close();demos.close();
            try {if(inputs!=null)inputs.close();}catch(Throwable ignored){}
            try {if(grid!=null)grid.close();}catch(Throwable ignored){}
            try {vwcn.CameraHud.clearLive();}catch(Throwable ignored){}
            closeSpeechCar();audio.stop();diag.stop();log.close();
            synchronized(Resident.class){started=false;}
        }
    }
    private void closeSpeechCar(){
        if(speechCar!=null)try{speechCar.close();}catch(Throwable unavailable){}
        if(speechFeed!=null)speechFeed.close();
        speechCar=null;speechFeed=null;
    }
    private void speech(long now){
        Settings s=app.settings();
        vwcn.PhoneTurn turn=vwcn.CameraHud.voiceTurn();
        long stamp=vwcn.CameraHud.voiceStamp();
        if(!NavSpeech.enabled(s,app.speakTurns()) || turn==null && stamp>=0){
            if(speechCar!=null)closeSpeechCar();
            prompts.clear(audio);return;
        }
        LiveFeed feed=null;
        if(inputs!=null){
            if(speechCar!=null)closeSpeechCar();
            feed=inputs.feed;
        }else{
            // Radar OFF needs just the speed/gear listener during guidance.
            if(turn!=null && speechCar==null && now>=retrySpeed){
                speechFeed=new LiveFeed();speechCar=new VehicleInput(speechFeed);
                try{speechCar.open();}catch(Throwable unavailable){closeSpeechCar();retrySpeed=now+15000;}
            }
            feed=speechFeed;
        }
        prompts.update(audio,turn,stamp,now,feed==null?-1:feed.guidanceSpeed(now),s);
    }
    // CameraPage can belong to the skin's child loader. Keep the service private to this loader.
    // CameraPage may be loaded by the skin class loader on P2869.
    public String diagnosticsLabel(){return diag.label();}
    public boolean diagnosticsSelected(){return diag.selected();}
    public void toggleDiagnostics(){if(menuAllowed())diag.toggle();}
    public String startStopLabel(){return startStop.label();}
    public void cycleStartStop(){if(menuAllowed())startStop.cycle();}
    public CameraApp application(){return app;}
    public String audioStatus(){return audio.status();}
    public void show(Detector.Event e){
        if(e==null || !app.hasMotion())synchronized(this){signals.clear();}
        event=e;eventTime=System.currentTimeMillis();
        publish(e);
    }
    private void publish(Detector.Event e){
        try {
            Settings s=app.settings();
            boolean cluster=app.clusterRadarEnabled();
            if(e!=null && e.id!=0 && !e.rear && e.distance>0 && e.distance<=Detector.MAX_DISTANCE &&
               s.enabled && (s.hud || cluster) && (s.groups & AlertLimits.group(e.kind))!=0) {
                int limit=HudSign.limit(e);
                int tile=HudSign.tile(e.kind,limit);
                clusterRadar.offer(tile,cluster?e.distance:0,eventTime);
                if(s.hud){vwcn.CameraHud.live(e.id,e.distance,tile,HudSign.title(e),limit);return;}
            }else clusterRadar.offer(0,0,0);
            vwcn.CameraHud.live(0,0,0,null);
        }catch(Throwable unavailable){vwcn.CameraHud.live(0,0,0,null);}
    }
    public void settingsChanged(){
        if(!app.speakTurns())audio.cancelNavigation();
        vwcn.CameraHud.configure(app.settings(),app.hudMode());
        if(!app.settings().guidance)vwcn.CameraHud.phone(false,false,app.clusterRadarEnabled());
        long age=System.currentTimeMillis()-eventTime;
        publish(age>=0 && age<1000?event:null);
    }
    public boolean playing(){return audio.playingRadar();}
    public long sinceLastClip(long now){return audio.since(now);}
    public synchronized void stop(){signals.clear();audio.stopRadar();}
    public void play(String clips,int volume,long now){audio.play(clips,volume,now);}
    public boolean accepts(long now){return audio.accepts(now);}
    public void playVoice(String clips,int volume,long now,Detector.Voice voice){
        audio.play(clips,volume,now,voice);
    }
}
