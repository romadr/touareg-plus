package dozor;

/** Non-consuming view of the existing radar inputs. Never writes a position
 * to VW. Only age, counts and coarse separation bands may enter diagnostics. */
public final class PositionHealth {
    private final LiveFeed.Fix gps=new LiveFeed.Fix(),nav=new LiveFeed.Fix();
    private LiveFeed source;
    private long checked;
    private boolean ready;
    public void refresh(long now){
        checked=now;
        source=Inputs.current;
        ready=source!=null && source.positions(gps,nav);
    }
    public boolean usable(){
        return ready && source==Inputs.current && gps.seq!=0 &&
            LiveFeed.fresh(checked,gps.at,2200) && gps.stamp>0 && gps.used>=6 &&
            gps.spread>0 && gps.spread<=100 && LiveFeed.coords(gps.y,gps.x);
    }
    public boolean follows(PositionHealth prior){
        if(!usable() || !prior.usable() || prior.source!=source ||
           gps.stamp<=prior.gps.stamp || gps.at<=prior.gps.at ||
           !LiveFeed.fresh(gps.at,prior.gps.at,15000))return false;
        // Allow measurement noise as well as a moving vehicle. Reject
        // implausible jumps even when both fixes are inside one country.
        return metres(prior.gps.y,prior.gps.x)<=150+.1*(gps.at-prior.gps.at);
    }
    public double latitude(){return gps.y;}
    public double longitude(){return gps.x;}
    private double metres(double y,double x){
        double dy=(gps.y-y)*Gps.METRES;
        double dx=(gps.x-x)*Gps.METRES*Math.cos(gps.y*Math.PI/180);
        return Math.sqrt(dy*dy+dx*dx);
    }
    private long age(LiveFeed.Fix fix){
        return !ready || fix.seq==0 || checked<fix.at?-1:checked-fix.at;
    }
    private String distance(double y,double x){
        if(!usable() || !LiveFeed.coords(y,x))return "unknown";
        double m=metres(y,x);
        return m<100?"near":m<1000?"100m+":m<10000?"1km+":"10km+";
    }
    public String summary(double y,double x){
        long dsiAge=age(nav);
        return " gpsAgeMs="+age(gps)+" gpsSat="+(age(gps)<0?-1:gps.used)+
            " gpsSpread="+(age(gps)<0?-1:(int)gps.spread)+
            " gpsQuality="+usable()+" dsiAgeMs="+dsiAge+" dsiState="+(dsiAge<0?-1:nav.state)+
            " dsiSat="+(dsiAge<0?-1:nav.used)+" dsiGap="+(dsiAge<0?"unknown":distance(nav.y,nav.x))+
            " vwGap="+distance(y,x);
    }
}
