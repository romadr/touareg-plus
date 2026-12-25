package dozor;

/** Quality and motion gate for P2869. Times are position callback times, or poll times on the legacy fallback.
 * State 0..4 follows org.dsi.ifc.nav.Constants. HDOP is dimensionless. */
public final class Gps {
    public static final int DEMO=-2, UNAVAILABLE=-1, NO_FIX=0, TWO_D=1, THREE_D=2, ANTENNA=3, ERROR=4;
    public static final int WAIT=0, MOVE=1, CLEAR=2;
    static final long GAP_MS=3500;
    static final double METRES=6372795.0*Math.PI/180;
    private long seen=-1, anchor=-1;
    private double lat,lon,metresPerSecond,legSpeed;
    private int course,legBearing,priorBearing;
    private double legN,legE;
    private long legTime;
    private boolean leg,good,frozen,carLeg,verifiedLeg;
    private double acceleration;
    private long shortMs;
    private double shortN,shortE,shortSpeed;
    private String status="Поиск GPS", diagnostic="search";

    public boolean good() { return good; }
    public String status() { return status; }
    String diagnostic() { return diagnostic; }
    private int hold(String code) { diagnostic=code; return WAIT; }
    public double speed() { return metresPerSecond*3.6; }
    /** Only after MOVE. Don't delay a threshold crossing by averaging in the previous leg. */
    double latestSpeed() { return legSpeed*3.6; }
    double acceleration() { return acceleration; }
    public double heading() { return course; }
    private final Trajectory.Arc arc=new Trajectory.Arc();
    Trajectory.Arc forecast(LiveFeed.Fix f){
        if(!verifiedLeg || f==null || !f.projected || f.source!=LiveFeed.GPS)return null;
        arc.project(legBearing,legTime,f);
        return arc;
    }
    public void reset() { seen=-1; good=false; clear("Поиск GPS","search"); }
    private int clear(String reason,String code) {
        shortMs=0; anchor=-1; leg=frozen=carLeg=verifiedLeg=false;
        acceleration=0;
        legSpeed=metresPerSecond=course=0;
        status=reason; diagnostic=code;
        return CLEAR;
    }
    private void setAnchor(long now,double y,double x) { shortMs=0; anchor=now; lat=y; lon=x; }

    // A tight low-speed turn can look like a jump after a short step was
    // accumulated. Require two consecutive steps in the new direction,
    // each consistent with fresh vehicle speed, before accepting it.
    private int cornerHeading(long dt,double north,double east,double velocity){
        long ms=dt-shortMs;
        if(ms<750 || ms>1250)return -1;
        double n=north-shortN,e=east-shortE;
        double dot=n*shortN+e*shortE;
        if(dot<=0 || Math.abs(n*shortE-e*shortN)>dot*.47)return -1; // about 25 degrees
        double step=Math.sqrt(n*n+e*e);
        if(step<3 || Math.abs(step-(velocity+shortSpeed)*ms*.0005)>2)return -1;
        int heading=(int)Math.round(Math.atan2(e,n)*180/Math.PI+360)%360;
        return Detector.delta(heading-legBearing)<=100?heading:-1;
    }

