package dozor;

import java.io.*;

/** Shared state for the native menu, local map reader and positioning input. */
public final class CameraApp {
    static final int TOGGLE_HUD=24, TOGGLE_THEME=25, TOGGLE_GUIDANCE=26, TOGGLE_SPEECH=27, TOGGLE_ADAPTIVE=28, HUD_MODE=29, CLUSTER_RADAR_MODE=30;
    public static final int HUD_ALTERNATE=0, HUD_ADAPTIVE=1, HUD_SPLIT=2;
    private static final String[] HUD_LABELS={"Поочерёдно","Адаптивный","Всегда пополам"};
    public interface Output extends Cadence.Player {
        void show(Detector.Event event);
        void settingsChanged();
    }
    private static final int[] METRES={0,50,100,200,300,500,700,1000};
    private static final int[] MARGINS={0,5,10,15,18,20};
    private static final String[] VOICES={"Без звука","Светлана","Дмитрий","Только сигналы"};
    public static String voiceLabel(int voice) { return VOICES[voice]; }
    private final Store store;
    final File updates;
    final DataUpdate update;
    public String updateLabel(){return update.label;}
    public void startUpdate(){if(Resident.menuAllowed())update.start();}
    CameraDB installed(String minimum, DataUpdate.Guard guard)throws IOException{
        return store.find(new CameraDB.Load(guard),minimum);
    }
    void prune(File installed,DataUpdate.Guard guard){
        try{store.prune(installed,guard);}
        catch(IOException stopped){/* Retention can wait for the next manual check. */}
        catch(SecurityException denied){if(Diagnostics.active())Resident.report("maps=cleanup_failed");}
    }
    synchronized void activate(CameraDB next,DataUpdate.Guard guard)throws IOException{
        guard.check();
        if(closed)throw new DataUpdate.Cancelled();
        // HUD and audio may throw. Keep the old DB and files live until all
        // callbacks and allocation have succeeded, then commit with no callbacks.
        Detector replacement=null;
        boolean useUpdate=session!=null && (!alternatePreferred || db.count>0 && !Store.isAlternateMap(db));
        if(useUpdate){
            replacement=new Detector(next);
            clearTrack();
        }
        DataUpdate.promote(next,updates,guard);
        if(useUpdate){
            store.publish(next);
            bind(next,replacement);
        }
    }
    private volatile boolean closed;
    private final File file,hudChoice,speechChoice,adaptiveChoice,modeChoice,clusterChoice,mapChoice;
    private final RadarHistory history=new RadarHistory();
    private final boolean alternateAvailable;
    private boolean alternatePreferred;
    private int checkingMap=-1,failedMap=-1;
    private volatile int hudMode;
    private volatile boolean clusterRadarEnabled;
    public int hudMode(){return hudMode;}
    public String hudModeLabel(){return HUD_LABELS[hudMode];}
    boolean clusterRadarEnabled(){return clusterRadarEnabled;}
    public String clusterRadarLabel(){return clusterRadarEnabled?"Вкл.":"Выкл.";}
    private static int readMode(File file,int count)throws IOException{
        FileInputStream in=new FileInputStream(file);
        try{
            int value=in.read()-'0';
            if(value<0 || value>=count || in.read()!=-1)throw new IOException("display mode");
            return value;
        }finally{in.close();}
    }
    private static int loadMode(File file,int count){
        if(file.isFile())try{return readMode(file,count);}catch(IOException invalid){}
        return 0;
    }
    private static void saveMode(File choice,int next,int count)throws IOException{
        File tmp=new File(choice.getPath()+".new");
        FileOutputStream out=new FileOutputStream(tmp);
        try{out.write('0'+next);}finally{out.close();}
        if(readMode(tmp,count)!=next || !tmp.renameTo(choice) || readMode(choice,count)!=next)
            throw new IOException("save");
    }
    private void cycleMode(boolean cluster){
        File choice=cluster?clusterChoice:modeChoice;
        int count=cluster?2:HUD_LABELS.length;
        int next=cluster?(clusterRadarEnabled?0:1):(hudMode+1)%count;
        try{
            saveMode(choice,next,count);
        }catch(IOException unavailable){
            if(Diagnostics.active())Resident.report(cluster?"cluster_radar_mode=save_failed":"hud_mode=save_failed");
            return;
        }
        if(cluster)clusterRadarEnabled=next!=0;
        else {hudMode=next;watchAt=-1;}
        output.settingsChanged();
    }
    private volatile boolean speakTurns,adaptive;
    public boolean speakTurns(){return speakTurns;}
    public boolean adaptive(){return adaptive;}
    private final Output output;
    private Settings settings;
    private CameraDB db;
    private Detector detector;
    private Gps gps;
    private GpsVoice gpsVoice;
    private int gpsAction=Gps.CLEAR;
    private Detector.Event displayed;
    private boolean trafficHeld;
    private long trafficAt=-1;
    private Approach approach;
    private CameraDB.Load session;
    private int target,spoken,spokenLimit;
    private Detector.Voice spokenVoice;
    private long resumedAt=-1;
    private double spokenHeading;
    private long missingSince=-1;
    private boolean automatic,phrase,phraseCamera,gpsMessage,messageGood,endNotice;
    private boolean loading;
    public CameraApp(File folder,Output output) throws IOException {
        this.output=output;
        updates=new File(Diagnostics.preferences(folder),"maps");
        store=new Store(folder,updates);update=new DataUpdate(this);
        File app=new File("/mnt/ota/app");
        File prefs=new File(folder.equals(Resident.HOME) && app.isDirectory()?app:folder,"touareg-radar");
        if(!prefs.isDirectory())prefs.mkdir();
        mapChoice=new File(prefs,"map-source");
        alternateAvailable=store.hasAlternateMap();
        alternatePreferred=alternateAvailable && loadMode(mapChoice,2)==1;
        // Keep both checksummed settings slots readable by earlier versions.
        modeChoice=new File(prefs,"hud-mode");
        hudMode=loadMode(modeChoice,HUD_LABELS.length);
        clusterChoice=new File(prefs,"cluster-radar-mode");
        clusterRadarEnabled=loadMode(clusterChoice,3)!=0; // Both legacy positions enable both cards.
        speechChoice=new File(prefs,"carplay-voice.on");
        speakTurns=speechChoice.isFile();
        adaptiveChoice=new File(prefs,"adaptive-voice.on");
        adaptive=adaptiveChoice.isFile();
        file=new File(folder,"settings.csv");
        settings=Settings.load(file);
        // Earlier releases had a dormant HUD bit and no UI for it.
        File legacy=new File(folder,"hud-selected-69");
        hudChoice=legacy.isFile()?legacy:new File(prefs,"hud-selected-69");
        if(!hudChoice.isFile() && !settings.hud){
            settings=new Settings(settings.csv(true));
        }
        db=store.current();
        if(settings.enabled)startRadar();
    }
    synchronized CameraDB.Load radarSession(){return session;}
    private boolean isAlternateMap(){return db.count==0?alternatePreferred:Store.isAlternateMap(db);}
    public static String mapLabel(int source){return source==1?"Альт.":"Openspeedcam";}
    public synchronized String mapLabel(){return mapLabel(isAlternateMap()?1:0);}
    public synchronized String mapStatus(int source){
        if(checkingMap==source)return "Проверка…";
        if(failedMap==source)return "Сбой проверки";
        if(source==1 && !alternateAvailable)return "Нет файла";
        return isAlternateMap()==(source==1)?"Используется":"Выбрать";
    }
    public synchronized void chooseMap(final int source){
        if(source<0 || source>1 || closed || checkingMap>=0 ||
                source==1 && !alternateAvailable || !Resident.menuAllowed())return;
        if(isAlternateMap()==(source==1) && alternatePreferred==(source==1))return;
        failedMap=-1;
        checkingMap=source;
        try{
            Thread worker=new Thread(new Runnable(){
                public void run(){switchMap(source);}
            },"TP map source");
            worker.setDaemon(true);worker.setPriority(Thread.MIN_PRIORITY);worker.start();
        }catch(RuntimeException unavailable){checkingMap=-1;failedMap=source;}
    }
    private void switchMap(int source){
        boolean ok=false,alternate=source==1;
        try{
            CameraDB.Load load=new CameraDB.Load();
            CameraDB next=store.open(load,alternate,true);
            CameraDB stats=alternate?loadHistory(load,true):null;
            synchronized(this){
                if(closed || !Resident.menuAllowed())return;
                Detector replacement=session==null?null:new Detector(next);
                if(session!=null)clearTrack();
                saveMode(mapChoice,source,2);
                alternatePreferred=alternate;
                if(session!=null){
                    store.publish(next);
                    bind(next,replacement);
                    history.use(stats);
                }
                ok=true;
            }
        }catch(IOException unavailable){
            if(Diagnostics.active())Resident.report("maps=selection_failed source="+source);
        }finally{
            synchronized(this){checkingMap=-1;failedMap=ok?-1:source;}
        }
    }
    private CameraDB loadHistory(CameraDB.Load load,boolean verify)throws InterruptedIOException{
        try{return store.history(load,verify);}
        catch(InterruptedIOException stopped){throw stopped;}
        catch(IOException damaged){
            if(Diagnostics.active())Resident.report("alternate_history=invalid");
            return null;
        }
    }
    private void startRadar(){
        session=new CameraDB.Load();
        detector=new Detector(db);gps=new Gps();gpsVoice=new GpsVoice();approach=new Approach();
    }
    private void stopRadar(){
        if(session==null)return;
        session.cancelled=true;session=null;
        db.closeReads();store.reset();db=store.current();
        history.use(null);
        detector=null;gps=null;gpsVoice=null;approach=null;
        displayed=null;spokenVoice=null;source=target=spoken=0;
        trafficHeld=false;trafficAt=-1;
        automatic=phrase=gpsMessage=phraseCamera=endNotice=false;
        gpsAction=Gps.CLEAR;resumedAt=-1;
    }
    synchronized boolean reserveLoad(){
        if(!needsDatabase())return false;
        loading=true;
        return true;
    }
    synchronized void finishLoad(){loading=false;}
    void loadDatabase() throws IOException {loadDatabase(radarSession());}
    boolean loadDatabase(CameraDB.Load token) throws IOException {
        if(token==null || token.cancelled)return false;
        boolean requested;
        synchronized(this){requested=alternatePreferred;}
        long start=System.currentTimeMillis();
        CameraDB next;
        try{next=store.open(token,requested,false);}
        catch(InterruptedIOException stopped){throw stopped;}
        catch(IOException unavailable){
            if(!requested)throw unavailable;
            next=store.open(token);
            if(Diagnostics.active())Resident.report("maps=alternate_fallback");
        }
        CameraDB stats=Store.isAlternateMap(next)?loadHistory(token,false):null;
        long opened=System.currentTimeMillis();
        synchronized(this){
            if(closed || session!=token || db.count!=0 || alternatePreferred!=requested)return false;
            store.publish(next);useLatestDatabase();
            history.use(stats);
        }
        if(dozor.Diagnostics.active())Resident.report("db=main ms="+(opened-start)+" indexed="+next.indexed+" rows="+next.count+" pagedStart="+next.pagedStart);
        return true;
    }
    synchronized void dropDatabase() {
        if(session!=null){
            session.verifyAll=true;
            db.closeReads();store.reset();useLatestDatabase();
            if(dozor.Diagnostics.active())Resident.report("maps=read_failed next=full_check");
        }
    }
    public synchronized Settings settings() { return settings; }
    private boolean temporary;
    private void persist(Settings next) {
        try {
            next.save(file);
            temporary=false;
            if(dozor.Diagnostics.active())Resident.report("settings=saved");
        } catch(Exception unavailable) {
            temporary=true;
            if(dozor.Diagnostics.active())Resident.report("settings=session reason="+unavailable.getClass().getName());
        }
    }
    public synchronized void change(Settings next) throws IOException {
        watchAt=-1;
        persist(next);
        if(settings.enabled!=next.enabled){
            if(next.enabled)startRadar();else stopRadar();
            output.show(null);
        }else if (next.enabled && (settings.distance!=next.distance || settings.groups!=next.groups)) {
            detector.reset(); gps.reset(); approach.reset(); target=spoken=0; resumedAt=-1;
            displayed=null; gpsAction=Gps.CLEAR;
            trafficHeld=false;trafficAt=-1;
            output.show(null);
        }
        if (next.enabled && (settings.gpsVoice!=next.gpsVoice ||
                settings.voice!=next.voice || next.volume==0)) gpsVoice.reset();
        output.stop(); automatic=phrase=gpsMessage=false;
        settings=next;
    }
    /** Returns true only when a new GPS label needs posting to the HMI thread. */
    public synchronized boolean gps(long ms,double lat,double lon,int state,int used,double hdop) {
        return gps(ms,lat,lon,state,used,hdop,false);
    }
    synchronized boolean gps(long ms,double lat,double lon,int state,int used,double hdop,boolean rolling) {
        return sample(ms,lat,lon,state,used,hdop,rolling,-1,false,false,false,null);
    }
    private int source;
    private long watchAt=-1;
    private boolean above;
    private double speedAtFix;
    synchronized boolean watchSpeed(){return watchAt>=0;}
    private boolean aboveLimit(double current){
        return Detector.exceeded(current,displayed.limit,settings.beeper?settings.margin:0);
    }
    synchronized void consume(LiveFeed.Fix fix){
        watchAt=-1;
        if(!settings.enabled)return;
        if(source!=0 && source!=fix.source){
            gps.reset();
            approach.uncertain(fix.at);
        }
        source=fix.source;
        if(fix.backward){approach.reset();detector.reset();stopPhrase(fix.at,false);}
        sample(fix.at,fix.y,fix.x,fix.state,fix.used,fix.hdop,fix.speed>0 || fix.moving,
               fix.backward?0:fix.speed,fix.source==LiveFeed.GPS,fix.vehicleSpeed,fix.forwardGear,fix);
        if(gpsAction==Gps.MOVE && fix.forwardGear && displayed!=null && displayed.speedCamera &&
                displayed.averageLimit==0 && settings.voice!=0 && settings.volume>0 && (settings.beeper || adaptive)){
            watchAt=fix.at;speedAtFix=gps.latestSpeed();above=aboveLimit(speedAtFix);
        }
    }
    synchronized void speedChanged(long now,double speed){
        if(watchAt<0 || session==null || displayed==null || !displayed.speedCamera)return;
        boolean valid=LiveFeed.fresh(now,watchAt,LiveFeed.POSITION_MS-1) && speed>=0 && speed<=300;
        // Estimate remaining audio time only. Speed samples cannot keep
        // a sign alive, confirm a pass or change the distance on the HUD.
        int left=valid?displayed.distance-(int)Math.ceil(Math.max(speedAtFix,speed)*(now-watchAt)/3600.0):0;
        boolean over=left>0 && aboveLimit(speed);
        if(left<=0)watchAt=-1;
        if(above==over && left>0 && speed>2)return;
        above=over;
        Detector.Event sound=detector.speedChange(displayed,settings,over,left);
        cancelWithdrawn(now);
        if(left<=0 || speed<=2 || sound.quiet){
            if(output instanceof Cadence.TimedPlayer)((Cadence.TimedPlayer)output).rhythm().clear();
            if(automatic && !phrase && !endNotice && output.playing())stopPhrase(now,false);
            return;
        }
        if(automatic && phrase && output.playing())return;
        if(output instanceof Cadence.VoicePlayer && !((Cadence.VoicePlayer)output).accepts(now))return;
        if(sound.announce){
            Detector.issue(sound,settings);
            sound.voice.positionUntil=watchAt+LiveFeed.POSITION_MS;
        }
        deliver(sound,now,gps.heading(),speed,0,false);
    }
    private boolean sample(long ms,double lat,double lon,int state,int used,double hdop,boolean rolling,
                           double live,boolean direct,boolean car,boolean drive,LiveFeed.Fix fix){
        if (!settings.enabled) return false;
        String before=gps.status();
        int action=gps.sample(ms,lat,lon,state,used,hdop,rolling,live,direct,car);
        gpsAction=action;
        // Missing quality fields alone do not prove a GPS outage.
        boolean unknown=state==Gps.THREE_D && used==0 && Double.isNaN(hdop) &&
            !"coordinates".equals(gps.diagnostic()) && !"jump".equals(gps.diagnostic());
        String sound=unknown && !gps.good()?"":gpsVoice.update(ms,state,gps.good(),settings);
        if (gpsMessage) {
            if (output.playing() && (state==Gps.DEMO || gps.good()!=messageGood)) output.stop();
            gpsMessage=output.playing();
        }
        String motion=gps.diagnostic();
        boolean settling="first_leg".equals(motion) || "acquire".equals(motion);
        // Starting from a queue often produces 1-2 small but nonzero steps
        // before each usable GPS leg. Give both legs their 3 s acquisition
        // window. A repeated/frozen fix cannot extend it.
        boolean departing=settling || action==Gps.WAIT && "short_step".equals(motion);
        boolean stoppedInDrive=drive && car && live>=0 && live<=2 &&
            (action==Gps.WAIT || "stationary".equals(motion));
        boolean held=false;
        if(action!=Gps.MOVE && displayed!=null && gps.good() && drive && car &&
                (stoppedInDrive || trafficHeld && departing && LiveFeed.fresh(ms,trafficAt,6000))){
            Detector.Event next=detector.hold(displayed,ms,lat,lon);
            cancelWithdrawn(ms);
            if(next!=null){
                approach.held(next,ms,lat,lon);
                displayed=next;trafficHeld=held=true;target=0;resumedAt=-1;gpsAction=Gps.CLEAR;
                if(stoppedInDrive)trafficAt=ms;
                output.show(next);
            }
        }
        if (action==Gps.MOVE) {
            trafficHeld=false;trafficAt=-1;
            position(ms,lat,lon,gps.speed(),gps.heading(),gps.latestSpeed(),gps.acceleration(),gps.forecast(fix));
        }
        if (!held && (action==Gps.CLEAR || trafficHeld)) {
            String reason=gps.diagnostic();
            boolean stopped="stationary".equals(reason) || "quality_unknown".equals(reason);
            if(stopped)approach.stopped(ms);
            // A lost speed callback removes the visible target but should
            // not re-arm the very same camera at a traffic light.
            boolean uncertain=(trafficHeld && drive && action==Gps.WAIT) ||
                "weak".equals(reason) || "jump".equals(reason) || "gap".equals(reason);
            if(uncertain)approach.uncertain(ms);
            else if(!stopped && !settling)approach.reset();
            boolean lost="no_fix".equals(reason) || "two_d".equals(reason) || "antenna".equals(reason);
            clearTrack(ms,stopped || settling || uncertain,lost);
        }
        if (sound.length()>0 && !automatic && !output.playing()) {
            output.play(sound,settings.volume,ms);
            gpsMessage=true; messageGood=gps.good();
        }
        return !before.equals(gps.status());
    }
    synchronized String diagnosticCounts(){return detector==null?"off":detector.diagnostics();}
    public synchronized String gpsStatus() { return gps==null?"":gps.status(); }
    synchronized boolean hasMotion() { return settings.enabled && gpsAction==Gps.MOVE; }
    synchronized boolean holding() { return trafficHeld; }
    synchronized String motionReason() { return gps==null?"off":gps.diagnostic(); }
    /** Native page title only. The master switch keeps showing receiver status. */
    public synchronized String pageTitle() {
        if(temporary)return "Камеры · до перезапуска";
        Detector.Event e=displayed;
        if (e==null || !settings.enabled) return "Камеры";
        if (e.averageLimit>0 && (e.id==0 || e.kind==41 || e.kind==42))
            return "Участок · ср. "+(e.average>0?Integer.toString(e.average):"—")+" / "+e.averageLimit+" км/ч";
        if (e.id==0) return "Камеры";
        String title="Камеры";
        if(e.kind==3)title=Junction.label(e);
        else if (e.kind==701) title="Дети";
        else if (e.kind==16) title="Муляж";
        else if(e.kind==725) title="Впереди "+e.voiceLimit+" км/ч";
        else if(e.kind!=1 && e.kind!=3) title=AlertLimits.label(e.kind);
        return title+" · "+e.distance+" м"+(e.limit>0?" · "+e.limit+" км/ч":"")+
            (e.next==null?"":(e.next.distance<e.distance?" · ближе ":" · далее ")+e.next.distance+" м"+
                (e.next.limit>0?" · "+e.next.limit+" км/ч":""));
    }
    private void clearTrack(){clearTrack(-1,false,false);}
    private void stopPhrase(long ms,boolean retry){
        if(!automatic)return;
        if(retry && phrase && spokenVoice!=null && !spokenVoice.completed && output.playing() &&
                (spokenVoice.infoAt<0 || ms<spokenVoice.infoAt))spokenVoice.interrupted=true;
        output.stop();automatic=false;
    }
    private void clearTrack(long ms,boolean pause,boolean lost) {
        watchAt=-1;
        history.clear();
        trafficHeld=false;trafficAt=-1;
        if(pause)detector.pause(ms);
        else if(lost)detector.signalLost();
        else detector.reset();
        if(!(pause && phrase && output.playing()))stopPhrase(ms,lost);
        resumedAt=-1; target=0; displayed=null; gpsAction=Gps.CLEAR;
        output.show(null);
    }
    private void useLatestDatabase() {
        CameraDB current=store.current();
        if (db==current) return;
        bind(current,new Detector(current));
        clearTrack();
    }
    private void bind(CameraDB current,Detector replacement) {
        db.closeReads();db=current;detector=replacement;approach.reset();
        history.use(null);
        spoken=0;spokenVoice=null;endNotice=phrase=phraseCamera=false;
    }
    synchronized Detector.Event displayed(){return displayed;}
    synchronized CameraDB database() { return db; }
    public synchronized Detector.Event position(long ms,double lat,double lon,double kmh,double heading) {
        return position(ms,lat,lon,kmh,heading,kmh,0,null);
    }
    // Extrapolate acceleration for at most two seconds, then hold speed.
    // The horizon is always >= 2 s. A braking car cannot travel backwards.
    static double distanceAhead(double speed,double acceleration,int seconds){
        double v=speed/3.6;
        if(v+2*acceleration<0)return -v*v/(2*acceleration);
        return v*seconds+acceleration*(2*seconds-2);
    }
    // A non-urgent bump must not interrupt a turn in progress. Wait before
    // marking the bump as spoken, and reassess the range on each fresh fix.
    private boolean waitForTurn(Detector.Event e,double speed,double acceleration){
        return e!=null && (e.kind==64 || e.kind==65) && e.distance>distanceAhead(speed,acceleration,7)
            && output instanceof Cadence.TimedPlayer && !output.playing() &&
            !((Cadence.TimedPlayer)output).freeForTone();
    }
    private void cancelWithdrawn(long ms){
        if(spokenVoice!=null && spokenVoice.withdrawn){
            if(automatic && phrase)stopPhrase(ms,false);
            approach.reset();
            spokenVoice=null;
        }
    }
    private Detector.Event position(long ms,double lat,double lon,double kmh,double heading,double current,double acceleration,Trajectory.Arc arc) {
        if(session==null)return null;
        Detector.Projection projection=adaptive && settings.hud && output instanceof Detector.Projection?
            (Detector.Projection)output:null;
        Detector.Event e=detector.update(settings,ms,lat,lon,kmh,heading,current,arc,projection,acceleration);
        cancelWithdrawn(ms);
        int next=e==null?0:e.id;
        boolean speaking=automatic && phrase && output.playing();
        // A neighbouring track ending during a phrase is not an all-clear.
        if(speaking && e!=null && e.notice!=null && e.notice.endsWith("cam_stop_voice.mp3"))
            e.notice=null;
        // Preserve a camera phrase across a switch of visual target. Only a
        // camera may preempt a lower priority object, never another camera.
        boolean urgent=e!=null && e.announce && !phraseCamera &&
            Kinds.group(e.kind)==Kinds.CAMERAS && (e.over || e.distance<=100) &&
            !(speaking && spokenLimit>0 && spokenLimit<e.limit);
        if (next!=target || (e==null && !endNotice)) {
            if(automatic && !speaking)stopPhrase(ms,false);
            target=next; resumedAt=-1;
        }
        if(speaking){
            // The spoken object may still be a runner-up. Follow its own
            // track, independently of the object currently on the HUD.
            boolean passed=spokenVoice!=null && spokenVoice.passed && !spokenVoice.completed;
            boolean tracked=detector.tracking(spokenVoice,spoken,ms);
            if(tracked)missingSince=-1;
            else if(missingSince<0 || ms<missingSince)missingSince=ms;
            // Keep one ambiguous GPS fix. A measured pass or a sharp exit
            // releases NAV immediately, including while waiting for a grant.
            boolean exit=!tracked && (Detector.delta(heading-spokenHeading)>45 ||
                spokenVoice==null || !spokenVoice.completed && ms-missingSince>=750);
            if(urgent || passed || exit){
                if(Diagnostics.replay())Diagnostics.replay("cancel t="+ms+" id="+spoken+
                    " reason="+(passed?"passed":urgent?"urgent":"exit"));
                stopPhrase(ms,!passed);speaking=false;
            }
        }
        boolean blocked=output instanceof Cadence.VoicePlayer && !((Cadence.VoicePlayer)output).accepts(ms);
        // The HUD retains the enforcement point. A stricter posted limit
        // before it gets the first voice slot if its words can still fit.
        Detector.Event pending=e==null?null:e.pending;
        // Typical short sign + number with 300 ms NAV latency. The worker
        // checks the exact recording and the actual grant time again.
        double signSeconds=settings.voice==2?3.0:3.4;
        boolean limitFirst=pending!=null && pending.kind==725 && e.announce &&
            pending.voiceLimit<e.limit && pending.distance<=e.distance &&
            pending.distance*3.6>=current*signSeconds && settings.voice!=3;
        if(e!=null && e.announce && (speaking || blocked || limitFirst || waitForTurn(e,current,acceleration)))
            Detector.waitForChannel(e);
        boolean continued=approach.update(e,ms,lat,lon,heading) || e!=null && e.resumed;
        if(continued && !e.toneOnly){
            resumedAt=ms;
            if(dozor.Diagnostics.active())Resident.report("camera=continued kind="+e.kind+" m="+e.distance);
            e.announce=false;
            if(!e.resumed && e.voice!=null)e.voice.completed=spoken==e.id && spokenVoice!=null && spokenVoice.completed && !spokenVoice.signalOnly;
        }else if(e!=null && e.announce)detector.allowSpeech(e,settings,current,ms);
        Detector.Event sound=e;
        // Re-evaluate the farther target on each fix. At high speeds seven
        // seconds of predicted travel can be longer than the usual 150 m.
        if(!blocked && pending!=null && !waitForTurn(pending,current,acceleration) && !e.announce && e.notice==null && !output.playing()
                && (e.quiet || pending.distance<=e.distance || pending.distance<Math.max(150+settings.advance(),settings.fixedDistance())
                    || db.fullExport && pending.distance<distanceAhead(current,acceleration,7))
                && detector.allowSpeech(pending,settings,current,ms)){
            speaking=false;
            sound=pending;
            // A junction can be heard while the nearer speed camera is
            // still silent. Leave room for a crossing on the next fix.
            if(limitFirst || e.quiet && e.kind==1 && pending.kind==3)sound.brief=true;
            Detector.issue(sound,settings);
        }
        deliver(sound,ms,heading,current,acceleration,speaking);
        if(settings.voice!=0 && settings.volume>0 && (settings.groups&Kinds.CAMERAS)!=0 &&
                history.enter(ms,lat,lon,current,heading,e==null && !output.playing())){
            String clips=settings.voice==3?Speech.tone(settings,"double_beep.mp3"):
                Speech.tone(settings,"alert.mp3")+" "+(settings.voice==2?"danil_rus/":"")+"cam-type-105.mp3";
            output.play(clips,settings.volume,ms);
            automatic=endNotice=true;phrase=phraseCamera=false;
        }
        displayed=e;
        output.show(e);
        return e;
    }
    private void deliver(Detector.Event sound,long ms,double heading,double current,double acceleration,boolean speaking){
        if(sound!=null && sound.announce){
            if(db.fullExport){
                // Keep the rear-facing qualifier. Allow room for a following
                // hazard when that longer phrase would occupy the channel.
                int horizon=sound.mode>=3?11:sound.grouped?4:6;
                if(sound.distance<=distanceAhead(current,acceleration,horizon))sound.brief=true;
                if(sound.distance*3.6<current*1.5)Detector.toneOnly(sound);
            }
            if(sound.voice!=null && current>0)
                sound.voice.usefulUntil=ms+Detector.windowMs(sound.distance,current,acceleration);
            if(Diagnostics.replay())Diagnostics.replay("admit t="+ms+" id="+sound.id+
                " kind="+sound.kind+" checks="+sound.controls+" limit="+sound.limit+" m="+sound.distance+" brief="+sound.brief+" course="+heading);
            spokenLimit=sound.kind==725?sound.voiceLimit:0;
            spoken=sound.id;spokenHeading=heading;spokenVoice=sound.voice;missingSince=-1;
            detector.remember(sound);
            if(!automatic && output.playing())output.stop();
            gpsMessage=false;
        }
        if(!speaking || sound!=null && sound.notice!=null)
            Cadence.dispatch(output,settings,sound,current,ms,resumedAt);
        if(sound!=null && (sound.announce || sound.beep || sound.doubleBeep || sound.notice!=null ||
                !speaking && output instanceof Cadence.TimedPlayer && (sound.over || Cadence.approaching(sound,settings)))){
            automatic=true;phrase=sound.announce;phraseCamera=phrase && Kinds.group(sound.kind)==Kinds.CAMERAS;endNotice=sound.notice!=null;
        }
    }
    public synchronized void lost() { if(session==null)return;approach.reset(); gps.reset(); gpsVoice.reset(); clearTrack(); if (gpsMessage) output.stop(); gpsMessage=false; }
    private int next(int[] choices,int value) {
        for (int i=0;i<choices.length;i++) if (choices[i]>value) return choices[i];
        return choices[0];
    }
    public synchronized void toggleGroup(int index){
        if(index<0 || index>=2*AlertLimits.PAGE)return;
        try{change(settings.toggleGroup(index));}
        catch(IOException failed){temporary=true;}
    }
    public synchronized void select(int row) {
        Settings s=settings;
        int margin=s.margin;
        boolean beep=s.beeper;
        if(dozor.Diagnostics.active())Resident.report("option="+row);
        if(row==HUD_MODE || row==CLUSTER_RADAR_MODE){cycleMode(row==CLUSTER_RADAR_MODE);return;}
        if(row==TOGGLE_SPEECH || row==TOGGLE_ADAPTIVE){
            File choice=row==TOGGLE_SPEECH?speechChoice:adaptiveChoice;
            boolean before=row==TOGGLE_SPEECH?speakTurns:adaptive;
            try{
                if(before)choice.delete();else choice.createNewFile();
                boolean saved=choice.isFile();
                if(saved==before && Diagnostics.active())Resident.report("voice_choice=save_failed row="+row);
                if(row==TOGGLE_SPEECH)speakTurns=saved;
                else {adaptive=saved;watchAt=-1;}
                output.settingsChanged();
            }catch(IOException failed){if(Diagnostics.active())Resident.report("voice_choice=save_failed row="+row);}
            return;
        }
        if (row<0 || row>7 && row!=14 && row!=15 && row!=TOGGLE_HUD &&
                row!=TOGGLE_THEME && row!=TOGGLE_GUIDANCE) return;
        if (row==7) {
            Detector.Event sample=new Detector.Event();
            sample.kind=1; sample.limit=60; sample.announce=true;
            sample.distance=s.fixedDistance()==0?500+s.advance():s.distance;
            Settings preview=new Settings("1"+s.toString().substring(1));
            String clips=Speech.clips(preview,sample);
            if (clips.length()>0) { output.stop(); automatic=gpsMessage=false; output.play(clips,s.volume,System.currentTimeMillis()); }
            return;
        }
        if (row==5) {
            beep=!beep || margin<20;
            margin=!s.beeper?0:next(MARGINS,margin);
        }
        try {
            Settings next=new Settings(((row==0?!s.enabled:s.enabled)?1:0)+","+(row==1?(s.voice+1)%4:s.voice)+","+
                (row==2?next(METRES,s.distance):s.distance)+","+((row==3?!s.sayDistance:s.sayDistance)?1:0)+","+
                margin+","+(beep?1:0)+","+(row==4?(s.volume>=100?0:Math.min(100,s.volume+5)):s.volume)+","+
                ((row==6?!s.approach:s.approach)?1:0)+","+s.legacyMusic+","+
                ((row==14?!s.gpsVoice:s.gpsVoice)?1:0)+",G"+s.groups+","+
                ((row==15?!s.passVoice:s.passVoice)?1:0)+","+((row==TOGGLE_HUD?!s.hud:s.hud)?1:0)+","+
                (row==TOGGLE_THEME?(s.accent?1:2):s.scheme)+
                ((row==TOGGLE_GUIDANCE?!s.guidance:s.guidance)?"":",C0"));
            if (row==TOGGLE_HUD || row==TOGGLE_GUIDANCE) {
                if(row==TOGGLE_HUD)watchAt=-1;
                // A display-only change must not interrupt an announcement or reset the detector.
                persist(next);
                settings=next;
                if(row==TOGGLE_HUD && !temporary && !hudChoice.isFile())try{hudChoice.createNewFile();}
                catch(IOException unavailable){temporary=true;}
                output.settingsChanged();
            } else change(next);
        } catch (IOException ex) { temporary=true; }
    }
    synchronized boolean needsDatabase(){return !closed && session!=null && db.count==0 && !loading;}
    synchronized void close(){closed=true;update.close();stopRadar();}
}
