package dozor;

/** Only suppress speech on a continuous approach. Never silence another camera
 * of the same type or a second pass from the other side of the road. */
final class Approach {
    private int id,metres;
    private long seen;
    private double course,lat,lon;
    private boolean stopped;
    void reset(){id=0;stopped=false;}
    void stopped(long now){
        if(id!=0 && now>=seen && now-seen<15000)stopped=true;
    }
    void held(Detector.Event e,long now,double y,double x){
        if(e==null || id!=e.id || now<seen)return;
        metres=e.distance;seen=now;lat=y;lon=x;stopped=true;
    }
    // Retain only the bounded identity check across a short dropout.
    void uncertain(long now){
        if(id!=0 && (now<seen || now-seen>(stopped?240000:8000)))reset();
        else if(id!=0)stopped=true;
    }
    // Camera IDs and coordinates stay in RAM. The event can disappear while
    // the GPS motion filter acquires two new legs after a red light.
    boolean update(Detector.Event e,long now,double y,double x,double heading){
        if(e==null || e.id==0)return false;
        if(e.rear){reset();return false;}
        boolean same=id==e.id && now>=seen && Detector.delta(heading-course)<=60 &&
            e.distance<=metres+25;
        if(same && stopped){
            double dy=(lat-y)*Gps.METRES;
            double dx=(lon-x)*Gps.METRES*Math.cos(y*Math.PI/180);
            double limit=metres-e.distance+90;
            same=now-seen<=240000 && dx*dx+dy*dy<=limit*limit;
        }else same=false;
        // A reacceleration reminder is a new signal on the same approach.
        boolean duplicate=same && e.announce && !e.toneOnly;
        if(!e.announce && id!=e.id){reset();return false;}
        id=e.id;metres=e.distance;course=heading;lat=y;lon=x;seen=now;stopped=false;
        if(duplicate)e.announce=false;
        return duplicate;
    }
}
