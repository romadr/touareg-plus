package dozor;

import de.vw.mib.asl.api.navigation.util.ASLNavigationUtilFactory;
import de.vw.mib.asl.api.phone.ASLPhoneFactory;
import de.vw.mib.asl.internal.navigation.gateway.INavGateway;
import de.vw.mib.genericevents.*;

/** One phrase or a short burst of signals on VW navigation speech.
 * Never request the in-call variant or change the mixer or the active source. */
final class NavAudio implements Target {
    private static final int NAV=117, REQUEST=4000002, RELEASE=4000004, REVOKED=4000015;
    private static int serial=120000;
    private static synchronized int next(){return ++serial;}
    private final int reply=next();
    private GenericEvents main;
    private int target;
    private boolean registered,observing,requested;
    private volatile int result=-1;
    private volatile boolean revoked;
    private long requestedAt;
    private volatile long answeredAt=-1;
    static GenericEvents events() throws Exception {
        return (GenericEvents)Class.forName("de.vw.mib.asl.framework.internal.framework.ServiceManager")
            .getField("eventMain").get(null);
    }
    public GenericEvents getMainObject(){return main;}
    public int getTargetId(){return target;}
    public void setTargetId(int value){target=value;}
    public synchronized void gotEvent(EventGeneric event){
        int id=event.getReceiverEventId();
        if(id==REVOKED && event.getInt(0)==NAV)revoked=true;
        if(id==reply && result<0){
            answeredAt=System.currentTimeMillis();
            result=event.getResult();
        }
        if(!waiting())notifyAll();
    }
    private void send(int id,int response) throws Exception {
        EventGeneric e=main.getEventFactory().newEvent(id);
        e.setInt(0,NAV);
        e.setSenderTargetId(target);
        if(response!=0)e.setSenderEventId(response);
        main.getEventDispatcher().send(e);
    }
    static String busy(){
        if(ASLPhoneFactory.getPhoneApi().isCallsActive())return "Звонок";
        INavGateway g=ASLNavigationUtilFactory.getNavigationUtilApi().getNavGateway();
        if(g==null || !g.isRgActiveValid() || !g.isRgRouteCalculationStateValid())return "Нет данных VW";
        int state=g.getRgRouteCalculationState();
        if(g.isRgActive() || (state!=0 && state!=2))return "Маршрут VW";
        if(g.isAudioStateValid() && g.getAudioState()!=2)return "Подсказка VW";
        return null;
    }
    void request() throws Exception {
        requestedAt=System.currentTimeMillis();
        main=events();
        target=main.getEventDispatcher().registerTarget(this);
        registered=true;
        main.getServiceRegister().addObserver(REVOKED,target);
        observing=true;
        requested=true;
        send(REQUEST,reply);
    }
    boolean waiting(){return result<0 && !revoked;}
    private volatile boolean cancelled;
    synchronized void cancelWait(){cancelled=true;notifyAll();}
    synchronized void awaitGrant() throws InterruptedException {
        // WAV generation overlaps the request and consumes the same timeout.
        long until=requestedAt+1500;
        while(waiting() && !cancelled){
            long remaining=until-System.currentTimeMillis();
            if(remaining<=0 || remaining>1500)break;
            wait(remaining);
        }
    }
    long waitMs(){return (answeredAt<0?System.currentTimeMillis():answeredAt)-requestedAt;}
    private boolean timely(){
        long elapsed=waitMs();
        return elapsed>=0 && elapsed<=1500;
    }
    boolean granted(){return !cancelled && !revoked && result==0 && timely();}
    boolean preparing(){return !cancelled && !revoked && result<=0 && timely();}
    String outcome(){return revoked?"revoked":result<0 || waitMs()>1500?"timeout":"rc_"+result;}
    void close(){
        // Do not release a channel reclaimed by VW. A timed-out request
        // still needs balancing if the response is late.
        try {
            if(requested && !revoked && result<=0)send(RELEASE,0);
        } catch(Throwable failure){if(dozor.Diagnostics.active())Resident.report("nav_audio=release_error");}
        try {
            if(observing)main.getServiceRegister().removeObserver(REVOKED,target);
        } catch(Throwable failure){if(dozor.Diagnostics.active())Resident.report("nav_audio=observer_error");}
        try {
            if(registered)main.getEventDispatcher().unregisterTarget(target);
        } catch(Throwable failure){if(dozor.Diagnostics.active())Resident.report("nav_audio=target_error");}
    }
}
