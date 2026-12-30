package dozor;
import de.vw.mib.asl.api.navigation.util.ASLNavigationUtilFactory;
import de.vw.mib.asl.internal.navigation.gateway.INavGateway;

/** Independent clients. Failure of an optional service leaves the other inputs available. */
final class Inputs {
    private static final int SUBSCRIPTION_TIMEOUT=15000;
    // One resident owns this feed. Other readers never create or retain a
    // subscription, and must tolerate radar OFF and feed replacement.
    static volatile LiveFeed current;
    final LiveFeed feed=new LiveFeed();
    Inputs(){current=feed;}
    final LiveFeed.Fix out=new LiveFeed.Fix();
    private final PositionSample cache=new PositionSample();
    private LiveFeed.Input car;
    private NavInput nav;
    private long carRequested=-1,permissionAt=-1;
    private EppInput epp;
    private long retry,polled=-1,checked=-1,lastAt=-1;
    private boolean denied;

    void refresh(long now){
        if(!LiveFeed.fresh(now,checked,1000)){
            checked=now;
            if(epp!=null)try{epp.refresh();}catch(Throwable lost){release(epp);epp=null;}
        }
        // A quiet drive selector can need a new subscription. Keep exactly
        // one radar listener. Explicit P checks have their own fresh feed.
        if(car!=null && feed.radarRefreshDue(now) && !LiveFeed.fresh(now,carRequested,999)){
            carRequested=now;
            release(car);car=null;
            subscribeCar();
        }
        if(now<retry && retry-now<=SUBSCRIPTION_TIMEOUT)return;
        retry=now+SUBSCRIPTION_TIMEOUT;
        // A service can keep its proxy alive across ignition sleep while
        // dropping notifications. Renew only the quiet radar clients.
        boolean carQuiet=car!=null && !LiveFeed.fresh(now,carRequested,999) &&
            feed.vehicleSilent(now,SUBSCRIPTION_TIMEOUT);
        boolean navQuiet=nav!=null && nav.silent(now,SUBSCRIPTION_TIMEOUT);
        boolean eppQuiet=epp!=null && epp.silent(now,SUBSCRIPTION_TIMEOUT);
        if(carQuiet){release(car);car=null;}
        if(navQuiet){release(nav);nav=null;}
        if(eppQuiet){release(epp);epp=null;}
        if((carQuiet || navQuiet || eppQuiet) && Diagnostics.active())
            Diagnostics.event("DZ1 radar_reconnect car="+carQuiet+" nav="+navQuiet+" epp="+eppQuiet);
        if(car==null)subscribeCar();
        if(nav==null)try{
            NavInput n=new NavInput(feed);nav=n;n.open();
        }catch(Throwable unavailable){release(nav);nav=null;}
        if(epp==null)try{
            epp=new EppInput(feed);epp.open();epp.refresh();
        }catch(Throwable unavailable){release(epp);epp=null;}
    }
    private void subscribeCar(){
        try{
            VehicleInput c=new VehicleInput(feed,true);car=c;c.open();
        }catch(Throwable unavailable){release(car);car=null;}
    }
    private static void release(LiveFeed.Input client){
        if(client!=null)try{client.close();}catch(Throwable ignored){}
    }
    void close(){
        if(current==feed)current=null;
        feed.close();
        release(car);release(nav);release(epp);
        car=nav=null;epp=null;
    }
    private int permission(){
        try {
            INavGateway gateway=ASLNavigationUtilFactory.getNavigationUtilApi().getNavGateway();
            if(gateway!=null && gateway.isEtcDemoModeStateValid())
                return gateway.getEtcDemoModeState()?Gps.DEMO:Gps.THREE_D;
        }catch(Throwable unavailable){}
        return Gps.UNAVAILABLE;
    }
    boolean next(long now){
        int result=feed.take(now,out);
        // Check every new observation. Idle wakeups only need a periodic
        // mode check so a transition to demo mode still clears the radar.
        if((result<0 || result==0 && (denied || LiveFeed.fresh(now,polled,999))) &&
                LiveFeed.fresh(now,permissionAt,999))return false;
        int allowed=permission();
        permissionAt=now;
        if(allowed!=Gps.THREE_D){
            out.source=LiveFeed.POLL;out.state=allowed;out.at=now;out.used=0;out.speed=-1;out.vehicleSpeed=false;
            out.y=out.x=0;out.backward=out.moving=out.forwardGear=out.projected=false;out.hdop=Double.NaN;
            lastAt=-1;
            boolean change=!denied;denied=true;
            return change;
        }
        denied=false;
        if(result<0)return false;
        if(result==0){
            if(LiveFeed.fresh(now,polled,999))return false;
            polled=now;
            try{cache.read();}catch(Throwable unavailable){cache.state=Gps.UNAVAILABLE;cache.fix=null;}
            int speed=65535;
            if(cache.fix!=null)try{speed=cache.fix.getSpeed();}catch(Throwable ignored){}
            feed.polled(out,now,speed);
            out.state=cache.state;out.used=cache.used;out.hdop=cache.hdop;out.y=cache.y;out.x=cache.x;
        } else polled=-1;
        // Switching to a secondary feed must not replay an older point.
        if(lastAt>=out.at && lastAt-out.at<=3000)return false;
        lastAt=out.at;return true;
    }
}
