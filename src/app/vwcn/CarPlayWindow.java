package vwcn;

import de.vw.mib.graphics.display.DisplayManager;
import dozor.Resident;

/** CarPlay status for the cluster, plus read-only display measurements during
 * a removable-media diagnostic session. */
public final class CarPlayWindow {
    static final int MAIN=0,PHONE=59,CLUSTER=58;
    private CameraDisplay display;
    private long sampleAt,nextOpen,cacheAt;
    private int attempts;
    private boolean answered;
    private int active=-1,lastSession;
    private volatile int clusterActive=-1;
    private long nextCluster,refreshAt;
    // Last observed values since boot, not a poll of the VW services.
    static volatile int lastActive=-1,lastGuidance=-1,lastInfo=-1;
    // P2869 can replace the whole map with InfoStates 6 before the first
    // manoeuvre arrives. Filter just this BAP answer, never the iAP2 input.
    static boolean filterGuidance(boolean active){
        boolean hide=active && (ClusterPower.mapSession(System.currentTimeMillis()) || CameraHud.ownsRoute());
        lastGuidance=hide?2:active?1:0;
        return active && !hide;
    }
    private int priorActive=-2,priorGuidance,priorInfo,priorAllowed,priorStatus,priorResult;
    private boolean priorOwner,priorMap;
    private void status(){
        int cp=lastActive,rg=lastGuidance,info=lastInfo;
        int allowed=WlanCadence.allowed,state=WlanCadence.state,result=WlanCadence.result;
        boolean owner=CameraHud.ownsRoute();
        boolean map=ClusterPower.mapSession(System.currentTimeMillis());
        if(cp==priorActive && rg==priorGuidance && info==priorInfo && owner==priorOwner && map==priorMap &&
                allowed==priorAllowed && state==priorStatus && result==priorResult)return;
        priorActive=cp;priorGuidance=rg;priorInfo=info;priorOwner=owner;priorMap=map;
        priorAllowed=allowed;priorStatus=state;priorResult=result;
        log("lastActive="+cp+" lastRG="+(rg==2?"masked":String.valueOf(rg))+
            " lastBap38="+info+" hudPublisher="+owner+" mapSession="+map+" wlanAllowed="+allowed+
            " wlanStatus="+state+" wlanResult="+result);
    }
    private static int present(int[] ids,int id){
        if(ids==null)return -1;
        for(int i=0;i<ids.length;i++)if(ids[i]==id)return 1;
        return 0;
    }
    private static void log(String s){if(dozor.Diagnostics.active())Resident.report("carplay_window "+s);}
    void rate(int id,int value){if(dozor.Diagnostics.active())log("TP25 display="+id+" rate="+value);}
    synchronized void layout(int[] ids){
        if(ids==null || display==null)return;
        int now=0;
        for(int i=0;i<ids.length;i++)if(ids[i]==PHONE)now=1;
        if(active==now)return;
        active=now;sampleAt=0;attempts=0;answered=false;
        if(dozor.Diagnostics.active())log("display=0 layer=59 active="+now);
    }
    synchronized void reply(String event,Object[] args){
        if(display==null || args.length<3)return;
        int id=((Integer)args[0]).intValue();
        if(event.equals("getExtents") && (id==PHONE || id==CLUSTER)){
            int w=((Integer)args[1]).intValue(),h=((Integer)args[2]).intValue();
            if(id==PHONE && w>0 && h>0 && w<=8192 && h<=8192)answered=true;
            if(dozor.Diagnostics.active())log(dozor.DisplayCheck.layer(id,id==PHONE?active:clusterActive,w,h));
        }else if(event.equals("getDisplaySizeResult") && (id==MAIN || id==4) && args.length==4){
            if(dozor.Diagnostics.active())log("display="+id+" sizeReply="+args[1]+"x"+args[2]+" result="+args[3]);
        }
    }
    private synchronized boolean due(long now){
        if(refreshAt==0 || now>=refreshAt || now<refreshAt-30000){
            attempts=0;answered=false;refreshAt=now+30000;sampleAt=0;
        }
        if(sampleAt>now && sampleAt-now<=5000)return false;
        if(attempts>=3 || answered && (active!=1 || attempts>=2))return false;
        // One baseline even if the cache is absent. Re-arm on foreground changes.
        attempts++;sampleAt=now+(attempts==1?2000:5000);
        if(dozor.Diagnostics.active())log("request layer=59 active="+active+" attempt="+attempts);
        return true;
    }
    public void tick(long now,boolean enabled){
        if(!enabled || !dozor.Diagnostics.active()){if(display!=null)close();return;}
        int session=dozor.Diagnostics.sessionNumber();
        if(lastSession!=session){close();lastSession=session;priorActive=-2;}
        MapPerf.start();
        status();
        try{
            if(display==null){
                if(now<nextOpen && nextOpen-now<=30000)return;
                nextOpen=now+30000;
                display=new CameraDisplay(this);display.open();
            }
            if(now>=cacheAt || now<cacheAt-5000){
                cacheAt=now+5000;
                try{display.mapRates();}catch(Throwable ignored){}
                try{
                    DisplayManager dm=Rebind.dm();
                    if(dm!=null){
                        layout(dm.getActiveDisplayables(MAIN));
                        int next=present(dm.getActiveDisplayables(4),CLUSTER);
                        if(clusterActive!=next){clusterActive=next;nextCluster=0;}
                    }
                }catch(Throwable ignored){}
            }
            if(due(now))display.phoneSize();
            if(now>=nextCluster || now<nextCluster-30000){
                nextCluster=now+30000;display.clusterSize();
            }
        }catch(Throwable unavailable){
            if(dozor.Diagnostics.active())log("unavailable="+unavailable.getClass().getName());close();nextOpen=now+30000;
        }
    }
    public void close(){
        CameraDisplay old;
        synchronized(this){old=display;display=null;active=clusterActive=-1;attempts=0;answered=false;sampleAt=cacheAt=nextOpen=nextCluster=refreshAt=0;}
        if(old!=null)old.close();
    }
}