    /** Only MOVE is allowed to drive the detector. WAIT never advances a timer or a score. */
    public int sample(long now,double y,double x,int state,int satellites,double hdop) {
        return sample(now,y,x,state,satellites,hdop,false);
    }
    public int sample(long now,double y,double x,int state,int satellites,double hdop,boolean rolling) {
        return sample(now,y,x,state,satellites,hdop,rolling,-1,false);
    }
    int sample(long now,double y,double x,int state,int satellites,double hdop,boolean rolling,
            double live,boolean direct) {
        return sample(now,y,x,state,satellites,hdop,rolling,live,direct,false);
    }
    int sample(long now,double y,double x,int state,int satellites,double hdop,boolean rolling,
            double live,boolean direct,boolean car) {
        boolean wasGood=good; good=false;
        long previous=seen;
        seen=now;
        if (state==DEMO) return clear("Деморежим","demo");
        if (state==ANTENNA) return clear("Нет антенны GPS","antenna");
        if (state==ERROR) return clear("Ошибка GPS","error");
        if (state==TWO_D) return clear("GPS 2D","two_d");
        if (state!=THREE_D) return clear("Нет GPS","no_fix");
        if (now<0 || (previous>=0 && now<previous)) return clear("Сбой времени","clock");
        if (!(y>=-90 && y<=90 && x>=-180 && x<=180) || (x==0 && y==0))
            return clear("Ошибка координат","coordinates");
        boolean gap=previous>=0 && now-previous>GAP_MS;
        // P2869 may omit HDOP even with a 3D fix. Never treat a reported bad HDOP as missing.
        boolean missing=Double.isNaN(hdop);
        // Run 35 reported a valid 3D position, no count and no HDOP.
        // A VW speed of zero may accompany a stale saved position. Require
        // positive speed AND the usual two consistent legs for this case.
        boolean unknown=missing && satellites==0;
        if(unknown && !rolling)return clear("3D · точность неизвестна","quality_unknown");
        boolean weak=direct ? satellites<4 : missing ? !unknown && satellites<8
            : satellites<4 || !(hdop>0 && hdop<=(wasGood && !gap?4.0:3.0));
        if (weak)
            return clear("Уточняю позицию","weak");
        good=!unknown;
        if(live>=0 && live<1) {
            clear("Нет движения","stationary");
            setAnchor(now,y,x);
            return CLEAR;
        }
        // A cached fix repeated for a long time gives no usable departure time.
        // Re-anchor on its first change, never turn a multi-second jump into a 1 s leg.
        if (frozen && !gap && y==lat && x==lon) return hold("frozen");
        if (anchor<0 || gap || now-anchor>GAP_MS) {
            clear(gap?"Пауза GPS":"Проверка GPS",gap?"gap":"acquire");
            setAnchor(now,y,x);
            return CLEAR;
        }
        long dt=now-anchor;
        if (now==previous || dt<750) return hold("early");
        double north=(y-lat)*METRES, east=(x-lon)*METRES*Math.cos(y*Math.PI/180);
        double distance=Math.sqrt(north*north+east*east);
        // Accumulate small steps for up to three seconds. A frozen position and
        // a stationary car cannot reliably be distinguished by this interface.
        // At 3 km/h a 4 m leg cannot fit in the 3 s acquisition window.
        double minStep=direct && live>=3 && live<12?2.4:live>=3 && live<18?4:6;
        if (distance<minStep) {
            shortMs=0;
            if(verifiedLeg && legSpeed<9 && car && direct && dt<=1250 && distance>=3 &&
                    live>=10 && live<=28 && Math.abs(distance-(live/3.6+legSpeed)*dt*.0005)<=2){
                shortMs=dt;shortN=north;shortE=east;shortSpeed=live/3.6;
            }
            // Allow a 3 s source at startup or after a measured slow leg. Keep
            // the 2 s freeze cutoff for the regular 1 Hz feed.
            boolean fastFreeze=leg && legTime<1750 && dt>=2000 && distance==0;
            if (dt<3000 && !fastFreeze) return hold(distance==0?"repeat":"short_step");
            clear("Нет движения","stationary");
            if (distance==0) frozen=true;
            else setAnchor(now,y,x);
            return CLEAR;
        }
        double measured=distance*1000/dt;
        boolean supplied=live>=0 && live<=300;
        double velocity=supplied ? live/3.6 : measured;
        int heading=Geometry.azimuth(east,north);
        double turn=Detector.delta(legBearing-heading);
        boolean fresh=direct && car && supplied && dt<=1500;
        boolean verified=leg && fresh && carLeg && distance>=4 && Math.abs(distance-(velocity+legSpeed)*dt*.0005)<=3;
        // A quick out-and-back can change bearing by 60 degrees in one
        // second. Require two credible legs centred on the preceding course.
        boolean returning=verified && verifiedLeg && turn>55 && turn<=80 &&
            Detector.delta(Math.atan2(east+legE,north+legN)*180/Math.PI-priorBearing)<=12;
        int corner=shortMs!=0 && direct && car && live>=10 && live<=30 && turn>55 && turn<=100?
            cornerHeading(dt,north,east,velocity):-1;
        if (measured>300/3.6 || (supplied && distance>velocity*dt*.001+25) || (leg && (turn>55 && !returning && corner<0 ||
            Math.abs(velocity-legSpeed)>5+8*dt*.001))) {
            // Do not use the suspect coordinate as the next reference.
            good=false;
            return clear("Скачок GPS","jump");
        }
        setAnchor(now,y,x);
        // A two-leg displacement weights the longer observation more
        // heavily and handles crossing north without averaging angles.
        course=leg?Geometry.azimuth(legE+east,legN+north):heading;
        // Only shorten the bearing lag when fresh VW speed supports the GPS leg.
        if(corner>=0)course=heading=corner;
        else if(verified && turn>=10 && !returning)course=heading;
        acceleration=leg && fresh && carLeg?Math.max(-3,Math.min(2,(velocity-legSpeed)*1000/dt)):0;
        carLeg=fresh;
        verifiedLeg=verified;
        priorBearing=legBearing;
        legN=north;legE=east;
        legBearing=heading;
        metresPerSecond=leg?(velocity*dt+legSpeed*legTime)/(dt+legTime):velocity;
        legSpeed=velocity; legTime=dt;
        if (!leg) { leg=true; status="Проверка GPS"; diagnostic="first_leg"; return CLEAR; }
        if(unknown)good=true;
        status=direct?"GPS":unknown?"3D · по движению":missing?"GPS 3D · HDOP —":"GPS 3D"; diagnostic="move";
        return MOVE;
    }
}
