package dozor;

import java.lang.reflect.Method;
import java.nio.file.*;
import java.util.Arrays;
import de.vw.mib.asl.api.car.ASLCarFactory;
import de.vw.mib.asl.api.system.*;
import de.vw.mib.asl.api.system.powerstate.*;
import de.vw.mib.asl.framework.api.dsiproxy.*;
import de.vw.mib.asl.internal.car.abstractclasses.dsiadapter.*;
import org.dsi.ifc.careco.*;
import org.dsi.ifc.global.*;

/** Exercise the packaged service through the same listener and factory interfaces as the HU. */
public class PlusTest extends LiveTest implements ClampSignalService, ASLSystemAPI {
    boolean on, active=true, fail;
    int commands,reads,aslReads,subscriptions;
    boolean initial=true;
    Runnable duringRead;
    long time=100000;
    ClampSignalListener signal;
    DSICarEcoAdapter eco;
    StartStop app;
    final Path root=Path.of("data/test-car");
    public void addListener(ClampSignalListener l){assert signal==null;signal=l;if(initial)l.onClamp15ValueChanged(on);}
    public void removeListener(ClampSignalListener l){assert signal==l;signal=null;}
    public boolean isCurrentClamp15Activated(){reads++;return on;}
    public ClampSignalService getClampSignalService(){return this;}
    public DriverDistractionPreventionService getDriverDistractionPreventionService(){return ()->locked;}
    public Object invoke(Object obj,Method m,Object[] args){
        String method=m.getName();
        if(method.equals("getService")){
            assert args[1]==DSICarEco.class : "Start/Stop must not require speed or gear";
            return mock(DSICarEco.class);
        }
        if(method.equals("setNotification") || method.equals("clearNotification")){
            boolean add=method.equals("setNotification");
            assert obj instanceof DSICarEco && Arrays.equals((int[])args[0],new int[]{42,48,8});
            if(add)subscriptions++;
            assert add?eco==null:eco==args[1];eco=add?(DSICarEcoAdapter)args[1]:null;
            return null;
        }
        if(method.equals("setEAStartStop")){
            assert on && !(boolean)args[0];
            commands++;
            if(fail)throw new IllegalStateException("lost reply");
            return null;
        }
        throw new AssertionError(method);
    }
    void allow(int state){
        var opt=new EAViewOptions();opt.opt=new CarViewOption();opt.opt.state=state;
        eco.updateEAViewOptions(opt,1);
    }
    void step(long delta){app.tick(time+=delta);}
    void data(boolean enabled){
        active=!enabled;eco.updateEAStartStop(enabled,1);allow(2);
    }
    void load(){
        if(app!=null)app.close();
        app=new StartStop(root.toFile());step(250);
    }
    void state8(int code){((StartStopVW)eco).updateStartStopState(code,1);}
    void run()throws Exception{
        Files.createDirectory(root);
        ASLSystemFactory.instance=this;ASLCarFactory.api=()->()->{
            aslReads++;
            if(duringRead!=null){Runnable r=duringRead;duringRead=null;r.run();}
            return active;
        };
        DSIProxyFactory.other=()->mock(DSIProxy.class);
        on=false;load();assert signal!=null && eco==null;
        on=true;signal.onClamp15ValueChanged(true);step(250);
        // Replay runs 50–51. Raw EA true, ASL false and state 8 idle.
        data(true);state8(0);step(250);step(1499);assert commands==0;
        step(1);assert commands==1 && reads==1 && aslReads==1;
        step(4100);assert vwcn.Log.lines.isEmpty();
        data(true);step(500);data(false);step(500);
        for(int i=0;i<2400;i++)step(250);
        assert commands==1 && reads==1 && aslReads==1 && subscriptions==1;
        on=false;signal.onClamp15ValueChanged(false);step(250);assert signal==null && eco==null;
        on=true;step(5000);assert commands==1 && eco==null;
        System.out.println("PASS sessions 50/51 raw EA, one absolute OFF at boot, no stale ack, 10 min no polling");
        for(int state:new int[]{6,7,8,2,11}){
            load();data(true);state8(state);step(250);step(5000);assert commands==1;
        }
        load();data(false);state8(0);step(250);step(2000);assert commands==1;
        load();data(true);state8(1);step(250);step(1500);assert commands==2;
        state8(6);step(250);
        assert vwcn.Log.lines.isEmpty();
        load();data(true);step(250);data(false);data(true);step(2000);
        assert commands==2;
        load();data(true);step(250);duringRead=()->data(false);step(1500);step(2000);
        assert commands==2;
        load();data(true);allow(1);step(1000);step(5000);
        eco.updateEAStartStop(false,0);allow(2);step(250);step(7000);assert commands==2;
        load();data(true);step(250);on=false;step(2000);assert commands==2;
        on=true;load();data(true);step(250);fail=true;step(2000);fail=false;step(8000);
        assert commands==3;
        load();app.cycle();step(250);assert app.label().equals("Не влиять") && signal==null && eco==null;
        int k=reads;load();step(600000);assert signal==null && eco==null && reads==k;
        app.cycle();step(1000);assert app.label().equals("Откл. при старте") && signal==null;
        initial=false;load();assert eco!=null && reads==k+1;
        Path profile=root.resolve("touareg-plus-startstop");
        Files.write(profile,new byte[]{0x54,0x50,(byte)248,7});
        load();assert app.label().equals("Не влиять") && signal==null;
        Files.writeString(profile,"bad");load();
        assert app.label().contains("Ошибка") && signal==null && commands==3;
        app.close();
        System.out.println("PASS no RPM, manual overrides, no repeats, missing KL15, state8, confirmation, profile migration");
    }
    public static void main(String[] args)throws Exception{new PlusTest().run();}
}
