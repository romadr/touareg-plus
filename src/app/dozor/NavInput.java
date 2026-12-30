package dozor;
import java.lang.reflect.*;
import de.vw.mib.asl.framework.api.dsiproxy.DSIProxyFactory;
import de.vw.mib.dsi.nav.PosPosition;
import org.dsi.ifc.base.*;

final class NavInput implements InvocationHandler,LiveFeed.Input {
    private final LiveFeed feed;
    private final int[] attrs={1};
    private DSIBase service;
    private volatile DSIListener listener;
    private volatile long lastPosition=System.currentTimeMillis();
    NavInput(LiveFeed target){feed=target;}
    void open() throws Exception {
        String name="de.vw.mib.dsi.nav.DSIPositionInformation";
        Class api=Class.forName(name),type=Class.forName(name+"Listener");
        if(api.getField("ATTR_SOPOSPOSITION").getInt(null)!=1)throw new IllegalStateException();
        service=DSIProxyFactory.getDSIProxyAPI().getDSIProxy().getService(null,api);
        listener=(DSIListener)Proxy.newProxyInstance(type.getClassLoader(),new Class[]{type},this);
        service.setNotification(attrs,listener);
    }
    public Object invoke(Object proxy,Method method,Object[] args) {
        String name=method.getName();
        if(name.equals("equals"))return proxy==args[0]?Boolean.TRUE:Boolean.FALSE;
        if(name.equals("hashCode"))return new Integer(System.identityHashCode(proxy));
        if(name.equals("toString"))return "DozorNavigation";
        if(proxy!=listener || !name.equals("updateSoPosPosition"))return null;
        long now=System.currentTimeMillis();
        lastPosition=now;
        try {
            PosPosition p=(PosPosition)args[0];
            if(p!=null && ((Integer)args[1]).intValue()==1){
                feed.navigation(now,p.getState(),p.getLatitude().getValue(),p.getLongitude().getValue(),
                    p.getUsedSatellites(),p.getHdop(),p.getSpeed());
                return null;
            }
        }catch(Throwable invalid){}
        feed.navigation(now,Gps.UNAVAILABLE,0,0,0,Double.NaN,65535);
        return null;
    }
    boolean silent(long now,long limit){return !LiveFeed.fresh(now,lastPosition,limit);}
    public void close(){
        DSIListener l=listener;listener=null;
        if(service!=null && l!=null)try{service.clearNotification(attrs,l);}catch(Throwable ignored){}
        service=null;
    }
}
