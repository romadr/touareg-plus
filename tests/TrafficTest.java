package dozor;

import java.nio.file.*;

/** Real positioning gate + detector. Stationary presentation never admits audio. */
public final class TrafficTest extends RoadTest {
    private CameraApp app;
    private Detector.Event view;
    private final LiveFeed feed=new LiveFeed();
    private final LiveFeed.Fix fix=new LiveFeed.Fix();
    public void show(Detector.Event e){view=e;}
    private void sample(int second,double north,double east,float speed,int gear,boolean car,boolean selector){
        long now=second*1000L;
        if(car)feed.vehicle(now,1,1,0,speed);
        if(selector)feed.selector(now,gear);
        feed.direct(now,now,52+north/M,50+east/(M*Math.cos(Math.toRadians(52))),12,2);
        if(feed.take(now,fix)==1)app.consume(fix);
    }
    private void open(String name,boolean approach)throws Exception{
        Path dir=folder(name,new int[][]{PairTest.cam(500,60)});
        Files.move(dir.resolve("tp-202612150100-20261215.tpr"),dir.resolve("tp-202612150100-20261215-r4.tpr"));
        app=new CameraApp(dir.toFile(),this);app.loadDatabase();
        if(approach){
            for(int i=1;i<=30;i++)sample(i,i*10,0,36,4,true,true);
            assert view!=null && view.id==1 && clips.size()==1:clips;
            busy=false;
        }
    }
    private void longQueue()throws Exception{
        open("traffic-long",true);
        for(int i=31;i<=331;i++){
            sample(i,300,0,0,4,true,true);
            assert view!=null && Math.abs(view.distance-200)<=1 && !app.hasMotion():i;
        }
        for(int i=332;i<=351;i++){
            sample(i,300+(i-331)*.4,0,1.5f,5,true,true);
            assert view!=null && !app.hasMotion():i;
        }
        assert Math.abs(view.distance-192)<=1 && clips.size()==1;
        for(int i=352;i<=361;i++)sample(i,308+(i-351)*10,0,36,4,true,true);
        assert view!=null && app.hasMotion() && clips.size()==1:clips;
        app.close();
        System.out.println("PASS five-minute D queue, S creep updates distance, departure without repeated speech");
    }
    private void departure()throws Exception{
        open("traffic-departure",true);
        for(int i=31;i<=99;i++)sample(i,300,0,0,4,true,true);
        sample(100,300.45,0,2.9f,4,true,true);
        assert view!=null && !app.hasMotion();
        sample(101,302,0,7.5f,4,true,true);
        assert view!=null && !app.hasMotion();
        sample(102,305,0,13.4f,4,true,true);
        for(int i=103;i<=110;i++)sample(i,305+(i-102)*7,0,25.2f,4,true,true);
        assert app.hasMotion() && view!=null && clips.size()==1:clips;
        app.close();
    }
    private void release(int reason)throws Exception{
        open("traffic-release-"+reason,true);
        sample(31,300,0,0,4,true,true);assert view!=null;
        if(reason<=3)sample(32,300,0,0,reason,true,true); // unknown, P, R, N
        if(reason==4)for(int i=32;i<=35;i++)sample(i,300,0,0,4,true,false);
        if(reason==5)sample(32,300,0,0,4,false,true);
        if(reason==6){
            feed.noGps();feed.navigation(32000,Gps.NO_FIX,0,0,0,Double.NaN,0);
            assert feed.take(32000,fix)==1;app.consume(fix);
        }
        if(reason==7)sample(32,300,20,0,4,true,true);
        if(reason==8)sample(32,280,0,0,4,true,true);
        if(reason==9)sample(32,300,0,2.1f,4,true,true);
        assert view==null && clips.size()==1:reason;
        app.close();
    }
    private void missingSpeed()throws Exception{
        open("traffic-speed-gap",true);
        sample(31,300,0,0,4,true,true);
        sample(32,300,0,0,4,false,true);
        assert view==null;
        for(int i=33;i<=40;i++)sample(i,300,0,0,4,true,true);
        for(int i=41;i<=50;i++)sample(i,300+(i-40)*10,0,36,4,true,true);
        assert view!=null && app.hasMotion() && clips.size()==1:clips;
        app.close();
        System.out.println("PASS one missing speed sample in D does not re-arm the same camera");
    }
    private void creepPast()throws Exception{
        open("traffic-past",true);
        for(int i=31;i<=440;i++){
            double north=300+(i-30)*.5;
            sample(i,north,0,1.8f,6,true,true);
            if(north<497)assert view!=null && view.distance>0:i;
            if(north>501)assert view==null:i;
        }
        assert clips.size()==1:clips;app.close();
        open("traffic-no-target",false);
        for(int i=441;i<=450;i++)sample(i,300,0,0,4,true,true);
        assert view==null && clips.size()==1;app.close();
        System.out.println("PASS manual creep past target removes it without all-clear or new stationary target");
    }
    public static void main(String[] args)throws Exception{
        new TrafficTest().longQueue();
        new TrafficTest().departure();
        new TrafficTest().missingSpeed();
        for(int i=0;i<10;i++)new TrafficTest().release(i);
        new TrafficTest().creepPast();
        System.out.println("PASS P/R/N, unknown or stale selector, stale speed, GPS loss, side road and reopening distance clear held target");
    }
}
