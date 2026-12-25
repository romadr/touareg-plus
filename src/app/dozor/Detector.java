package dozor;

/** One call per fresh position, WGS84 degrees, clockwise heading from north, km/h, ms. */
public final class Detector {
    interface Projection { boolean radarAvailable(); }
    private static final double RAD=Math.PI/180.0, METRES=6372795.0*RAD;
    private static final int EXPORT_RANGE=2000;
    public static final int MAX_DISTANCE=EXPORT_RANGE+100; // maximum advance
    private static final int BUMP_GAP=60;
    private final CameraDB db;
    private long last=-1;
    private double lastLat,lastLon;
    private final RoadApproach path=new RoadApproach();
    private final Nearby nearby;
    private final Geometry geometry=new Geometry();
    // Confined to CameraApp's lock. Keep active tracks dense and clear released slots.
    private Track[] tracks=new Track[8];
    private int trackCount;
    private long bumpAt=-1;
    private int bumpRow,bumpCourse;
    // Keep distinct directional series when another street briefly enters
    // the search area. Only a handful of active approaches can overlap.
    private final Track[] chains=new Track[4];
    private int chainCursor;
    private int slow,filtered,turns,outsideZone,acquiring,merged;
    String diagnostics(){
        return "slowFix="+slow+" bumpFilter="+filtered+" bumpTurn="+turns+
            " bumpZone="+outsideZone+" bumpAcquire="+acquiring+" bumpJoined="+merged+
            " nearbyHits="+nearby.hits+" nearbyRefills="+nearby.refills;
    }
    private static boolean bump(int kind){return kind==64 || kind==65;}
    // Project each road axis into the direction of travel. OSM may split one
    // street at a junction or reverse the stored direction on the next way.
    private int axis(int p,int course){
        int mode=db.u(p+27),dir=db.small(p+18);
        if(mode==2 && delta(course-dir)>90)dir=(dir+180)%360;
        return (mode==1 || mode==2) && delta(course-dir)<=35?dir:-1;
    }
    private boolean adjacent(int p,int q,int course,boolean forward){
        int a=axis(p,course),b=axis(q,course);
        if(a<0 || b<0 || delta(a-b)>15)return false;
        double north=(db.word(q+4)-db.word(p+4))*.000001*METRES;
        double east=((double)db.word(q+8)-db.word(p+8))*.000001*METRES*Math.cos(lastLat*RAD);
        if(north*north+east*east>BUMP_GAP*BUMP_GAP)return false;
        double angle=(a+b+(Math.abs(a-b)>180?360:0))*.5*RAD;
        double c=Math.cos(angle),s=Math.sin(angle);
        return Math.abs(east*c-north*s)<=6 && (!forward || north*c+east*s>=-1);
    }
    // Run only after admission to the audio channel, including a runner-up.
    // Look beyond the voice radius so the first clip already names the series.
    boolean allowSpeech(Event e,Settings opt,double speed,long now){
        if(e.track.retry && e.distance<speed*3/3.6){
            e.announce=false;e.track.announced=true;
            e.track.voice=e.voice=null;remember(e.track);
            return false;
        }
        if(!bump(e.kind))return true;
        int p=e.track.p,course=e.track.heading;
        int group=e.track.series&65535;
        boolean repeat=false;
        if(group!=0){
            for(int i=0;i<chains.length;i++){
                Track prior=chains[i];
                if(prior==null || (prior.series&65535)!=group)continue;
                Voice v=prior.voice;
                if(now>=prior.seen && now-prior.seen<=120000 &&
                        (prior.reminded || v==null || v.completed || heard(v,now))){
                    repeat=true;
                    e.track.reminded=prior.reminded;
                    chains[i]=e.track;
                }
                break;
            }
        }else if(!db.groupedBumps && bumpAt>=0 && now>=bumpAt && now-bumpAt<=60000 &&
                delta(course-bumpCourse)<=60 && (p==bumpRow || adjacent(bumpRow,p,course,false))){
            repeat=true;
            if(p!=bumpRow){bumpAt=now;bumpRow=p;bumpCourse=course;}
        }
        if(repeat){
            if(e.track.reaccelerated && !e.track.reminded){
                e.toneOnly=e.track.reminder=true;
                if(e.voice!=null)e.voice.signalOnly=true;
                return true;
            }
            if(Diagnostics.active())merged++;e.announce=false;e.track.announced=true;
            e.track.reminder=e.track.reaccelerated=false;
            e.track.voice=e.voice=null;return false;
        }
        if(!db.groupedBumps && e.kind==64 && opt.allows(65,speed)){
            // Only a spoken bump needs its neighbours. Search the narrow
            // latitude band around it, independent of their own warning ranges.
            int y=db.word(p+4),pad=(int)Math.ceil(BUMP_GAP*1e6/METRES);
            int end=db.first(y+pad+1);
            for(int q=db.first(y-pad);q<end;q+=CameraDB.STEP){
                if(q!=p && bump(db.kind(q)) && adjacent(p,q,course,true)){
                    e.kind=65;break;
                }
            }
        }
        return true;
    }
    private int expected, sectionLimit, endpoint;
    private long sectionStart;
    private double sectionMetres, nearestEnd;
    private static final class Track {
        int p, metres;
        long seen=-1;
        double support,lastDistance,lat,lon;
        // Accumulate time backed by measured closing distance. An isolated
        // fix can contribute at most one second, and a gap never adds time.
        void observe(long previous,double distance,double dt,double mps,boolean aligned){
            if(!aligned)support*=.55;
            else{
                double duration=Math.min(1,dt);
                if(!active && seen==previous && previous>=0){
                    // Allow for small GPS errors and speed sensor latency.
                    double closed=Math.max(0,lastDistance-distance);
                    duration=Math.min(duration,1.15*closed/mps);
                }else if(!active)support=0;
                support=Math.min(6,support+duration);
            }
            lastDistance=distance;
        }
        boolean active, announced, passed, finished, crossed, ahead, resumed, retry;
        boolean quiet,reminder,reminded,reaccelerated,adaptive,braking;
        int heading,approachCourse,series;
        Voice voice;
    }
    // Each approach owns its playback result. A late result from the audio
    // worker must never change the next target, even if it has the same type.
    static final class Voice {
        volatile boolean completed=true; // synchronous players
        volatile boolean passed;
        volatile long infoAt=-1;
        volatile boolean interrupted,deferred,withdrawn;
        boolean camera;
        volatile long retryAfter=-1;
        volatile long usefulUntil=Long.MAX_VALUE;
        volatile long positionUntil=Long.MAX_VALUE;
        boolean expired(long now){return passed || withdrawn || now>=positionUntil || now>=usefulUntil;}
        String shortSignal,shortPhrase;
        int speechMs;
        volatile boolean signalOnly;
    }
    public static final class Event {
        public int id, kind, mode, distance, limit, average, averageLimit;
        public int voiceLimit=-1,controls;
        public boolean announce, over, beep, doubleBeep, rear, sectionStart, grouped;
        public String notice;
        Voice voice;
        // The visible runner-up stays visible after the audio request.
        Event next, pending;
        Track track;
        boolean resumed, brief, toneOnly, quiet, speedCamera;
        long positionAt=-1;
    }
    public Detector(CameraDB database) { db=database; nearby=new Nearby(database); }
    private long paused=-1;
    private double pausedLat,pausedLon;
    private Track[] held;
    private long resumedAt=-1;
    // Only requests admitted to the player enter this bounded history. A track
    // carries its last observed distance and direction up to loss of contact.
    private final Track[] recent=new Track[8];
    private int cursor;
    void remember(Event e){
        e.track.reaccelerated=false;
        if(e.track.reminder){
            e.track.reminded=true;
            e.track.reminder=false;
        }
        if(e.track.series>65535 && !e.toneOnly){
            int slot=-1;
            for(int i=0;i<chains.length;i++){
                if(chains[i]!=null && (chains[i].series&65535)==(e.track.series&65535))slot=i;
            }
            if(slot<0){slot=chainCursor;chainCursor=(chainCursor+1)%chains.length;}
            chains[slot]=e.track;
        }else if(!db.groupedBumps && bump(e.kind)){
            bumpAt=e.track.seen;bumpCourse=e.track.heading;bumpRow=e.track.p;
        }
        e.track.approachCourse=e.track.heading;
        remember(e.track);
    }
    private void remember(Track t){
        for(int i=0;i<recent.length;i++){
            if(recent[i]!=null && recent[i].p==t.p){recent[i]=t;return;}
        }
        recent[cursor]=t;
        cursor=(cursor+1)%recent.length;
    }
    private void resume(Track t,int course,long now){
        if(!t.ahead)return;
        if(held!=null && (now<resumedAt || now-resumedAt>8000))held=null;
        Track old=null;
        if(held!=null)for(int i=0;i<held.length;i++){
            if(held[i]!=null && held[i].p==t.p){old=held[i];held[i]=null;break;}
        }
        if(old==null)for(int i=0;i<recent.length;i++){
            if(recent[i]!=null && recent[i].p==t.p){old=recent[i];break;}
        }
        if(old==null || !old.ahead || old.passed || t.metres>old.metres+25 ||
                delta(course-old.approachCourse)>60)return;
        t.adaptive=old.adaptive;
        t.quiet=old.quiet;
        if(!old.announced)return;
        t.approachCourse=old.approachCourse;
        t.retry=old.retry;
        t.reminded=old.reminded;
        t.voice=old.voice;
        if(t.voice!=null && t.voice.withdrawn){t.voice=null;return;}
        if(t.voice!=null && t.voice.interrupted && !t.retry){
            t.retry=true;
            return;
        }
        t.announced=t.resumed=true;
        remember(t);
    }
    void pause(long now){
        path.reset();
        if(last>=0 && paused<0){
            paused=now;resumedAt=-1;
            pausedLat=lastLat;pausedLon=lastLon;
            held=trackCount==0?null:new Track[trackCount];
            for(int i=0;i<trackCount;i++){
                Track t=tracks[i];
                if(t.active && t.ahead && t.seen==last && (t.announced || t.adaptive)){
                    if(!t.announced)t.approachCourse=t.heading;
                    held[i]=t;
                }
            }
        }
        while(trackCount>0)tracks[--trackCount]=null;
        if(paused>=0 && (now<paused || now-paused>240000))reset();
    }
    // A confirmed object can remain visible in a queue. Only project its
    // distance; never acquire a target, add confidence, cross it or emit audio.
    private Event heldEvent(Event e,double lat,double lon){
        if(e==null || e.track==null || e.rear || e.averageLimit!=0)return null;
        Track t=e.track;
        if(!t.ahead || t.passed)return null;
        double c=Math.cos(t.heading*RAD),s=Math.sin(t.heading*RAD),scale=METRES*Math.cos(lat*RAD);
        double n=(t.lat-lat)*METRES,x=(t.lon-lon)*scale;
        double originalN=(t.lat-pausedLat)*METRES,originalE=(t.lon-pausedLon)*scale;
        int metres=(int)Math.round(Math.sqrt(n*n+x*x));
        if(n*c+x*s<1 || metres<1 || metres>t.metres+15 ||
                Math.abs(x*c-n*s)>Math.abs(originalE*c-originalN*s)+12)return null;
        Event h=new Event();
        h.id=e.id;h.kind=e.kind;h.mode=e.mode;h.distance=metres;
        h.limit=e.limit;h.controls=e.controls;h.voiceLimit=e.voiceLimit;h.grouped=e.grouped;h.track=t;
        return h;
    }
    Event hold(Event e,long now,double lat,double lon){
        pause(now);
        if(held!=null)for(int i=0;i<held.length;i++){
            Track t=held[i];
            if(t!=null && t.adaptive){
                t.quiet=true;
                if(t.voice!=null && !t.voice.completed)withdraw(t,bump(db.kind(t.p)));
            }
        }
        Event h=heldEvent(e,lat,lon);
        if(h==null)return null;
        if(e.next!=null)h.next=heldEvent(e.next,lat,lon);
        // Fresh stationary observations keep the same approach alive even
        // through a long traffic light. Stale input cannot refresh this lease.
        paused=last=now;lastLat=lat;lastLon=lon;
        return h;
    }
    public void reset() {
        for(int i=0;i<recent.length;i++)recent[i]=null;
        for(int i=0;i<chains.length;i++)chains[i]=null;
        signalLost();
    }
    void signalLost() {
        path.reset();
        paused=-1;held=null;resumedAt=-1;
        while (trackCount>0) tracks[--trackCount]=null;
        last=bumpAt=-1;expected=0; sectionMetres=0;
    }
    static double delta(double x) { return Math.abs((x+540)%360-180); }
    private int find(int p) {
        for (int i=0;i<trackCount;i++) if (tracks[i].p==p) return i;
        return -1;
    }
    boolean tracking(Voice voice,int id,long now){
        for(int i=0;i<trackCount;i++){
            Track t=tracks[i];
            if(!t.active || !t.ahead || t.seen!=now)continue;
            if(voice!=null?t.voice==voice:db.word(t.p)==id)return true;
        }
        return false;
    }
    private Track add(int p) {
        if (trackCount==tracks.length) {
            Track[] larger=new Track[trackCount*2];
            System.arraycopy(tracks,0,larger,0,trackCount);
            tracks=larger;
        }
        Track t=new Track(); t.p=p;
        tracks[trackCount++]=t;
        return t;
    }
    private void remove(int index) {
        tracks[index]=tracks[--trackCount];
        tracks[trackCount]=null;
    }
    private double remaining(double lat,double lon) {
        double n=(db.word(endpoint+4)*.000001-lat)*METRES;
        double e=(db.word(endpoint+8)*.000001-lon)*METRES*Math.cos(lat*RAD);
        return Math.sqrt(n*n+e*e);
    }
    private void cross(int p,long now) {
        int role=db.u(p+28);
        if (role==1 || (role==2 && expected==db.word(p))) {
            expected=db.word(p+12); sectionStart=now;
            sectionMetres=0; sectionLimit=db.u(p+25);
            endpoint=db.sectionMarker(expected);
            if (endpoint<0 || sectionLimit==0) expected=0;
            else nearestEnd=remaining(lastLat,lastLon);
        } else if (role==3 && expected==db.word(p)) expected=0;
    }
    public Event update(Settings opt,long now,double lat,double lon,double speed,double heading) {
        return update(opt,now,lat,lon,speed,heading,speed);
    }
    static boolean exceeded(double kmh,int limit,int margin) {
        return limit>0 && (float)kmh>limit+margin;
    }
    // Keep the crossing itself tied to a measured speed. Only shorten the
    // audio budget when accelerating, extrapolating at most two seconds.
    static long windowMs(int metres,double kmh,double acceleration){
        double v=kmh/3.6;
        if(acceleration<=0)return (long)(metres*3600.0/kmh);
        if(metres<=2*(v+acceleration))
            return (long)(2000*metres/(v+Math.sqrt(v*v+2*acceleration*metres)));
        return (long)(1000*(metres+2*acceleration)/(v+2*acceleration));
    }
    // Drop requests still waiting on NAV without consuming the channel retry.
    private void withdraw(Track t,boolean roadBump){
        if(t.voice==null || t.voice.completed || t.voice.infoAt>=0)return;
        t.voice.withdrawn=true;
        t.voice=null;
        t.retry=false;
        // A cancelled reminder must not re-arm the original phrase.
        t.announced=t.reminded;
        t.reminded=false;
        if(!t.announced && roadBump){
            for(int i=0;i<chains.length;i++)if(chains[i]==t)chains[i]=null;
            if(bumpRow==t.p)bumpAt=-1;
        }
    }
    // Audio eligibility belongs to each approach, including a runner-up.
    // Never mark an intentionally silent approach as heard.
    private void adapt(Track t,int kind,Settings opt,double speed,double acceleration,boolean visual){
        boolean roadBump=bump(kind);
        int limit=kind==1?db.u(t.p+24):0;
        // Exclude mixed junction controls, missing limits and section markers.
        t.adaptive=visual && (roadBump || limit>0 && db.u(t.p+25)==0 && db.u(t.p+28)==0);
        t.braking=t.adaptive && acceleration<=-1.4;
        boolean quiet=t.adaptive && (roadBump?
            speed<=20 || speed<=25 && (t.quiet || t.braking):
            !exceeded(speed,limit,opt.beeper?opt.margin:0));
        if(quiet)withdraw(t,roadBump);
        if(t.adaptive && roadBump && t.quiet && !quiet && !t.reminded){
            // An unannounced isolated bump still gets its first spoken cue.
            t.reaccelerated=true;
            if(t.announced){
                t.reminder=true;
                t.announced=false;
            }
        }
        if(!t.adaptive || quiet){
            if(t.reminder)t.announced=true;
            t.reminder=t.reaccelerated=false;
        }
        t.quiet=quiet;
    }
    // A speed callback can change the audible state of the confirmed
    // camera only. It never advances geometry, reads the map or posts HUD.
    Event speedChange(Event shown,Settings s,boolean above,int remaining){
        Track t=shown.track;
        if(t.adaptive){
            t.quiet=!above;
            if(!above)withdraw(t,false);
        }
        Event e=new Event();
        e.id=shown.id;e.kind=shown.kind;e.limit=shown.limit;e.mode=shown.mode;
        e.track=t;e.voice=t.voice;e.distance=remaining;e.positionAt=t.seen;
        e.quiet=t.quiet;e.over=s.beeper && above;e.brief=true;
        e.announce=above && t.adaptive && canSpeak(t,s);
        return e;
    }
    int currentLimit(int p,int kind) {
        int limit=db.u(p+24);
        if (limit==0 && (kind==4 || kind==41 || kind==42 || kind==43)) return db.u(p+25);
        return limit;
    }
    Event update(Settings opt,long now,double lat,double lon,double speed,double heading,double current) {
        return update(opt,now,lat,lon,speed,heading,current,null);
    }
    Event update(Settings opt,long now,double lat,double lon,double speed,double heading,double current,Trajectory.Arc arc) {
        return update(opt,now,lat,lon,speed,heading,current,arc,null,0);
    }
    Event update(Settings opt,long now,double lat,double lon,double speed,double heading,double current,Trajectory.Arc arc,
                 Projection projection,double acceleration) {
        if (!opt.enabled || now<0 || !(lat>=-90 && lat<=90 && lon>=-180 && lon<=180 &&
            speed>=0 && speed<=300 && current>=0 && current<=300 &&
            heading>=0 && heading<360) || (lat==0 && lon==0)) {
            reset(); return null;
        }
        if(paused>=0) {
            double dy=(lat-lastLat)*METRES,dx=(lon-lastLon)*METRES*Math.cos(lat*RAD);
            if(now<paused || now-paused>240000 || dx*dx+dy*dy>10000)reset();
            else {
                // Include time spent stopped in an active average speed section.
                // Only the small displacement since the last position is counted.
                paused=-1;resumedAt=now;
                last=now-1000;
            }
        }
        if (last>=0 && now==last) return null;
        if (last>=0 && (now<last || now-last>Gps.GAP_MS)) { reset(); return null; }
        long previous=last;
        double movedN=0,movedE=0,travelled=0;
        double scale=METRES*Math.cos(lat*RAD);
        double dt=last<0?1:(now-last)*.001;
        if (last>=0) {
            movedN=(lat-lastLat)*METRES; movedE=(lon-lastLon)*scale;
            travelled=Math.sqrt(movedN*movedN+movedE*movedE);
            if (travelled>90*dt+15) { reset(); return null; }
            if (expected!=0) {
                if (speed>=3) sectionMetres+=travelled;
                double distance=remaining(lat,lon);
                if (distance<nearestEnd) nearestEnd=distance;
                if (distance>nearestEnd+150 || now-sectionStart>1800000 || sectionMetres>50000) expected=0;
            }
            if (travelled==0 && speed>=3) return null;
            path.move(movedE,movedN,travelled);
        }
        last=now; lastLat=lat; lastLon=lon;
        if (speed<3) { if(Diagnostics.active())slow++;return null; }
        int count=nearby.select(lat,lon,opt.distance);
        int course=(int)Math.round(heading)%360;
        for(int i=0;i<recent.length;i++){
            Track old=recent[i];
            if(old==null)continue;
            if(old.passed || now<old.seen || now-old.seen>45000 ||
                delta(course-old.approachCourse)>120)recent[i]=null;
            else if(old.seen!=previous){
                double n=(old.lat-lat)*METRES,e=(old.lon-lon)*scale;
                int limit=old.metres+25;
                if(n*n+e*e>limit*limit)recent[i]=null;
            }
        }
        double mps=speed/3.6;
        Track best=null;
        Track speeding=null,priority=null;
        int activeCount=0;
        int advance=opt.advance(),fixed=opt.fixedDistance();
        String notice=null;
        boolean passedVoice=false,visual=false;
        for (int j=0;j<count;j++) {
            int p=nearby.at(j);
            double cameraLon=db.word(p+8)*.000001,cameraLat=db.word(p+4)*.000001;
            double east=(cameraLon-lon)*scale, north=(cameraLat-lat)*METRES;
            double r2=east*east+north*north;
            // Use the same local displacement in the coarse and precise gates.
            if (r2>Nearby.REACH*Nearby.REACH) continue;
            int mode=db.u(p+27);
            int range=db.small(p+20)+advance, back=db.small(p+22);
            // Only a two-way approach uses back as a second warning range.
            // For rear-facing cameras it bounds tracking after passing.
            if(mode==2)back+=advance;
            int index=find(p);
            Track t=index<0?null:tracks[index];
            double bound=1.1*(fixed==0?Math.max(range,back):fixed)+5;
            if (t==null && r2>bound*bound) continue;
            int kind=db.kind(p);
            boolean roadBump=bump(kind);
            if (!opt.allows(kind,current)) {
                if(Diagnostics.replay())Diagnostics.replay("skip t="+now+" id="+db.word(p)+" reason=group");
                if(roadBump)if(Diagnostics.active())filtered++;
                continue;
            }
            // The next limit is not yet in force. Suppress its warning when already slow enough.
            if (kind==725 && current<=db.u(p+24)) continue;
            int dir=db.small(p+18);
            double turn=mode==0?0:delta(course-dir);
            if (mode==2) turn=Math.min(turn,180-turn);
            int acquire=roadBump?35:25;
            if(roadBump && turn>acquire)if(Diagnostics.active())turns++;
            // Predictions affect acquisition only. Never move a pass, start
            // a section, or cancel a confirmed warning on predicted motion.
            boolean acquiringTarget=t==null || !t.active;
            boolean predict=acquiringTarget && arc!=null && db.fullExport && turn<=60 &&
                (kind==1 || kind==3) && mode!=0 && mode!=2 && db.u(p+28)==0;
            if(!predict && turn>acquire){
                if(turn>45 && t!=null)remove(index);
                if(turn>45 || acquiringTarget)continue;
            }
            geometry.target(east,north);
            int r=geometry.metres;
            if (r>(db.fullExport?EXPORT_RANGE:1600)+advance) continue;
            int along=geometry.forward(course);
            boolean rear=mode==3 || mode==4;
            if (t==null && along<0) continue;
            boolean inside=geometry.covers(mode,dir,db.u(p+26),range,back,fixed,advance);
            int forecast=inside && predict?arc.approach(east,north,dir,geometry.bearing,course):0;
            if(forecast!=0 && Diagnostics.replay())Diagnostics.replay("arc t="+now+" id="+db.word(p)+
                " approach="+forecast+" metres="+r);
            if(predict && (forecast<0 || turn>acquire && forecast==0)){
                if(turn>45 && t!=null)remove(index);
                continue;
            }
            boolean confirmOffset=false;
            if(inside && db.fullExport && mode!=0 && acquiringTarget){
                double aim=delta(course-geometry.bearing);
                boolean onLine=forecast>0 && geometry.side<10 ||
                    previous<0 && geometry.side<=20 && aim*2<turn && r*aim*RAD<=6;
                // A short diagonal crossing may still be in the coverage area.
                boolean diagonal=kind==1 && mode==1 && turn>=10 && r<=180 && aim>turn &&
                    Math.abs(east*movedN-north*movedE)>10*travelled;
                if(!onLine && (diagonal || path.separate(geometry,east,north,kind==3))){
                    if(Diagnostics.replay())Diagnostics.replay("skip t="+now+" id="+db.word(p)+
                        " reason=path side="+(float)geometry.side+" m="+r+" course="+course+" dir="+dir);
                    continue;
                }
                confirmOffset=!onLine && path.needsBaseline(geometry) && (t==null || t.seen!=previous);
            }
            boolean converging=false;
            if((!inside || turn>25) && db.fullExport && mode!=0 && t!=null && t.active && t.seen==previous &&
                    along>0 && r<t.metres && Kinds.group(kind)==Kinds.CAMERAS){
                // On a bend the car can point closer to the camera than to
                // its recorded road direction. Only retain a confirmed track.
                double aim=delta(course-geometry.bearing);
                converging=turn<=35 && aim<turn;
                if(!inside && geometry.side<=geometry.width+Math.min(aim<=20?22:18,r/10)){
                    // Small lateral tolerance for a noisy step after alignment.
                    double prior=delta(t.heading-dir);
                    if(mode==2)prior=Math.min(prior,180-prior);
                    if(turn<=25 || converging || turn<=35 && aim<=35 && prior<=15 &&
                            geometry.side<=geometry.width+1+r/115)inside=true;
                }
            }
            // A known section may lose the narrow end one fix before crossing.
            boolean section=db.u(p+28)!=0;
            boolean close=(section || db.fullExport && mode!=0 && Kinds.group(kind)==Kinds.CAMERAS) &&
                t!=null && t.active && t.seen==previous && along>=-5 && along<=160 && r<=t.metres+1 &&
                (turn<=12 && Math.abs(east*movedN-north*movedE)<=15*travelled
                || db.fullExport && turn<=35 && geometry.side<=12);
            if(close && along> -5)inside=true;
            // At exactly -5 m the cone can already exclude this fix. Do not
            // lose the crossing, or end other tracks still inside their zone.
            boolean passed=along < -5 || (along==-5 && !rear && !inside);
            if (passed && t!=null && t.active && !t.passed && t.metres<Math.max(100,speed*dt/3.6+30)) {
                // A change of bearing alone cannot start an average-speed section.
                if ((db.u(p+28)!=0 || Kinds.passVoice(kind)) && t.seen==previous) {
                    double len2=movedE*movedE+movedN*movedN;
                    double f=len2==0?0:Math.max(0,Math.min(1,-(east*movedE+north*movedN)/len2));
                    double dx=east+f*movedE, dy=north+f*movedN;
                    double radius=section && turn<=12?15:10;
                    t.crossed=dx*dx+dy*dy<=radius*radius;
                    if (t.crossed && db.u(p+28)!=0) {
                        if (expected==db.word(p) && db.u(p+28)==3 && kind!=42)
                            notice=(opt.voice==2?"danil_rus/":"")+"average_speed_section_finish.mp3";
                        cross(p,now);
                    }
                }
                t.passed=true;
                if(t.voice!=null)t.voice.passed=true;
            }
            boolean outside=rear?along < -back:passed;
            if (t!=null && t.passed && !t.finished && outside) {
                t.finished=true;
                if (opt.passVoice && t.crossed && t.voice!=null && t.voice.completed && !t.voice.signalOnly && Kinds.passVoice(kind))
                    passedVoice=true;
            }
            if (outside || !inside) {
                if(roadBump && !outside)if(Diagnostics.active())outsideZone++;
                continue;
            }
            if (t==null) {
                t=add(p);
                t.lat=cameraLat;t.lon=cameraLon;
            }
            t.observe(previous,geometry.distance,dt,mps,turn<=acquire || forecast>0 || converging);
            t.metres=r; t.seen=now; t.ahead=along>0 && !t.passed; t.heading=course;
            if(roadBump)t.series=db.bumpSeries(p,course);
            if(!t.active && !confirmOffset && along>=0 && t.support>=RoadApproach.required(r-advance,mps,roadBump)){
                t.active=true;
                resume(t,course,now);
            }
            if(t.active && t.ahead && (kind==1 || roadBump)){
                if(projection!=null){
                    visual=projection.radarAvailable();
                    projection=null;
                }
                if(visual || t.adaptive)adapt(t,kind,opt,current,acceleration,visual);
            }
            if(roadBump && !t.active)if(Diagnostics.active())acquiring++;
            // Keep the worker's start deadline current during NAV arbitration.
            // A braking car can still have time for the complete instruction.
            if(t.ahead && t.voice!=null && !t.voice.completed && current>0){
                if(now>=t.voice.positionUntil)withdraw(t,false);
                else {
                    t.voice.usefulUntil=now+windowMs(r,current,acceleration);
                    t.voice.positionUntil=Long.MAX_VALUE;
                }
            }
            // A refused channel is different from a played warning. Retry
            // once, only on a new fix of the same forward camera.
            if(t.active && t.ahead && !t.passed && t.announced && !t.retry &&
                    Kinds.group(kind)==Kinds.CAMERAS && t.voice!=null &&
                    !t.voice.completed && t.voice.retryAfter>=0 && now>=t.voice.retryAfter){
                t.announced=false;
                if(!t.voice.deferred)t.retry=true;
            }
            if (t.active && (!t.passed || rear)) {
                activeCount++;
                // Keep the spoken limit, volume and distance attached to the
                // same camera that triggers the beep.
                if (opt.beeper && Kinds.group(kind)==Kinds.CAMERAS &&
                        exceeded(current,currentLimit(p,kind),opt.margin) &&
                        (speeding==null || (speeding.passed && !t.passed) ||
                        (speeding.passed==t.passed && r<speeding.metres))) speeding=t;
                if(t.ahead && (kind==7 || Kinds.group(kind)==Kinds.CAMERAS)
                        && (priority==null || r<priority.metres))priority=t;
                boolean tie=best!=null && r==best.metres && Kinds.group(kind)==Kinds.CAMERAS &&
                    Kinds.group(db.kind(best.p))!=Kinds.CAMERAS;
                if (best==null || (best.passed && !t.passed) ||
                        (best.passed==t.passed && (r<best.metres || tie))) best=t;
            }
        }
        // A short cluster competes for the same few seconds of speech.
        // Anchor the window at the nearest point, never at the last winner.
        int window=(int)Math.max(20,Math.min(60,current*3/3.6));
        if(activeCount>1){
            best=prefer(best,null,now,window);
            if (priority!=null && db.kind(best.p)==721 && priority.metres<=best.metres+60)
                best=priority;
            if (speeding!=null && Kinds.group(db.kind(best.p))==Kinds.CAMERAS)best=speeding;
            if(best.ahead && (db.kind(best.p)==1 || db.kind(best.p)==3))coveredLimit(best,now);
        }
        for (int i=trackCount-1;i>=0;i--) {
            Track t=tracks[i];
            if(now>t.seen)t.support*=.55;
            if(t.support<.2 || now-t.seen>2500)remove(i);
        }
        // Only close the last alert. A section finish has its own recording.
        if (passedVoice && best==null && expected==0 && notice==null)
            notice=(opt.voice==2?"danil_rus/":"")+"cam_stop_voice.mp3";
        if (opt.voice==0 || opt.voice==3 || opt.volume==0) notice=null;
        if (best==null && expected==0 && notice==null) return null;
        Event e=new Event();
        if (best!=null) {
            fill(e,best,opt,current,activeCount>1);
            if(e.announce)issue(e,opt);
            if(e.grouped) {
                Track second=null, pending=null;
                for(int i=0;i<trackCount;i++){
                    Track t=tracks[i];
                    if(t==best || !t.active || t.seen!=now || !t.ahead)continue;
                    if(priority!=null && db.kind(t.p)==721 && Math.abs(priority.metres-t.metres)<=60)continue;
                    if(second==null || t.metres<second.metres)second=t;
                    if(!t.announced && (pending==null || t.metres<pending.metres) &&
                       canSpeak(t,opt))pending=t;
                }
                if(second!=null){
                    e.next=new Event();
                    fill(e.next,second,opt,current,true);
                }
                if(pending!=null)pending=prefer(pending,best,now,window);
                if(pending==second)e.pending=e.next;
                else if(pending!=null){
                    e.pending=new Event();
                    fill(e.pending,pending,opt,current,true);
                }
            }
        }
        if (!e.announce) e.notice=notice;
        double average=0;
        if (expected!=0) {
            e.averageLimit=sectionLimit;
            if (now>sectionStart) average=sectionMetres*3600/(now-sectionStart);
            e.average=(int)Math.round(average);
        }
        e.over=exceeded(current,e.limit,opt.margin) || exceeded(average,e.averageLimit,opt.margin);
        return e;
    }

