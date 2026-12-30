package vwcn;

import dozor.CountryInput;
import de.vw.mib.asl.api.navigation.util.*;
import de.vw.mib.asl.internal.navigation.gateway.INavGateway;
import de.vw.mib.asl.framework.api.dsiproxy.*;
import org.dsi.ifc.networking.*;
import java.util.ArrayList;
import java.lang.reflect.*;

public class CountryTest implements InvocationHandler {
    boolean demo,valid=true;
    Y5Wifi client;
    ArrayList<String> requests=new ArrayList<>();
    <T>T mock(Class<T> t){return t.cast(Proxy.newProxyInstance(t.getClassLoader(),new Class[]{t},this));}
    public Object invoke(Object o,Method m,Object[] a){
        switch(m.getName()){
            case "getNavGateway":return mock(INavGateway.class);
            case "isEtcDemoModeStateValid":return valid;
            case "getEtcDemoModeState":return demo;
            case "isSoPosPositionValid":case "isSoPosPositionDescriptionValid":
            case "isSoPosPositionDescriptionInProgressData":case "isRgActiveValid":return false;
            case "getService":assert a[1]==DSIWLAN.class;return mock(DSIWLAN.class);
            case "addResponseListener":client=(Y5Wifi)a[2];return null;
            case "setNotification":
                client.updateFiveGHzAllowed(false,1);client.updateFiveGHzStatus(3,1);return null;
            case "setCurrentCountry":
                assert Boolean.TRUE.equals(a[0]);
                requests.add((String)a[1]);return null;
            default:throw new AssertionError(m);
        }
    }
    static void gates(){
        assert CountryGrid.lookup(55.75,37.61).equals("RUS");
        assert CountryGrid.lookup(52.52,13.4).equals("DEU");
        assert CountryGrid.lookup(51.12,71.43).equals("KAZ");
        assert CountryGrid.lookup(44.95,34.1).equals(""); // disputed
        assert CountryGrid.lookup(49, -100).equals(""); // border
        assert CountryGrid.lookup(Double.NaN,100).equals("") && CountryGrid.lookup(0,0).equals("");
        assert Y5Country.code("rUs").equals("RUS") && Y5Country.code("XXX").equals("");
        assert Y5Country.choose(0,"RUS",true,"",false,0).equals("");
        assert Y5Country.choose(0,"RUS",false,"",false,0).equals("");
        assert Y5Country.choose(0,"RUS",true,"",false,0).equals("RUS");
        for(int i=0;i<3;i++)assert Y5Country.choose(0,"DEU",true,"RUS",true,0).equals("");
        for(int i=0;i<3;i++)assert Y5Country.choose(0,"",false,"RUS",true,-1).equals("");
        assert Y5Country.choose(0,"",false,"RUS",true,1).equals("RUS");
        assert Y5Country.choose(0,"",false,"RUS",false,1).equals("");
        assert Y5Country.choose(-1,"",false,"",false,0).equals("");
    }
    static void fallback(){
        assert Y5Country.forWifi(0,0,"","","").equals("");
        assert Y5Country.forWifi(14999,0,"","","").equals("");
        assert Y5Country.forWifi(15000,0,"","","").equals("RUS");
        assert Y5Country.forWifi(20000,0,"DEU","RUS","").equals("");
        assert Y5Country.forWifi(25000,0,"DEU","","DEU").equals("DEU");
        assert Y5Country.forWifi(30000,0,"","","").equals("");
        assert Y5Country.forWifi(45000,0,"","","").equals("DEU");
        assert Y5Country.forWifi(50000,1,"","","").equals("");
        Y5Country.forWifi(55000,0,"RUS","","RUS");
    }
    void acknowledge(long now,int code)throws Exception{
        Field clock=CarPlayStatusTest.field(client,"started");
        clock.setLong(client,System.currentTimeMillis()-20);
        client.responseSetCurrentCountry(code);
        clock.setLong(client,now);
    }
    void refresh()throws Exception{
        Field adapter=Y5Country.class.getDeclaredField("wifi");
        adapter.setAccessible(true);
        adapter.set(null,null);
        ASLNavigationUtilFactory.instance=mock(ASLNavigationUtilAPI.class);
        DSIProxyFactory.other=()->mock(DSIProxy.class);
        CountryInput in=new CountryInput();
        int previous=0;
        // Warm radio with a stale VW position. Do not lose an already
        // available 5 GHz session before first reporting the real country.
        for(int sec=0;sec<=1260;sec++){
            long now=1000000+1000L*sec;
            if(sec==900){client.updateFiveGHzAllowed(false,1);client.updateFiveGHzStatus(3,1);}
            if(sec==1020){client.updateFiveGHzAllowed(true,1);client.updateFiveGHzStatus(1,1);}
            if(sec<1100)in.fix(now,1000+10*sec,55.75,37.61,21,3);
            Y5Country.poll(now);
            if(sec==0){client.updateFiveGHzAllowed(true,1);client.updateFiveGHzStatus(1,1);}
            if(previous!=requests.size()){
                assert requests.size()==previous+1 && requests.get(previous).equals("RUS");
                if(previous==0)assert sec==5;
                if(previous==1)assert sec>=305 && sec<=317;
                if(previous==2)assert sec>=605 && sec<=629;
                if(previous==3)assert sec>=900 && sec<=912;
                if(previous==4)assert sec>=1200 && sec<=1224;
                previous++;
                acknowledge(now,0);
            }
            if(sec==899)assert previous==3;
            if(sec==915)assert previous==4;
        }
        assert previous==5:requests; // Renew the last country after GPS loss.
        in.close();
        System.out.println("PASS active 5 GHz at startup, 5-minute renewals, permission loss and last-country renewal after GPS loss");
    }
    void requestLimits()throws Exception{
        DSIProxyFactory.other=()->mock(DSIProxy.class);
        Y5Wifi w=new Y5Wifi();
        assert w.open();
        w.updateFiveGHzAllowed(true,1);w.updateFiveGHzStatus(1,1);
        w.report(0);w.offer("RUS",0);
        acknowledge(0,3);w.report(1000);w.offer("RUS",29999);
        assert requests.size()==1;
        w.offer("RUS",30000);acknowledge(30000,3);w.report(31000);
        w.offer("RUS",700000);
        assert requests.size()==2;
        w.offer("DEU",710000);w.offer("RUS",711000);
        w.report(740000);w.offer("RUS",750000);
        assert requests.size()==3; // no transaction ID, keep unresolved request isolated
        acknowledge(710000,0);w.report(750100);w.offer("DEU",1110000);
        assert requests.size()==3;
        System.out.println("PASS busy reply bounded to one retry, pending, timeout and late reply isolated");
    }
    void run()throws Exception{
        ASLNavigationUtilFactory.instance=mock(ASLNavigationUtilAPI.class);
        DSIProxyFactory.other=()->mock(DSIProxy.class);
        CountryInput in=new CountryInput();
        valid=false;
        in.fix(10000,100,55.75,37.61,20,5); Y5Country.poll(10000);
        valid=true;demo=true;
        in.fix(15000,110,55.75,37.61,20,5); Y5Country.poll(15000);
        demo=false;
        in.fix(20000,120,55.75,37.61,20,5);in.report();Y5Country.poll(20000);
        Y5Country.poll(25000); // stale
        in.fix(30000,130,55.75,37.61,20,5);Y5Country.poll(30000);
        in.fix(35000,140,55.75,37.61,4,5);Y5Country.poll(35000);
        in.fix(40000,150,55.75,37.61,20,500);Y5Country.poll(40000);
        in.fix(45000,160,55.75,37.61,20,5);Y5Country.poll(45000);
        in.fix(50000,170,56.75,37.61,20,5);Y5Country.poll(50000); // jump
        in.fix(55000,170,55.75,37.61,20,5);Y5Country.poll(55000); // repeated timestamp
        assert client!=null && WlanCadence.allowed==0 && WlanCadence.state==3 && requests.isEmpty();
        in.fix(60000,180,55.75,37.61,20,5);Y5Country.poll(60000);
        assert requests.size()==1 && requests.get(0).equals("RUS"):requests;
        in.fix(65000,190,55.75,37.61,20,5);Y5Country.poll(65000);
        assert requests.size()==1;
        // The DSI callback reads wall time, while the tests use a synthetic boot clock.
        CarPlayStatusTest.field(client,"started").setLong(client,System.currentTimeMillis()-10);
        client.responseSetCurrentCountry(0);
        client.updateFiveGHzAllowed(true,1);client.updateFiveGHzStatus(1,1);
        in.fix(70000,200,55.75,37.61,20,5);Y5Country.poll(70000);
        assert WlanCadence.result==0 && WlanCadence.allowed==1 && WlanCadence.interval("RUS")==12000;
        in.close();
        Y5Country.poll(90000);
        assert requests.size()==1;
    }
    public static void main(String[] args)throws Exception{
        gates();
        fallback();
        new CountryTest().run();
        new CountryTest().refresh();
        new CountryTest().requestLimits();
        System.out.println("PASS VW country priority, offline GPS, missing-country RUS fallback, last country, demo and conflict handling");
    }
}
