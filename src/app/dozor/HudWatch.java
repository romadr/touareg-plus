package dozor;

import org.dsi.ifc.base.DSIBase;
import org.dsi.ifc.komogfxstreamsink.*;
import de.vw.mib.asl.framework.api.dsiproxy.DSIProxyFactory;

/** A read-only guard for the live MOST sink. */
public final class HudWatch implements DSIKOMOGfxStreamSinkListener {
    public static final class Park {
        private final LiveFeed feed=new LiveFeed();
        private final VehicleInput motion=new VehicleInput(feed);
        private VehicleInput refresh;
        private long requested;
        public void open()throws Exception{motion.open();}
        public boolean ready(){return feed.parkedInP();}
        // Some parked vehicles only report speed on subscription. Keep the
        // live listener and the original 1.5 s expiry even if a refresh fails.
        public void refreshSpeed(){
            long now=System.currentTimeMillis();
            if(!feed.speedRefreshDue(now))return;
            if(refresh!=null && now-requested<800)return;
            if(refresh!=null)refresh.close();
            requested=now;
            refresh=new VehicleInput(feed);
            try{refresh.open();}catch(Exception failed){refresh.close();}
        }
        public void close(){if(refresh!=null)refresh.close();motion.close();feed.close();}
    }
    private final int[] attrs={1,2,3};
    private DSIBase service;
    private volatile int gfx=-1,rate=-1,sync=-1;
    public void open()throws Exception{
        service=DSIProxyFactory.getDSIProxyAPI().getDSIProxy().getService(null,DSIKOMOGfxStreamSink.class,1);
        service.setNotification(attrs,this);
    }
    public void updateGfxState(int state,int valid){gfx=valid==1?state:-1;}
    public void updateRequestSync(int state,int valid){sync=valid==1?state:-1;}
    public void updateDataRate(int state,int valid){rate=valid==1?state:-1;}
    public void setFGLayerResult(int result){}
    public void fadeInResult(){}
    public void fadeOutResult(){}
    public void asyncException(int code,String text,int request){gfx=rate=sync=-1;}
    public boolean full(){return gfx==1 && rate==2 && sync==0;}
    public boolean unavailable(){return gfx==0 || sync==1;}
    public void close(){
        if(service!=null)try{service.clearNotification(attrs,this);}catch(Throwable ignored){}
        service=null;
    }
}