    private static int rank(int kind){
        if(Kinds.group(kind)==Kinds.CAMERAS)return 4;
        if(Kinds.group(kind)==4 || kind==706 || kind==720 || kind==761 ||
                kind==703 || kind==733 || kind==756)return 3;
        if(kind==725)return 2;
        return Kinds.group(kind)==8?0:1;
    }
    // The second choice must be a fresh, unsaid object. In particular,
    // a camera already being announced cannot displace the next warning.
    private Track prefer(Track nearest,Track first,long now,int window){
        if(!nearest.ahead)return nearest;
        Track winner=nearest;
        int top=rank(db.kind(nearest.p));
        for(int i=0;i<trackCount;i++){
            Track t=tracks[i];
            if(t==first || !t.active || !t.ahead || t.seen!=now ||
                    t.metres>nearest.metres+window || first!=null && (t.announced || t.quiet))continue;
            int kind=db.kind(t.p);
            if(first!=null && kind==721)continue;
            int value=rank(kind);
            if(value>top || value==top && (t.metres<winner.metres ||
                    t.metres==winner.metres && t.p<winner.p)){
                winner=t;top=value;
            }
        }
        return winner;
    }
    private static boolean heard(Voice v,long now){
        return !v.signalOnly && (v.completed || !v.interrupted && v.retryAfter<0 && v.infoAt>=0 && now>=v.infoAt);
    }
    // Keep a different speed, a sign farther down the road, or a limit
    // that never made it through VW audio arbitration.
    private void coveredLimit(Track camera,long now){
        Voice v=camera.voice;
        int limit=db.u(camera.p+24);
        if(limit<20 || limit>130 || limit%10!=0 || v==null || !heard(v,now))return;
        for(int i=0;i<trackCount;i++){
            Track t=tracks[i];
            if(t.announced || !t.active || !t.ahead || t.seen!=now || db.kind(t.p)!=725 ||
                    db.u(t.p+24)!=limit || Math.abs(camera.metres-t.metres)>20)continue;
            double n=(camera.lat-t.lat)*METRES,e=(camera.lon-t.lon)*METRES*Math.cos(lastLat*RAD);
            if(n*n+e*e<=400)t.announced=true;
        }
    }
    private boolean canSpeak(Track t,Settings opt){
        return t.ahead && !t.quiet && !t.announced && opt.voice!=0 && opt.volume>0;
    }
    private void fill(Event e,Track t,Settings opt,double current,boolean grouped){
        int p=t.p;
        e.track=t;
        e.id=db.word(p); e.kind=db.kind(p); e.limit=db.u(p+24); e.mode=db.u(p+27);
        if(e.kind==64 && t.series>65535)e.kind=65;
        e.grouped=grouped; e.distance=t.metres; e.rear=t.passed;
        int avg=db.u(p+25);
        e.speedCamera=e.kind==1 && t.ahead && e.limit>0 && avg==0 && db.u(p+28)==0;
        e.announce=canSpeak(t,opt);
        e.quiet=t.quiet;
        e.brief=t.retry || t.braking;
        e.toneOnly=t.reminder;
        e.resumed=t.resumed; t.resumed=false;
        e.sectionStart=db.u(p+28)==1 && avg>0 && e.kind!=4 && e.kind!=41 && e.kind!=43;
        e.voice=t.voice;
        if(e.kind==4 || e.kind==41 || e.kind==42)
            e.voiceLimit=e.limit>0 && avg>0?Math.min(e.limit,avg):avg;
        e.limit=currentLimit(p,e.kind);
        if(e.kind==3)e.controls=db.junctionControls(p);
        if(e.kind==725){e.voiceLimit=e.limit;e.limit=0;}
    }
    static void issue(Event e,Settings opt){
        e.track.announced=true;
        if(opt.voice!=3 || e.track.adaptive){
            e.voice=e.track.voice=new Voice();
            e.voice.camera=Kinds.group(e.kind)==Kinds.CAMERAS;
            e.voice.shortSignal=Speech.tone(opt,"alert.mp3");
            e.voice.signalOnly=opt.voice==3 || e.toneOnly;
            // Rounded upper bounds for the compact type + number in both
            // voice banks. The worker measures the chosen PCM at playback.
            e.voice.speechMs=e.kind==1?(opt.voice==2?1650:1900):4700;
        }
    }
    static void toneOnly(Event e){
        e.toneOnly=true;
        if(e.track.adaptive && e.voice!=null)e.voice.signalOnly=true;
        else e.track.voice=e.voice=null;
    }
    // Called only before any request has reached the audio channel.
    static void waitForChannel(Event e){
        e.announce=false; e.track.announced=false; e.voice=e.track.voice=null;
    }
}
