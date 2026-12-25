package dozor;

import java.util.*;
import de.vw.mib.asl.internal.mapstream.mosthud.controller.MostHudController;
import de.vw.mib.asl.internal.mapstream.common.api.displaymanagement.DisplayManagementAdapter2;
import de.vw.mib.asl.internal.mapstream.common.api.displaymanagement.asl.DisplayManagementService2;
import de.vw.mib.genericevents.*;

/** VW events, audio replies and the MOST display adapter. */
public abstract class ColumnTest extends MenuTest implements GenericEvents, EventDispatcherHSM, ServiceRegister, EventFactory {
    volatile Target target;
    MostHudController hud;
    boolean observing;
    volatile boolean call;
    int requests,releases,reply;
    public GenericEvents getMainObject(){return this;}
    public EventDispatcherHSM getEventDispatcher(){return this;}
    public EventFactory getEventFactory(){return this;}
    public ServiceRegister getServiceRegister(){return this;}
    public Target getTarget(int n){assert n==1490006;return hud;}
    public int registerTarget(Target t){assert target==null;target=t;t.setTargetId(88);return 88;}
    public void unregisterTarget(int id){assert id==88 && !observing;target=null;}
    public void addObserver(int n,int id){assert id==88 && n==4000015;observing=true;}
    public void removeObserver(int n,int id){assert id==88 && n==4000015;observing=false;}
    public EventGeneric newEvent(int id){EventGeneric e=new EventGeneric();e.event=id;return e;}
    public void send(EventGeneric e){
        assert target!=null && observing && e.sender==88 && e.value==117;
        if(e.event==4000004){releases++;return;}
        assert e.event==4000002;requests++;
        if(reply<0)return;
        EventGeneric result=newEvent(e.reply);result.result=reply;target.gotEvent(result);
    }
    public Object invoke(Object obj,java.lang.reflect.Method m,Object[] args){
        if(m.getName().equals("getAudioState"))return 2;
        if(m.getName().equals("isAudioStateValid"))return true;
        return super.invoke(obj,m,args);
    }
    public static final class ServicesCache {
        public final Map<Object,Object> _registeredServices=new HashMap<>();
    }
    void mostFallback(){
        hud=new MostHudController();ServicesCache cache=new ServicesCache();hud._categoryManager=cache;
        DisplayManagementAdapter2 adapter=new DisplayManagementAdapter2();
        cache._registeredServices.put(DisplayManagementService2.class,adapter);
        adapter._displayId=4;assert !HudSource.map();adapter._displayId=5;
        adapter.activeContext=-1;assert !HudSource.map();adapter.activeContext=4;
        assert HudSource.map();hud=null;
        System.out.println("PASS missing graphics cache, confirmed MOST context only");
    }
}
