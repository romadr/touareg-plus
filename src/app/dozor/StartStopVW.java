package dozor;

import de.vw.mib.asl.api.car.ASLCarFactory;
import de.vw.mib.asl.api.system.ASLSystemFactory;
import de.vw.mib.asl.api.system.powerstate.*;
import de.vw.mib.asl.framework.api.dsiproxy.*;
import de.vw.mib.asl.internal.car.abstractclasses.dsiadapter.DSICarEcoAdapter;
import org.dsi.ifc.careco.*;
import org.dsi.ifc.global.CarViewOption;

/** P2869. An ignition cycle owns new listeners so stale callbacks cannot re-arm it. */
final class StartStopVW extends DSICarEcoAdapter {
    static final class Ignition implements ClampSignalListener {
        private ClampSignalService service;
        private boolean off,on;
        private int events,starts;
        private long offAt=-1;
        synchronized long offAt(){return offAt;}
        synchronized int starts(){return starts;}
        void open(){
            service=ASLSystemFactory.getSystemApi().getClampSignalService();
            if(service==null)throw new IllegalStateException("KL15");
            service.addListener(this);
            // P2869 normally delivers the initial value in addListener itself.
            synchronized(this){if(events!=0)return;}
            refresh();
        }
        // A callback during the initial read (or a later check) wins over the reply.
        // Do not hold the listener lock across a service call.
        void refresh(){
            int before;
            synchronized(this){before=events;}
            boolean value=service.isCurrentClamp15Activated();
            synchronized(this){
                if(events!=before)return;
                if(on && !value){off=true;offAt=System.currentTimeMillis();}
                on=value;
            }
        }
        synchronized boolean on(){return on;}
        synchronized boolean currentCycle(){return on && !off;}
        public synchronized void onClamp15ValueChanged(boolean value){
            events++;if(!on && value)starts++;
            if(on && !value)offAt=System.currentTimeMillis();
            on=value;if(!value)off=true;
        }
        public void onClampSValueChanged(boolean on){}
        synchronized boolean takeOff(){boolean seen=off;off=false;return seen;}
        void close(){try{if(service!=null)service.removeListener(this);}catch(Throwable ignored){}}
    }
    private final int[] attrs={42,48,8};
    private DSICarEco service;
    // Publish one immutable version per *change*, even for a brief OFF/ON
    // between worker ticks. Identical periodic callbacks cost no allocation.
    static final class Sample {
        final int state,changes,engine;
        final boolean allowed,manual;
        final int lastKnown;
        Sample(int state,boolean allowed,int engine,Sample previous){
            this.state=state;this.allowed=allowed;this.engine=engine;
            changes=previous==null?0:previous.changes+1;
            lastKnown=state!=-1 || previous==null?state:previous.lastKnown;
            manual=previous!=null && (previous.manual ||
                (previous.lastKnown!=-1 && lastKnown!=previous.lastKnown));
        }
    }
    private volatile Sample sample=new Sample(StartStop.UNKNOWN,false,-1,null);
    private volatile boolean failed;
    Sample sample(){return sample;}
    boolean failed(){return failed;}
    void open() throws Exception {
        DSIProxy proxy=DSIProxyFactory.getDSIProxyAPI().getDSIProxy();
        service=(DSICarEco)proxy.getService(null,DSICarEco.class);
        service.setNotification(attrs,this);
    }
    public synchronized void updateEAViewOptions(EAViewOptions options,int valid){
        CarViewOption v=valid==1 && options!=null?options.getStartStop():null;
        boolean allowed=v!=null && v.getState()==2;
        if(allowed!=sample.allowed)sample=new Sample(sample.state,allowed,sample.engine,sample);
    }
    public synchronized void updateEAStartStop(boolean enabled,int valid){
        // Run 50: raw=false was followed by state 8 SWITCHEDOFF. The VW
        // assistants getter mirrors the highlighted OFF button, not raw EA.
        int state=valid!=1?StartStop.UNKNOWN:enabled?StartStop.ENABLED:StartStop.DISABLED;
        if(state!=sample.state){
            sample=new Sample(state,sample.allowed,sample.engine,sample);
            if(dozor.Diagnostics.active())Resident.report("startstop=ea raw="+enabled+" valid="+valid+" decoded="+state);
        }
    }
    public synchronized void updateStartStopState(int state,int valid){
        int code=valid==1?state:-1;
        if(code!=sample.engine){
            sample=new Sample(sample.state,sample.allowed,code,sample);
            if(dozor.Diagnostics.active())Resident.report("startstop=state8 value="+state+" valid="+valid);
        }
    }
    public synchronized void asyncException(int code,String message,int request){
        failed=true;
        sample=new Sample(StartStop.UNKNOWN,false,-1,sample);
    }
    int asl(){
        try{
            de.vw.mib.asl.api.car.carassistants.CarAssistantsService provider=
                ASLCarFactory.getAssistantsAPI().getCarAssistantsService();
            if(dozor.Diagnostics.active())Resident.report("startstop=asl provider="+provider.getClass().getName());
            return provider.isStartStopActive()?1:0;
        }
        catch(Throwable notReady){return StartStop.UNKNOWN;}
    }
    boolean disable(Sample checked,Ignition key) throws Exception {
        // Absolute OFF only. Never toggle the Car Bar action.
        if(!checked.allowed || checked.state!=StartStop.ENABLED || checked.manual ||
           !StartStop.canRequest(checked.engine) ||
           !key.currentCycle() || failed || sample!=checked)return false;
        service.setEAStartStop(false);
        return true;
    }
    void close(){
        if(service!=null)try{service.clearNotification(attrs,this);}catch(Throwable ignored){}
        service=null;
    }
}
