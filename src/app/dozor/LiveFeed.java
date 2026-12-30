package dozor;

/** No VW objects, strings or disk access on the hot path. A position event
 * wakes one consumer. Speed events alone never advance a camera track. */
final class LiveFeed {
    static final int GPS=1, NAV=2, POLL=3;
    static final int POSITION_MS=1250;
    static final class Fix {
        int source,seq,used,state;
        long at,stamp;
        double y,x,hdop,spread,speed,yaw,turn;
        boolean backward,moving,vehicleSpeed,forwardGear,projected;
    }
    interface Input { void close(); }
    private final Fix gps=new Fix(),nav=new Fix();
    private long vehicleAt=-1,gearAt=-1;
    private int gear;
    private double car=-1;
    private Trajectory trajectory;
    private int seq,consumed,accepted;
    private long lastGpsStamp;
    private boolean closed;
    private long watchAt=-1;
    private int watchSource;
    private boolean speedDirty;

    static boolean coords(double y,double x){
        return y>=-90 && y<=90 && x>=-180 && x<=180 && (y!=0 || x!=0);
    }
    static boolean fresh(long now,long at,long limit){
        return at>=0 && now>=at && now-at<=limit;
    }
    void vehicle(long at,int validity,int state,int unit,float value){
        vehicle(at,validity,state,unit,value,Float.NaN,Float.NaN);
    }
    synchronized double vehicle(long at,int validity,int state,int unit,float value,float wheel,float yaw){
        vehicleAt=at;
        car=validity==1 && state==1 && unit==0 && value>=0 && value<=300 ? value : -1;
        if(car>=2 && forward() && fresh(at,gearAt,3000) && !Float.isNaN(wheel) && !Float.isNaN(yaw)){
            if(trajectory==null)trajectory=new Trajectory();
            trajectory.sample(at,car,wheel,yaw);
        }else if(trajectory!=null)trajectory.reset();
        if(watchAt>=0){speedDirty=true;notifyAll();}
        return car;
    }
    synchronized void selector(long at,int value){
        if(trajectory!=null && (!fresh(at,gearAt,3000) || value<4 || value>13))trajectory.reset();
        gearAt=at;gear=value;
        if(watchAt>=0 && !forward()){speedDirty=true;notifyAll();}
    }
    synchronized int selector(long now){return fresh(now,gearAt,3000)?gear:0;}
    synchronized double guidanceSpeed(long now){
        if(closed || !fresh(now,vehicleAt,900) || car<0)return -1;
        return fresh(now,gearAt,3000) && gear>=1 && gear<=3?0:car;
    }
    synchronized boolean stationary(long now){
        return !closed && fresh(now,vehicleAt,1500) && car==0;
    }
    synchronized boolean vehicleSilent(long now,long limit){
        return !fresh(now,vehicleAt,limit);
    }
    synchronized boolean parkedInP(){
        long now=System.currentTimeMillis();
        // P2869 CARVEHICLESTATES GEARTRANSMISSIONMODE_POSITION_P is 1.
        return stationary(now) && fresh(now,gearAt,3000) && gear==1;
    }
    // P2869: D=4, S=5, manual/forward variants=6..13. Unknown is 0.
    private boolean forward(){return gear>=4 && gear<=13;}
    private boolean refreshDue(long now,int quietMs){
        return !closed && car>=0 && car<=2 && vehicleAt>=0 && now>=vehicleAt &&
            (now-vehicleAt>=quietMs || !fresh(now,gearAt,2100));
    }
    synchronized boolean radarRefreshDue(long now){
        // In a queue both signals can go quiet together. Allow for a 250 ms
        // worker wakeup and a reply before the next 1 Hz fix. Inputs rate
        // limits requests, and motion() still requires a fresh speed sample.
        return forward() && refreshDue(now,700);
    }
    synchronized boolean speedRefreshDue(long now){
        // A missed update permits a fresh read, but cannot authorize a frame.
        return refreshDue(now,850);
    }
    synchronized void direct(long at,long stamp,double y,double x,int used,double spread){
        if(closed)return;
        if(stamp<=0 || !coords(y,x) || used<4 || used>128 ||
             !(spread>0 && spread<Double.MAX_VALUE) || spread>=Float.MAX_VALUE){
            gps.seq=0;accepted=0;notifyAll();return;
        }
        if(stamp==lastGpsStamp)return;
        if(stamp<lastGpsStamp || !fresh(at,gps.at,2200))accepted=0;
        lastGpsStamp=stamp;
        if(accepted<2)accepted++;
        gps.stamp=stamp;gps.at=at;gps.seq=++seq;gps.y=y;gps.x=x;gps.used=used;
        gps.hdop=Double.NaN;gps.spread=spread;gps.state=Gps.THREE_D;
        notifyAll();
    }
    synchronized void noGps(){gps.seq=accepted=0;lastGpsStamp=0;notifyAll();}
    synchronized void navigation(long at,int state,int lat,int lon,int used,double hdop,int raw){
        if(closed)return;
        nav.at=at;nav.seq=++seq;nav.state=state;
        // P2869 NaviHelper.dsiToDecimal divides the signed DSI value by this constant.
        nav.y=lat/11930464.0;nav.x=lon/11930464.0;
        nav.used=used;nav.hdop=hdop;nav.speed=raw>=0 && raw<=8333 ? raw*.036 : -1;
        nav.backward=raw<0 && raw>=-2000;
        notifyAll();
    }
    // A snapshot does not consume the next fix or change radar preference.
    synchronized boolean positions(Fix direct,Fix dsi){
        if(closed)return false;
        direct.seq=accepted>=2?gps.seq:0;
        direct.y=gps.y;direct.x=gps.x;direct.at=gps.at;direct.stamp=gps.stamp;
        direct.used=gps.used;direct.spread=gps.spread;
        dsi.seq=nav.seq;dsi.at=nav.at;dsi.state=nav.state;dsi.used=nav.used;
        dsi.y=nav.y;dsi.x=nav.x;
        return true;
    }
    private Fix preferred(long now){
        if(accepted>=2 && gps.seq!=0 && fresh(now,gps.at,2200))return gps;
        if(nav.seq!=0 && fresh(now,nav.at,2200))return nav;
        return null;
    }
    // The DSI callback only wakes the resident. Coalesce speed changes
    // without synthesizing positions or consuming the next GPS update.
    synchronized void watchSpeed(Fix fix,boolean enabled){
        watchAt=enabled?fix.at:-1;watchSource=fix.source;
        speedDirty=enabled && vehicleAt>watchAt;
    }
    // NaN = no new sample, -1 = the watched approach is no longer usable.
    synchronized double takeSpeed(long now){
        if(watchAt<0 || closed)return Double.NaN;
        Fix p=preferred(now);
        if(p!=null && p.seq!=consumed)return Double.NaN; // A fix arrived during this tick.
        boolean same=watchSource==POLL?p==null:p!=null && p.at==watchAt && p==(watchSource==GPS?gps:nav);
        if(!same || !fresh(now,watchAt,POSITION_MS-1) || !forward() || !fresh(now,gearAt,3000)){
            watchAt=-1;speedDirty=false;return -1;
        }
        if(!speedDirty)return Double.NaN;
        speedDirty=false;
        if(vehicleAt<=watchAt || !fresh(now,vehicleAt,350))return Double.NaN;
        return car;
    }
    private void motion(Fix out,long now,double alternative,boolean negative){
        boolean selector=fresh(now,gearAt,3000);
        out.backward=(selector && (gear==1 || gear==2 || gear==3)) || negative;
        out.forwardGear=selector && forward() && !negative;
        out.vehicleSpeed=fresh(now,vehicleAt,350) && car>=0;
        double measured=out.vehicleSpeed ? car : alternative;
        // Suppress forward warnings in reverse but never mistake motion for parking.
        out.moving=measured>0 || negative;
        out.speed=out.backward ? 0 : measured;
        out.projected=out.source==GPS && out.vehicleSpeed && out.forwardGear && car>=5 && car<=50 &&
            trajectory!=null && trajectory.copy(out,now);
    }
    synchronized void polled(Fix out,long now,int raw){
        out.source=POLL;out.at=now;out.spread=Double.NaN;
        motion(out,now,raw>=0 && raw<=8333?raw*.036:-1,raw<0 && raw>=-2000);
    }
    // 0 = use gateway fallback, -1 = already processed, 1 = one fresh observation.
    synchronized int take(long now,Fix out){
        Fix p=preferred(now);
        if(p==null)return 0;
        if(consumed==p.seq)return -1;
        consumed=p.seq;
        out.source=p==gps?GPS:NAV;out.at=p.at;out.stamp=p.stamp;
        out.y=p.y;out.x=p.x;out.state=p.state;out.used=p.used;out.hdop=p.hdop;out.spread=p.spread;
        boolean usable=nav.seq!=0 && nav.state==Gps.THREE_D && fresh(now,nav.at,1400);
        motion(out,now,usable?nav.speed:-1,usable && nav.backward);
        return 1;
    }
    synchronized void await(long now,long delay)throws InterruptedException {
        Fix current=preferred(now);
        if(!closed && !speedDirty && delay>0 && (current==null || consumed==current.seq))wait(delay);
    }
    synchronized void close(){closed=true;notifyAll();}
}
