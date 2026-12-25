package dozor;

import java.nio.file.*;
import java.util.*;

/** Drive the same detector, planner and pulse clock as Resident. */
public final class AdaptiveTest extends RoadFixture implements CameraApp.Output,
        Detector.Projection, Cadence.TimedPlayer {
    final Cadence.Rhythm clock=new Cadence.Rhythm();
    final List<String> sounds=new ArrayList<>();
    boolean hud=true,blocked,waiting;
    int cancelled;
    Detector.Event shown;
    Detector.Voice pending;
    CameraApp app;
    long time;
    public Cadence.Rhythm rhythm(){return clock;}
    public boolean freeForTone(){return !playing();}
    public boolean radarAvailable(){return hud;}
    public boolean accepts(long now){return !blocked;}
    public boolean playing(){return pending!=null;}
    public long sinceLastClip(long now){return 5000;}
    public void stop(){if(pending!=null)cancelled++;pending=null;clock.clear();}
    public void show(Detector.Event e){shown=e;if(e==null)clock.clear();}
    public void settingsChanged(){}
    public void playTone(String clip,int vol,long now){play(clip,vol,now);}
    public void play(String clip,int vol,long now){sounds.add(clip);}
    public void playVoice(String clip,int vol,long now,Detector.Voice v){
        assert !v.completed && pending==null;
        if(waiting){pending=v;return;}
        play(clip,vol,now);
        v.completed=true;
    }
    static int[] camera(int metres,int limit){return new int[]{metres,1,0,0,limit};}
    static int[] bump(int metres){return new int[]{metres,64,0,0};}
    void start(String name,int voice,int margin,int[]... rows)throws Exception{
        Path dir=folder(name,rows);
        Files.move(dir.resolve("tp-202612150100-20261215.tpr"),dir.resolve("tp-202612150100-20261215-r5.tpr"));
        Files.writeString(dir.resolve("settings.csv"),"1,"+voice+",0,1,"+margin+",1,65,1,0,0,G16383,1,1,0");
        app=new CameraApp(dir.toFile(),this);
        assert !app.adaptive();
        app.select(CameraApp.TOGGLE_ADAPTIVE);
        app.close();
        app=new CameraApp(dir.toFile(),this);app.loadDatabase();
        assert app.adaptive() && app.settings().hud;
    }
    Detector.Event step(int north,double speed){
        time+=1000;
        Detector.Event e=app.position(time,52+north/M,50,speed,0);
        assert shown==e;
        for(int i=0;i<1000;i+=50)clock.tick(this,time+i);
        return e;
    }
    void crossing(int voice,int margin)throws Exception{
        start("cross-"+voice+"-"+margin,voice,margin,camera(120,60));
        Detector.Event e=step(0,52);
        assert e!=null && e.id==1 && e.limit==60 && e.distance==120 && !e.announce;
        assert step(15,60+margin).quiet && sounds.isEmpty():sounds;
        e=step(32,60+margin+.1);
        assert e.announce && e.over && sounds.size()==1:sounds;
        assert voice==3?sounds.get(0).equals("alert.mp3"):sounds.get(0).contains("na_60.mp3");
        assert step(50,52).quiet && sounds.size()==1:sounds;
        assert !step(68,61+margin).announce;
        assert sounds.size()>1 && sounds.subList(1,sounds.size()).stream().allMatch(s->s.endsWith("beep.mp3")):sounds;
        app.close();
    }
    void silentPass()throws Exception{
        start("silent-pass",1,0,camera(110,60));
        for(int i=0;i<=120;i+=15)step(i,52);
        assert shown==null && sounds.isEmpty():sounds;
        app.close();
    }
    void hudBoth(boolean smart)throws Exception{
        start("hud-"+smart,1,5,camera(120,60));
        if(!smart)app.select(CameraApp.TOGGLE_ADAPTIVE);
        int i=0;
        for(int speed:new int[]{52,60,65,66,54}){
            Detector.Event e=step(i,speed);
            assert e.id==1 && e.limit==60 && e.distance==120-i && !e.rear;
            assert e.quiet==(smart && speed<=65);
            i+=16;
        }
        app.close();
    }
    void noBeeper()throws Exception{
        start("no-beeper",1,20,camera(120,60));
        app.select(5);app.select(6);
        assert !app.settings().beeper && !app.settings().approach;
        assert step(0,60).quiet && sounds.isEmpty();
        assert step(17,61).announce;
        step(34,63);step(52,68);
        assert sounds.size()==1 && sounds.get(0).contains("na_60.mp3"):sounds;
        app.close();
    }
    void competing()throws Exception{
        start("secondary",1,0,camera(70,60),camera(85,70),new int[]{95,3,0,0,60,0,1,250,1});
        Detector.Event e=step(0,52);
        assert e.quiet && e.next.quiet && e.pending.kind==3;
        assert sounds.size()==1 && sounds.get(0).contains("cam-type-801"):sounds;
        assert e.pending.brief && !sounds.get(0).contains("distance-"):sounds;
        step(15,63);assert sounds.size()==2 && sounds.get(1).contains("na_60"):sounds;
        app.close();
    }
    void waitAndSlow(int voice)throws Exception{
        start("wait-"+voice,voice,0,camera(120,60));
        waiting=true;
        step(0,68);
        Detector.Voice first=pending;
        assert first!=null;
        step(19,55);
        assert first.withdrawn && cancelled==1 && pending==null && sounds.isEmpty();
        waiting=false;blocked=true;
        step(34,66);step(52,52);blocked=false;
        assert sounds.isEmpty();
        step(68,66);
        assert sounds.size()==1:sounds;
        app.close();
    }
    void fallback(int variant)throws Exception{
        start("fallback-"+variant,1,0,camera(95,variant==0?0:60));
        if(variant==1)hud=false;
        if(variant==2)app.select(CameraApp.TOGGLE_HUD);
        if(variant==3)app.select(CameraApp.TOGGLE_ADAPTIVE);
        assert step(0,52).announce && sounds.size()==1:variant;
        app.close();
    }
    void slowBump()throws Exception{
        start("slow-bump",1,0,bump(60));
        assert step(0,15).quiet && shown.kind==64;
        step(5,20);step(11,24);step(18,25);
        assert sounds.isEmpty():sounds;
        assert step(25,27).announce && sounds.size()==1 && sounds.get(0).contains("cam-type-64");
        step(33,16);step(38,28);step(46,19);step(51,29);
        assert sounds.size()==2 && sounds.get(1).equals("alert.mp3"):sounds;
        app.close();
    }
    void fix(int north,int speed){
        LiveFeed.Fix fix=new LiveFeed.Fix();
        fix.source=LiveFeed.GPS;fix.at=time+=1000;fix.y=52+north/M;fix.x=50;
        fix.used=10;fix.hdop=1;fix.state=Gps.THREE_D;fix.vehicleSpeed=fix.forwardGear=true;
        fix.speed=speed;app.consume(fix);
    }
    void stopWhileWaiting()throws Exception{
        start("stop",1,0,camera(210,60));
        waiting=true;
        for(int i=0;i<5;i++)fix(i*18,65);
        assert pending!=null && shown.id==1;
        fix(72,0);
        assert app.holding() && shown.id==1 && pending==null && cancelled==1;
        waiting=false;
        for(int i=1;i<=4;i++)fix(72+i*18,65);
        assert sounds.size()==1 && sounds.get(0).contains("na_60.mp3"):sounds;
        app.close();
    }
    void restartAtBump()throws Exception{
        start("bump-restart",1,0,bump(120));
        for(int i=0;i<5;i++)fix(i*10,36);
        assert sounds.size()==1;
        fix(40,0);
        assert app.holding();
        for(int i=1;i<=5;i++)fix(40+i*10,36);
        assert sounds.size()==2 && sounds.get(1).equals("alert.mp3"):sounds;
        app.close();
    }
    void speedSamples(int voice,boolean smart)throws Exception{
        start("sensor-"+voice+"-"+smart,voice,5,camera(210,60));
        if(!smart)app.select(CameraApp.TOGGLE_ADAPTIVE);
        LiveFeed feed=new LiveFeed();
        LiveFeed.Fix fix=new LiveFeed.Fix();
        for(int i=1;i<=5;i++){
            time=i*1000;
            feed.selector(time,4);
            feed.vehicle(time,1,1,0,52);
            feed.direct(time,time,52+i*15/M,50,12,2);
            if(feed.take(time,fix)==1){
                app.consume(fix);
                feed.watchSpeed(fix,app.watchSpeed());
            }
        }
        assert app.watchSpeed() && shown.id==1 && sounds.size()==(smart?0:1):sounds;
        Detector.Event hud=shown;
        int metres=hud.distance;
        sounds.clear();
        for(int speed:new int[]{65,66,68,67}){
            time+=200;
            feed.vehicle(time,1,1,0,speed);
            assert feed.take(time,fix)==-1;
            double fresh=feed.takeSpeed(time);
            assert fresh==speed && Double.isNaN(feed.takeSpeed(time));
            app.speedChanged(time,fresh);
            clock.tick(this,time);
            assert shown==hud && shown.distance==metres;
            assert sounds.size()==(speed==65?0:1):sounds;
        }
        assert smart?(voice==3?sounds.get(0).equals("alert.mp3"):sounds.get(0).contains("na_60")):
            sounds.get(0).endsWith("beep.mp3"):sounds;
        feed.vehicle(6000,1,1,0,68);
        feed.direct(6000,6000,52+93/M,50,12,2);
        assert feed.take(6000,fix)==1;
        app.consume(fix);
        assert shown.id==hud.id && shown.distance<metres && !shown.announce && sounds.size()==1;
        feed.watchSpeed(fix,app.watchSpeed());
        feed.selector(6100,2);
        assert feed.takeSpeed(6100)==-1;
        app.speedChanged(6100,-1);
        assert !app.watchSpeed() && !clock.valid(clock.generation(),6100,false);
        app.close();
    }
    void speedExpiry()throws Exception{
        start("sensor-expiry",1,5,camera(210,60));
        for(int i=0;i<5;i++)fix(i*15,52);
        assert app.watchSpeed();
        waiting=true;
        app.speedChanged(time+200,66);
        Detector.Voice first=pending;
        assert first!=null && first.usefulUntil<=time+Detector.windowMs(shown.distance,66,0);
        assert !first.expired(time+1249) && first.expired(time+1250);
        app.speedChanged(time+400,65);
        assert first.withdrawn && pending==null && cancelled==1;
        app.speedChanged(time+600,66);
        assert pending!=null && pending!=first;
        app.speedChanged(time+1251,68);
        assert pending==null && cancelled==2 && !app.watchSpeed();
        waiting=false;
        app.speedChanged(time+1350,69);
        assert sounds.isEmpty();
        app.close();
    }
    void speedConfirmation()throws Exception{
        start("sensor-confirm",1,5,camera(210,60));
        for(int i=0;i<5;i++)fix(i*15,52);
        waiting=true;
        app.speedChanged(time+800,66);
        Detector.Voice v=pending;
        assert v!=null && v.expired(time+1250);
        fix(78,66);
        assert pending==v && !v.expired(time+500) && !shown.announce;
        app.close();
    }
    void speedGuard()throws Exception{
        LiveFeed f=new LiveFeed();
        LiveFeed.Fix point=new LiveFeed.Fix();
        f.direct(1000,1,52,50,12,1);f.direct(2000,2,52.001,50,12,1);
        f.selector(2000,4);f.vehicle(2000,1,1,0,52);
        assert f.take(2000,point)==1;
        f.watchSpeed(point,true);
        f.vehicle(2100,1,1,0,66);
        assert Double.isNaN(f.takeSpeed(2451));
        f.vehicle(2500,1,1,1,70);
        assert f.takeSpeed(2500)==-1;
        f.vehicle(2600,1,1,0,66);f.noGps();
        assert f.takeSpeed(2600)==-1;
        f.vehicle(2700,1,1,0,72);
        assert Double.isNaN(f.takeSpeed(2700));
    }
    void braking()throws Exception{
        start("brake",2,0,bump(95));
        int[] speeds={45,36,23,22,18,14};
        for(int i=0;i<speeds.length;i++)fix(i*7,speeds[i]);
        assert shown.kind==64 && shown.quiet && sounds.isEmpty():sounds;
        app.close();
    }
    void series(int voice)throws Exception{
        start("series-rearm-"+voice,voice,0,new int[]{70,64,0,0,0,0,1,120,7,0,1},
            new int[]{150,64,0,0,0,0,1,90,7,0,0});
        assert step(0,36).kind==65;
        for(int i=10;i<=60;i+=10)step(i,36);
        for(int i=65;i<=90;i+=5)step(i,18);
        assert sounds.size()==1 && shown.id==2 && shown.quiet:sounds;
        step(100,33);step(110,16);step(120,36);
        assert sounds.size()==2 && sounds.get(1).equals("alert.mp3"):sounds;
        app.close();
    }
    public static void main(String[] args)throws Exception{
        for(int voice=1;voice<=3;voice++){
            for(int margin:new int[]{0,5,10,15,18,20})new AdaptiveTest().crossing(voice,margin);
            new AdaptiveTest().waitAndSlow(voice);
            new AdaptiveTest().speedSamples(voice,true);
            new AdaptiveTest().speedSamples(voice,false);
        }
        for(int i=0;i<4;i++)new AdaptiveTest().fallback(i);
        new AdaptiveTest().silentPass();
        new AdaptiveTest().hudBoth(false);
        new AdaptiveTest().hudBoth(true);
        new AdaptiveTest().noBeeper();
        new AdaptiveTest().stopWhileWaiting();
        new AdaptiveTest().restartAtBump();
        new AdaptiveTest().speedExpiry();
        new AdaptiveTest().speedConfirmation();
        new AdaptiveTest().speedGuard();
        new AdaptiveTest().competing();
        new AdaptiveTest().slowBump();
        new AdaptiveTest().braking();
        for(int voice=1;voice<=3;voice++)new AdaptiveTest().series(voice);
        assert Detector.windowMs(9,36,2)<900 && Detector.windowMs(100,36,2)<8000;
        assert Detector.windowMs(100,36,-2)==10000;
        System.out.println("PASS smart HUD, all margins, speed between fixes in both modes, stale data, reverse, NAV cancellation, braking and series rearm");
    }
}
