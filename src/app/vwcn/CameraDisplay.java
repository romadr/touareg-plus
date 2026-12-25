package vwcn;

import java.lang.reflect.*;
import org.dsi.ifc.base.DSIListener;
import org.dsi.ifc.displaymanagement.*;
import de.vw.mib.asl.framework.api.dsiproxy.DSIProxy;
import de.vw.mib.asl.framework.api.dsiproxy.DSIProxyFactory;
import de.vw.mib.graphics.display.DisplayManager;

/** Only change the layout of P2869 display 5 (HUD over MOST).
 * Read geometry and foreground events on the other displays. */
final class CameraDisplay implements InvocationHandler {
    static final int HUD=5, MAP=60;
    private static final int CONTROL=156;
    private static final String DEFAULT_SIZE="1920x1020";
    private final CameraHud owner;
    private DSIProxy proxy;
    private volatile DSIListener listener;
    private volatile int[] observed;
    private volatile String layerSize,controlSize,mainSize;
    private volatile boolean layerActive,checking;
    private DSIDisplayManagement service;
    private volatile int rate=-1;
    private final CarPlayWindow window;
    CameraDisplay(CameraHud t) { owner=t;window=null; }
    CameraDisplay(CarPlayWindow w) { window=w;owner=null; }
    void mapRates(){
        service.getUpdateRate(4);service.getUpdateRate(0);
    }
    void clusterSize(){
        try{service.getExtents(CarPlayWindow.CLUSTER);}catch(Throwable unavailable){}
        try{service.getDisplaySize(4);}catch(Throwable unavailable){}
    }
    void phoneSize(){
        service.getExtents(CarPlayWindow.PHONE);
        try{service.getDisplaySize(CarPlayWindow.MAIN);}catch(Throwable unavailable){}
    }

    void open() throws Exception {
        proxy=DSIProxyFactory.getDSIProxyAPI().getDSIProxy();
        service=(DSIDisplayManagement)proxy.getService(null,DSIDisplayManagement.class);
        if(service==null) throw new IllegalStateException();
        Class type=DSIDisplayManagementListener.class;
        ClassLoader cl=type.getClassLoader();
        if (cl==null) cl=CameraDisplay.class.getClassLoader();
        listener=(DSIListener)Proxy.newProxyInstance(cl,new Class[]{type},this);
        proxy.addResponseListener(null,type,listener);
    }
    void close() {
        if (listener!=null) try {
            proxy.removeResponseListener(null,DSIDisplayManagementListener.class,listener);
        } catch(Throwable ignored) {}
        listener=null;
    }
    int[] active() {
        int[] cache=null;
        try {
            DisplayManager dm=Rebind.dm();
            if(dm!=null) cache=dm.getActiveDisplayables(HUD);
        } catch(RuntimeException noDisplayState) {}
        // MOST can be managed by ASL without a graphics cache entry. Require
        // positive confirmation from at least one source. Respect any other layout.
        int[] reported=observed;
        if(reported!=null && !CameraHud.base(reported) && !owner.isOurLayout(reported)) return reported;
        if(cache!=null && cache.length>0 && !CameraHud.base(cache) && !owner.isOurLayout(cache)) return cache;
        return reported!=null?reported:cache;
    }
    // G36 getExtents can return the main display size for an inactive
    // displayable. Compare with an unused ID and the main display in this run.
    void probeWindow(){
        checking=true;
        service.getExtents(155);
        try{service.getExtents(CONTROL);}catch(RuntimeException ignored){}
        try{service.getDisplaySize(CarPlayWindow.MAIN);}catch(RuntimeException ignored){}
    }
    boolean probeDone(){return layerSize!=null && controlSize!=null && mainSize!=null;}
    private boolean containsLayer(int[] ids){
        if(ids!=null)for(int i=0;i<ids.length;i++)if(ids[i]==155)return true;
        return false;
    }
    private boolean activeOn(int display){
        try{
            DisplayManager dm=Rebind.dm();
            return dm!=null && containsLayer(dm.getActiveDisplayables(display));
        }catch(RuntimeException unavailable){return false;}
    }
    boolean windowBusy(int tag){
        boolean active=layerActive || activeOn(CarPlayWindow.MAIN) || activeOn(4) || activeOn(HUD);
        String before=layerSize;
        boolean fallback=DEFAULT_SIZE.equals(before) && DEFAULT_SIZE.equals(mainSize)
                && DEFAULT_SIZE.equals(controlSize);
        dozor.Resident.report("hud=qnx_probe id="+tag+" layer"+155+"="+before+" control156="+controlSize+
                " main="+mainSize+" active="+active+" fallback="+fallback);
        checking=false;
        return active || before!=null && !"0x0".equals(before) && !fallback;
    }
    void requestRate(){
        rate=-1;
        service.getUpdateRate(HUD);
    }
    int rate(){return rate;}
    void overlay(int session) {
        service.showDisplayables(HUD,owner.overlayIds(),session);
    }
    void restore(int session) {
        service.showDisplayables(HUD,owner.restoreIds(),session);
    }
    public Object invoke(Object source,Method method,Object[] args) {
        String name=method.getName();
        if ("equals".equals(name)) return source==args[0]?Boolean.TRUE:Boolean.FALSE;
        if ("toString".equals(name)) return "Dozor.HUD";
        if ("hashCode".equals(name)) return new Integer(System.identityHashCode(source));
        if (source!=listener || args==null) return null;
        if(window!=null){
            if(name.equals("getUpdateRateResult") && args.length==2){
                int id=((Integer)args[0]).intValue(),value=((Integer)args[1]).intValue();
                if(id==4)ClusterPower.rate(value);
                if(id==4 || id==0)window.rate(id,value);
            }
            if(name.equals("showDisplayablesResult") && args.length==4 &&
                ((Integer)args[0]).intValue()==CarPlayWindow.MAIN && ((Integer)args[2]).intValue()==0)
                window.layout((int[])args[1]);
            else if(name.equals("getExtents") || name.equals("getDisplaySizeResult"))window.reply(name,args);
            return null;
        }
        if(checking && name.equals("showDisplayablesResult") && args.length==4 &&
            ((Integer)args[2]).intValue()==0 && containsLayer((int[])args[1]))layerActive=true;
        if(name.equals("getUpdateRateResult") && args.length==2 && ((Integer)args[0]).intValue()==HUD)
            rate=((Integer)args[1]).intValue();
        if(checking && name.equals("getExtents") && args.length==3){
            int id=((Integer)args[0]).intValue();
            if(id==155)layerSize=args[1]+"x"+args[2];
            if(id==CONTROL)controlSize=args[1]+"x"+args[2];
        }else if(checking && name.equals("getDisplaySizeResult") && args.length==4 &&
                ((Integer)args[0]).intValue()==CarPlayWindow.MAIN && ((Integer)args[3]).intValue()==0)
            mainSize=args[1]+"x"+args[2];
        else if (name.equals("showDisplayablesResult") && args.length==4 && ((Integer)args[0]).intValue()==HUD) {
            int[] ids=(int[])args[1];
            int rc=((Integer)args[2]).intValue();
            if(rc==0) observed=ids==null?new int[0]:(int[])ids.clone();
            owner.result(ids,rc,((Integer)args[3]).intValue());
        }
        return null;
    }
}
