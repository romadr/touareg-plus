package vwcn;

import de.vw.mib.asl.api.bap.BAPInterfaceProvider;
import de.vw.mib.asl.api.bap.observer.*;
import de.vw.mib.asl.framework.internal.framework.ServiceManager;
import de.vw.mib.bap.datatypes.BAPEntity;
import de.vw.mib.bap.mqbab2.generated.navsd.serializer.MapViewAndOrientation_Status;

/** Read the LVDS flag independently of CarPlay guidance, window and HUD status. */
final class ClusterVisibility implements BAPValueObserver {
    private volatile BAPValueObserverable source;
    volatile int events,raw=-1,error;
    private boolean seen;
    private long lastVisibleChange;
    void open(){
        source=new BAPInterfaceProvider(ServiceManager.bundleContext).getBapDispatcher()
            .getLogicalControlUnit(50).getBapObserverRegistry().getBapValueObservable(44);
        source.addObserver(this,null);
    }
    private static int flag(BAPEntity entity){
        if(!(entity instanceof MapViewAndOrientation_Status))return -1;
        MapViewAndOrientation_Status m=(MapViewAndOrientation_Status)entity;
        return m.mapVisibility==null?-1:m.mapVisibility.lvdsMapIsVisible?1:0;
    }
    public synchronized void bapValueChanged(BAPValueObserverable sender,BAPEntity current,
                                             BAPEntity previous,Object token){
        if(source==null || sender!=source)return;
        try{
            int f=flag(current);
            if(f==1 || flag(previous)==1)seen=true;
            if(raw!=f)lastVisibleChange=System.currentTimeMillis();
            raw=f;if(dozor.Diagnostics.active())events++;
        }catch(Throwable missing){raw=-1;error=-2;if(dozor.Diagnostics.active())events++;}
    }
    public synchronized void bapValueError(BAPValueObserverable sender,int code,Object arg){
        if(source!=null && sender==source){error=code==0?-1:code;raw=-1;seen=false;if(dozor.Diagnostics.active())events++;}
    }
    synchronized int value(long now){
        // A cold-start false is also the default before any cluster response.
        if(!seen || error!=0 || now<lastVisibleChange)return -1;
        if(raw==0 && now-lastVisibleChange>180000)return -1;
        return raw;
    }
    void close(){
        BAPValueObserverable old=source;source=null;
        try{if(old!=null)old.removeObserver(this);}catch(Throwable ignored){}
    }
}
