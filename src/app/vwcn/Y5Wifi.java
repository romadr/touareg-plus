package vwcn;

import de.vw.mib.asl.framework.api.dsiproxy.DSIProxy;
import de.vw.mib.asl.framework.api.dsiproxy.DSIProxyFactory;
import org.dsi.ifc.networking.*;

/** Only the factory navigation country input is written. Never set channels or force 5 GHz. */
final class Y5Wifi implements DSIWLANListener {
    // P2869 can wait ten minutes for the HMI country. Every renewal still
    // requires an independently validated candidate from the current poll.
    private static final long REFRESH_MS=300000L, BACKOFF_MS=30000L;
    private final int[] attrs={25,29};
    private DSIWLAN service;
    private volatile int allowed=-1, status=-1, error=-1;
    private int lastAllowed=-2, lastStatus=-2, lastError=-2;
    private DSIProxy proxy;
    private int result=-1, seq, attempt;
    private long received=-1, started;
    private boolean waiting, reported=true, unresolved, late;
    private boolean wasAllowed;
    private String sent="";

    boolean open() {
        proxy=DSIProxyFactory.getDSIProxyAPI().getDSIProxy();
        service=(DSIWLAN)proxy.getService(null,DSIWLAN.class);
        if (service==null) return false;
        try {
            proxy.addResponseListener(null,DSIWLANListener.class,this);
            service.setNotification(attrs,this);
            return true;
        } catch (Throwable error) {
            close();
            Y5.error("W2 subscribe",error);
            return false;
        }
    }
    void close() {
        if (service==null) return;
        try { service.clearNotification(attrs,this); }
        catch (Throwable error) { Y5.error("W2 clear",error); }
        try { proxy.removeResponseListener(null,DSIWLANListener.class,this); }
        catch (Throwable error) { Y5.error("W2 unsubscribe",error); }
        service=null;
    }

    // DSI supplies no transaction ID. After a timeout, quarantine this
    // request until its late response arrives. Never assign it to another ISO.
    void offer(String iso,long now) {
        if (iso==null || iso.length()==0 || !Y5Country.code(iso).equals(iso)) return;
        String cause="country";
        synchronized(this) {
            if (service==null || waiting || !reported || unresolved || late) return;
            if (sent.equals(iso)) {
                if (now<started) { started=now; return; }
                long age=now-started;
                if (age<BACKOFF_MS) return;
                if (result==0) {
                    if (allowed==0 && wasAllowed) cause="permission_lost";
                    else if (allowed==1 && age>=REFRESH_MS) cause="renew";
                    else return;
                    attempt=0;
                } else if (result==3 && attempt<2) cause="retry";
                else return;
            } else attempt=0;
            wasAllowed=allowed==1;
            sent=iso; started=now; result=-1; received=-1; reported=false;
            attempt++; seq++; waiting=true;
        }
        Log.log("TP25 wlan request=attempt cause="+cause+" seq="+seq+" attempt="+attempt+
                " allowed="+allowed+" status="+status);
        try { service.setCurrentCountry(true,iso); }
        catch (Throwable t) { finish(-3); Y5.error("W2 send",t); }
    }
    private synchronized void finish(int value) {
        if (!waiting && !unresolved) return;
        received=System.currentTimeMillis();
        late=unresolved || received-started>=BACKOFF_MS;
        result=value; waiting=false; unresolved=false;
    }
    public void updateFiveGHzStatus(int v,int ok) { status=ok==1?v:-1; }
    public void updateFiveGHzAllowed(boolean v,int ok) { allowed=ok==1?(v?1:0):-1; }
    public void asyncException(int code,String ignored,int request) { error=code; status=-1; allowed=-1; if (request==1021) finish(-2); }
    synchronized void report(long now) {
        if (waiting && (now<started || now-started>=BACKOFF_MS)) {
            Log.log("TP25 wlan request=timeout seq="+seq);
            waiting=false; result=-4; reported=true; unresolved=true;
        }
        if (late || (!waiting && !reported)) {
            Log.log("TP25 wlan request="+(late?"late":"response")+" seq="+seq+" rc="+result+
                    " at="+received+" allowed="+allowed+" status="+status);
            if (late) result=-4;
            reported=true; late=false;
        }
        int a=allowed,s=status,e=error;
        if (a==1 && result==0) wasAllowed=true;
        WlanCadence.sample(sent,result,a,s,waiting,unresolved,late);
        if(a==lastAllowed && s==lastStatus && e==lastError) return;
        lastAllowed=a; lastStatus=s; lastError=e;
        Log.log("Y5 W2 WLAN seq="+seq+" allowed="+a+" status="+s+" error="+e);
    }
    public void updateRole(int a,int b) {}
    public void updateRFActive(int a,int b) {}
    public void updateNodeList(Node[] a,int b) {}
    public void updateProfile(Profile a,int b) {}
    public void updateWlanEnabled(boolean a,int b) {}
    public void updateStartupState(int a,int b) {}
    public void updateTrustedNetworks(String[] a,String[] b,int[] c,int d) {}
    public void updateDiscoveredNetwork(DiscoveredNetwork a,int b) {}
    public void updateConnectedNetwork(String a,String b,int c,int d) {}
    public void responseSetCurrentCountry(int a) { finish(a); }
    public void responseFactoryReset(int a) {}
    public void responseSetRole(int a) {}
    public void responseSetRFActive(int a) {}
    public void responseSetProfile(int a) {}
    public void responseNetworkSearch(int a,int b) {}
    public void responseAbortSearch(int a) {}
    public void responseConnectNetwork(String a,String b,int c) {}
    public void responseDisconnectNetwork(String a,String b,int c) {}
    public void responseDeleteTrustedNetwork(String a,String b,int c) {}
    public void responseActivateWps(int a) {}
    public void responseCancelWps(int a) {}
    public void updateWPSRunning(int a,int b) {}
    public void updateWPSStoppedAndConnecting(String a,String b,int c) {}
    public void updateWpsDisplayPin(boolean a,int b,int c) {}
    public void updateBlockNode(String a,boolean b,int c) {}
    public void updateWlan5GhzOnly(boolean a,int b) {}
    public void responseQrCode(String a,int b) {}
    public void responseConnectedNodes(String a,String b,boolean c) {}
    public void responseBlockNode(int a) {}
    public void responseSetWpsKeypadPin(int a) {}
    public void responseWlan5GhzOnly(int a) {}
}
