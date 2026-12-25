package dozor;

import de.esolutions.fw.comm.agent.Agent;
import de.esolutions.fw.comm.asi.navigation.esoposproviderfull.impl.EsoPosProviderFullProxy;
import de.vw.mib.dsi.nav.PosPosition;
import java.lang.reflect.Method;

/** Both position clients must connect on the first radar refresh, even without a VW fix. */
public class NavigationStartTest extends LiveTest {
    PosPosition sample;
    public Object invoke(Object o,Method m,Object[] a){
        if(m.getName().equals("isSoPosPositionValid"))return sample!=null;
        if(m.getName().equals("getSoPosPosition"))return sample;
        return super.invoke(o,m,a);
    }
    void checkStartup(long now,int state){
        Inputs in=new Inputs();
        in.refresh(now);
        var client=EsoPosProviderFullProxy.last;
        assert vehicle!=null && nav!=null && Agent.instance.listener!=null;
        assert client.proxy.alive && client.calls==1;
        assert in.next(now) && in.out.source==LiveFeed.POLL && in.out.state==state;
        in.refresh(now+1000);
        assert client==EsoPosProviderFullProxy.last && client.calls==1;
        in.close();
        assert vehicle==null && nav==null && Agent.instance.listener==null;
        assert failure==null:failure;
    }
    void runStudy(){
        setup();
        sample=new PosPosition(){public int getState(){return 3;}};
        checkStartup(13000,3);
        sample=null;
        checkStartup(15000,Gps.UNAVAILABLE);
        System.out.println("PASS immediate GPS and DSI on first refresh with stale or missing VW position, no duplicate, radar restart");
    }
    public static void main(String[] args){new NavigationStartTest().runStudy();}
}
