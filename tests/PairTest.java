package dozor;

import java.nio.file.*;

/** Use different speed limits with the same camera type to detect crossed speech metadata. */
public final class PairTest extends RoadTest {
    CameraApp app;
    static int[] cam(int metres,int limit){return new int[]{metres,1,0,0,limit};}
    void load(String name,int voice,int distance,boolean beep,int[]... cams)throws Exception{
        Path dir=folder(name,cams);
        Files.writeString(dir.resolve("settings.csv"),"1,"+voice+","+distance+",1,0,"+(beep?1:0)+",65,0,0,0,255,1,1");
        app=new CameraApp(dir.toFile(),this);app.loadDatabase();
    }
    Detector.Event step(int second,int metres,double speed){
        return app.position(1000L*second,52+metres/M,50,speed,0);
    }
    void two(int voice,boolean speeding)throws Exception{
        load("pair"+voice+speeding,voice,0,true,cam(100,60),cam(140,40));
        int speed=speeding?72:36;
        Detector.Event e=step(1,0,72);
        assert e.id==1 && e.next.id==2 && e.limit==60 && e.next.limit==40;
        assert clips.size()==1 && clips.get(0).contains("na_60.mp3");
        step(2,20,speed);assert clips.size()==1 && stops==0;
        busy=false;e=step(3,40,speed);
        System.out.println("PAIR "+speed+" "+clips+" "+app.pageTitle());
        assert clips.size()==2 && clips.get(1).contains("na_40.mp3") && clips.get(1).contains("distance-100.mp3"):clips;
        assert clips.get(1).contains("danil_rus/")== (voice==2);
        e=step(4,60,speed);
        assert e.next!=null && e.next.id==2 && !e.next.announce && e.next.distance==80:app.pageTitle();
        assert app.pageTitle().contains("80 м") && app.pageTitle().contains("40"):app.pageTitle();
        e=step(5,80,speed);assert stops==0;
        busy=false;e=step(6,110,36);
        assert e.id==2 && e.next==null && e.notice==null && !e.announce;
        assert clips.size()==2:clips;
        e=step(7,150,36);
        assert e!=null && e.notice.endsWith("cam_stop_voice.mp3") && clips.size()==3:clips;
        step(8,170,36);
        assert clips.size()==3 && stops==0:clips;
        app.close();
    }
    void threshold(int distance)throws Exception{
        load("threshold"+distance,1,distance,false,cam(120,60),cam(190,80));
        step(1,0,72);busy=false;step(2,20,72);
        assert clips.size()==(distance==0?1:2):clips;
        step(3,40,72);assert clips.size()==(distance==0?1:2):clips;
        step(4,60,72);assert clips.size()==2 && clips.get(1).contains("na_80.mp3");
        app.close();
    }
    void adverse()throws Exception{
        load("adverse",1,0,true,cam(100,90),cam(210,40));
        step(1,0,90);
        assert clips.get(0).contains("na_40.mp3");
        busy=false;Detector.Event e=step(2,20,90);
        assert e.id==2 && e.next.id==1 && clips.size()==2 && clips.get(1).contains("na_90.mp3"):clips;
        app.close();
    }
    void blocked()throws Exception{
        load("blocked",1,0,false,cam(80,60),cam(100,40));
        for(int i=0;i<6;i++)step(i+1,i*20,72);
        busy=false;step(7,120,72);
        assert stops==0 && clips.size()==1:clips;
        app.close();
    }
    void silent()throws Exception{
        load("silent",0,0,false,cam(100,60),cam(140,40));
        step(1,0,72);step(2,20,72);
        assert clips.isEmpty();
        app.close();
    }
    void stopPair()throws Exception{
        load("stopPair",1,0,false,cam(120,60),cam(160,40));
        step(1,0,72);busy=false;step(2,20,72);busy=false;
        assert clips.size()==2;
        for(int t=3;t<70;t++)app.gps(1000L*t,52+20/M,50,Gps.THREE_D,10,1,false);
        step(70,40,72);step(71,60,72);
        assert clips.size()==2:clips;
        app.close();
    }
    void three()throws Exception{
        load("three",1,0,false,cam(100,60),cam(130,50),cam(160,40));
        for(int i=0;i<4;i++){busy=false;step(i+1,i*20,72);}
        assert clips.size()==3 && clips.get(1).contains("na_50") && clips.get(2).contains("na_40"):clips;
        app.close();
    }
    public static void main(String[] args)throws Exception{
        for(int voice:new int[]{1,2})for(boolean over:new boolean[]{true,false})new PairTest().two(voice,over);
        for(int distance:new int[]{0,300})new PairTest().threshold(distance);
        new PairTest().three();new PairTest().stopPair();
        new PairTest().adverse();new PairTest().blocked();new PairTest().silent();
        try(var files=Files.walk(Path.of("."))){
            assert files.noneMatch(f->f.getFileName().toString().matches("trip-[0-9]+[.]dat"));
        }
        System.out.println("PASS two cameras, limit and distance per voice, nearest and speeding, manual range, stale target, single all-clear, silent mode without trip files");
    }
}
