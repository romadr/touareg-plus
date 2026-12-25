package dozor;

import java.io.File;
import java.nio.file.*;

/** Use the release classes, a single synthetic street and a controllable audio channel. */
public final class TrackingTest extends RoadTest implements Cadence.VoicePlayer {
    private CameraApp app;
    private Detector.Event view;
    private Detector.Voice voice;
    private boolean blocked;
    private static final double EAST=M*Math.cos(Math.toRadians(52));

    public boolean accepts(long now){return !blocked;}
    public void show(Detector.Event e){view=e;}
    public void playVoice(String names,int level,long now,Detector.Voice v){
        assert !v.completed && !busy;
        voice=v;
        play(names,level,now);
    }
    void finish(){
        if(voice!=null)voice.completed=true;
        busy=false;
    }
    void open(String name,int[]... rows)throws Exception{
        Path dir=folder(name,rows);
        Files.move(dir.resolve("tp-202612150100-20261215.tpr"),dir.resolve("tp-202612150100-20261215-r4.tpr"));
        app=new CameraApp(dir.toFile(),this);
        app.loadDatabase();
        assert app.database().fullExport;
    }
    void fix(int second,double n,double e,double speed,boolean reverse){
        LiveFeed.Fix f=new LiveFeed.Fix();
        f.source=LiveFeed.GPS;f.at=second*1000L;f.used=11;f.hdop=1;f.state=Gps.THREE_D;
        f.y=52+n/M;f.x=50+e/EAST;f.vehicleSpeed=true;f.speed=speed;f.backward=reverse;
        app.consume(f);
    }
    void lane(int degrees,int side,int pause)throws Exception{
        open("lane-"+degrees+"-"+side+"-"+pause,PairTest.cam(650,60));
        double n=0,e=side;
        for(int i=1;i<=62;i++){
            int turn=i==23?degrees:i==24+pause?-degrees:0;
            n+=10*Math.cos(Math.toRadians(turn));
            e+=10*Math.sin(Math.toRadians(turn));
            fix(i,n,e,36,false);
            if(side!=0)assert view==null && clips.isEmpty():i+" "+clips;
            else if(i>=21)assert view!=null && view.id==1 && clips.size()==1 && stops==0:i+" "+clips;
            if(i==27)finish();
        }
        app.close();
    }
    void bend(int sign)throws Exception{
        open("bend-"+sign,PairTest.cam(760,60));
        for(int i=0;i<91;i++){
            double n=i*30/3.6,remaining=760-n;
            double side=26*(1-Math.cos(remaining/90))+(i==73?-1.5:1.5);
            fix(i+1,n,sign*side,30,false);
            if(i==46)finish();
            if(i>=46)assert view!=null && view.id==1 && clips.size()==1:i+" "+clips;
        }
        app.close();
    }
    void parallel(int range,int side,int start)throws Exception{
        open("parallel-"+range+"-"+side+"-"+start,PairTest.cam(710,60));
        app.change(distance(range));
        for(int i=start;i<36;i++){
            fix(i+1,20*i,side+1.4*Math.sin(2*i),72,false);
            if(Math.abs(side)==20)assert view==null && clips.isEmpty():i+" "+clips;
            else if(i>=Math.max(18,start+5))assert view!=null && clips.size()==1:i+" "+clips;
        }
        app.close();
    }
    void light(int shift,boolean returnToRoad)throws Exception{
        open("light-"+shift+"-"+returnToRoad,new int[]{350,3,0,0,0,0,1,200,3});
        app.change(distance(50));
        double prior=returnToRoad?shift:0;
        for(int step=0;step<68;step++){
            double north=step*5;
            double fraction=Math.max(0,Math.min(1,(north-85)/25));
            double east=shift*(returnToRoad?1-fraction:fraction);
            double speed=Math.sqrt(25+(east-prior)*(east-prior))*3.6;
            app.position((step+1)*1000L,52+north/M,50+east/EAST,speed,
                (360+Math.toDegrees(Math.atan2(east-prior,5)))%360);
            prior=east;
            if(busy)finish();
        }
        assert clips.size()==(returnToRoad || shift==0?1:0):shift+" "+returnToRoad+" "+clips;
        if(!clips.isEmpty())assert clips.get(0).contains("cam-type-803") && !clips.get(0).contains("60.mp3"):clips;
        app.close();
    }
    void diagonal(int sign)throws Exception{
        open("diagonal-"+sign,PairTest.cam(140,60));
        for(int i=0;i<17;i++){
            double a=Math.toRadians(20);
            fix(i+1,10*i*Math.cos(a),sign*(10*i*Math.sin(a)-8),36,false);
            assert view==null && clips.isEmpty():i+" "+clips;
        }
        app.close();
    }
    void firstCamera()throws Exception{
        // The first confirmed GPS course points within 5 m of a rear camera
        // whose recorded direction is off by 6 degrees. The sign is farther.
        int west=(int)Math.round(-5e6/EAST);
        open("first-camera",new int[]{143,1,6,0,60,west,3},new int[]{197,725,0,0,50});
        for(int i=0;i<3;i++)fix(i+1,(i-2)*25,0,90,false);
        assert view!=null && view.id==1 && view.next!=null && view.next.id==2;
        assert clips.size()==1 && clips.get(0).equals("cam-type-1-brief.mp3 na_60.mp3 rear_mode.mp3"):clips;
        app.close();
    }
    static void corner(int sign,int variant){
        Gps g=new Gps();
        for(int i=0;i<=3;i++){
            int state=g.sample(i*1000L,52+7*i/M,50,Gps.THREE_D,12,1,true,24,true,true);
            if(i>=2)assert state==Gps.MOVE;
        }
        assert g.sample(4000,52+22/M,50+sign*4/EAST,Gps.THREE_D,12,1,true,18,true,true)==Gps.WAIT;
        // Continue into the turn, lose VW speed, reverse the lateral step or jump.
        double east=variant==2?-6:variant==3?20:9.5;
        int action=g.sample(5000,52+22/M,50+sign*east/EAST,Gps.THREE_D,12,1,true,24,true,variant!=1);
        if(variant==0)assert action==Gps.MOVE && g.heading()==(sign>0?90:270):g.diagnostic();
        else assert action==Gps.CLEAR && "jump".equals(g.diagnostic()):g.diagnostic();
    }
    void outage(int phase)throws Exception{
        open("loss-"+phase,PairTest.cam(430,60));
        for(int i=1;i<=3;i++)app.position(i*1000L,52+(i-1)*20/M,50,72,0);
        assert clips.size()==1 && voice!=null;
        // Not started, speaking limit, speaking distance, completed, denied.
        if(phase==1)voice.infoAt=5000;
        if(phase==2)voice.infoAt=3900;
        if(phase==3)finish();
        if(phase==4)busy=false;
        app.gps(4000,0,0,Gps.NO_FIX,0,0);
        assert view==null && !busy;
        for(int i=6;i<=8;i++)app.position(i*1000L,52+(i-1)*20/M,50,72,0);
        assert view!=null && clips.size()==(phase<2?2:1):clips;
        if(phase<2)assert clips.get(1).equals("cam-type-1-brief.mp3 na_60.mp3"):clips;
        app.gps(9000,0,0,Gps.TWO_D,0,0);
        for(int i=11;i<=21;i++)app.position(i*1000L,52+(i-1)*20/M,50,72,0);
        assert view!=null && clips.size()==(phase<2?2:1):clips;
        app.close();
    }
    void exit(boolean reverse)throws Exception{
        open("exit-"+reverse,PairTest.cam(180,60));
        app.position(1000,52,50,72,0);
        assert busy;
        if(reverse){
            fix(2,10,0,0,false);
            assert busy && view==null;
            fix(3,10,0,0,true);
        }else{
            app.position(2000,52+16/M,50+9/EAST,72,30);
            assert busy && view!=null;
            app.position(3000,52+24/M,50+26/EAST,72,65);
        }
        assert !busy && view==null && stops==1;
        app.close();
    }
    void pair()throws Exception{
        open("fastPair",PairTest.cam(160,60),PairTest.cam(230,40));
        app.position(1000,52,50,108,0);
        finish();
        app.position(2000,52+30/M,50,108,0);
        assert clips.size()==2 && clips.get(1).contains("na_40.mp3"):clips;
        finish();
        app.gps(3000,0,0,Gps.NO_FIX,0,0);
        app.position(6000,52+120/M,50,108,0);
        assert view.next!=null && clips.size()==2;
        app.close();
    }
    void shortNotice()throws Exception{
        open("shortNotice",PairTest.cam(100,60));
        blocked=true;
        for(int i=1;i<=4;i++)app.position(i*1000L,52+(i-1)*20/M,50,72,0);
        assert clips.isEmpty();
        blocked=false;
        app.position(5000,52+80/M,50,72,0);
        assert clips.size()==1 && clips.get(0).equals("alert.mp3"):clips;
        finish();
        app.position(6000,52+105/M,50,72,0);
        assert clips.size()==1 && voice==null;
        app.close();
    }
    static void motion()throws Exception{
        Gps g=new Gps();
        for(int i=0;i<=3;i++)g.sample(i*1000L,52+10*i/M,50,Gps.THREE_D,12,1,true,36+i*4,true,true);
        assert Math.abs(g.acceleration()-4/3.6)<.001;
        assert g.sample(4000,52+30/M,50+10/EAST,Gps.THREE_D,12,1,true,48,true,true)==Gps.CLEAR;
        assert "jump".equals(g.diagnostic());
        assert CameraApp.distanceAhead(36,-2,4)==28 && CameraApp.distanceAhead(36,2,4)==52;
        assert CameraApp.distanceAhead(7.2,-2,7)==1;
        File bank=new File(Resident.HOME,"pcm-v6");
        for(String dir:new String[]{"","danil_rus/"}){
            String base="alert.mp3 "+dir+"cam-type-1.mp3 "+dir+"na_60.mp3";
            Pcm.Layout full=new Pcm.Layout(bank,base+" "+dir+"distance-300.mp3");
            assert full.infoMs==new Pcm.Layout(bank,base).duration && full.infoMs<full.lastMs;
        }
    }
    static void coverage()throws Exception{
        File file=Resident.HOME.listFiles(f->f.getName().startsWith("tp-") && f.getName().endsWith(".tpr"))[0];
        CameraDB db=new CameraDB(file);
        Nearby cache=new Nearby(db);
        Settings defaults=distance(0);
        java.util.Set<Integer> kinds=new java.util.HashSet<>();
        int groups=0;
        for(int p=CameraDB.HEADER;p<db.end();p+=CameraDB.STEP){
            int kind=db.kind(p);
            if(kinds.add(kind)){
                int bit=AlertLimits.group(kind);
                assert Integer.bitCount(bit)==1:kind;
                groups|=bit;
                int speed=kind==18?12:90;
                assert defaults.allows(kind,speed):kind;
                for(int i=0;i<14;i++)
                    assert defaults.toggleGroup(i).allows(kind,speed)==(bit!=(1<<i)):kind+" "+i;
            }
        }
        assert groups==AlertLimits.ALL;
        assert AlertLimits.group(3)!=AlertLimits.group(1);
        assert AlertLimits.group(727)==AlertLimits.group(724);
        assert AlertLimits.group(763)==AlertLimits.group(730);
        assert AlertLimits.group(704)==AlertLimits.group(705);
        assert AlertLimits.group(710)!=AlertLimits.group(728);
        assert AlertLimits.group(725)!=AlertLimits.group(704);
        for(int k:new int[]{12,14,41,42,43,108,172})assert defaults.allows(k,90);
        for(int k:new int[]{5,6,104,105,707,709})assert !defaults.allows(k,90);
        String profile="1,2,300,0,5,0,70,1,0,0,0,0,0,1";
        for(String suffix:new String[]{"",","+"X".repeat(36),","+"X".repeat(71)}){
            Settings prior=new Settings(profile+suffix);
            assert prior.groups==AlertLimits.ALL && prior.voice==2 && !prior.accent && prior.scheme==1 && prior.distance==300;
            assert prior.allows(1,20) && prior.allows(763,20) && !prior.allows(7,39);
            assert prior.toString().split(",").length==14;
        }
        File saved=new File("groups.csv");
        Settings choices=defaults;
        for(int i=0;i<14;i++)choices=choices.toggleGroup(i);
        choices.save(saved);
        assert Settings.load(saved).groups==0;
        choices.toggleGroup(13).save(saved);
        assert Settings.load(saved).groups==(1<<13);
        // Compare the padded cache with an unfiltered scan at both edges
        // and after a change of distance setting without moving the car.
        for(int p=CameraDB.HEADER;p<db.end();p+=997*CameraDB.STEP){
            double lat=db.word(p+4)*1e-6,lon=db.word(p+8)*1e-6;
            double east=M*Math.cos(Math.toRadians(lat));
            for(int setting:new int[]{0,50,100,200,1000}){
                cache.select(lat,lon,setting);
                for(int side:new int[]{-1,1}){
                    double y=lat+side*499/M,x=lon+side*499/east;
                    int n=cache.select(y,x,setting),cursor=0;
                    double scale=M*Math.cos(Math.toRadians(y));
                    int end=db.first((int)Math.ceil((y+2106/M)*1e6));
                    for(int q=db.first((int)Math.floor((y-2106/M)*1e6));q<end;q+=CameraDB.STEP){
                        double dy=(db.word(q+4)*1e-6-y)*M,dx=(db.word(q+8)*1e-6-x)*scale;
                        int range=setting>100?setting:Math.max(db.small(q+20),db.small(q+22))+setting;
                        double r=Math.min(2105,1.1*range+5);
                        if(dx*dx+dy*dy>r*r)continue;
                        while(cursor<n && cache.at(cursor)<q)cursor++;
                        assert cursor<n && cache.at(cursor)==q:setting+" "+q;
                    }
                }
            }
        }
        db.closeReads();
        System.out.println("PASS cache boundaries, 14 group switches and legacy reset for "+kinds.size()+" alert types");
    }
    void steering(int sign,boolean winding)throws Exception{
        open("steer-"+sign+"-"+winding,PairTest.cam(180,60));
        LiveFeed feed=new LiveFeed();
        LiveFeed.Fix f=new LiveFeed.Fix();
        feed.direct(0,1,52,50,12,1);
        for(int i=1;i<=5;i++){
            long now=i*1000;
            feed.selector(now-200,4);
            // Identical final wheel angle and yaw. Only steering velocity
            // distinguishes winding into a turn from straightening up.
            int wheel=i==4 || i==5?sign*60:0;
            int previous=i==4 && !winding?sign*100:wheel/3;
            feed.vehicle(now-200,1,1,0,36,previous,sign*10);
            feed.vehicle(now,1,1,0,36,wheel,wheel==0?0:sign*12);
            feed.direct(now,now,52+10*i/M,50,12,1);
            assert feed.take(now,f)==1 && f.projected;
            app.consume(f);
            if(i==4){
                assert Math.abs(f.turn-sign*(winding?22.9596:1.5756))<.001:f.turn;
                assert (view==null)==winding;
                assert clips.size()==(winding?0:1);
            }
            if(i==5 && !winding)assert view!=null && view.id==1 && clips.size()==1;
        }
        app.close();
    }
    void closing()throws Exception{
        open("no-progress",PairTest.cam(250,60));
        // A plausible speed and heading alone must not qualify distant
        // cameras when the positions oscillate without getting closer.
        for(int i=1;i<=8;i++){
            app.position(i*1000L,52,50+(i%2)/EAST,36,0);
            assert view==null && clips.isEmpty();
        }
        for(int i=9;i<=11;i++)app.position(i*1000L,52+(i-8)*10/M,50,36,0);
        assert view!=null && view.id==1 && clips.size()==1;
        app.close();
    }
    static void roadFrame(){
        Geometry g=new Geometry();
        // Rotating both the road and target must preserve the offset and
        // physical range, including the wrap through geographic north.
        for(int course=0;course<360;course+=3){
            double a=Math.toRadians(course),c=Math.cos(a),s=Math.sin(a);
            g.target(101*s+8.25*c,101*c-8.25*s);
            assert g.covers(1,course,18,120,0,0,0);
            assert Math.abs(g.offset-8.25)<1e-8 && g.forward(course)==101;
            assert !g.covers(1,course,18,120,0,100,0);
            g.target(-117*s,-117*c);
            assert !g.covers(1,course,18,100,160,0,0);
            assert g.covers(2,course,18,100,160,0,0);
            assert g.covers(3,course,18,100,160,0,0);
            assert !g.covers(3,course,18,160,100,0,0);
        }
        assert Geometry.azimuth(-.001,1)==0;
    }
    void passedWhileSpeaking()throws Exception{
        open("passed-while-speaking",PairTest.cam(80,60),PairTest.cam(210,40));
        app.position(1000,52,50,72,0);
        Detector.Voice first=voice;
        assert first!=null && busy && clips.size()==1;
        app.position(2000,52+40/M,50,72,0);
        assert busy && stops==0 && clips.size()==1;
        app.position(4000,52+90/M,50,72,0);
        assert first.passed && !first.completed;
        assert stops==1 && clips.size()==2 && voice!=first && view.id==2:stops+" "+clips;
        assert clips.get(1).contains("na_40") && !clips.get(1).contains("cam_stop");
        app.close();
    }
    void shallowExit(boolean recover)throws Exception{
        open("shallow-"+recover,PairTest.cam(150,60));
        app.position(1000,52,50,72,0);
        assert busy;
        app.position(2000,52+14/M,50+14/EAST,72,40);
        app.position(3000,52+28/M,50+28/EAST,72,40);
        assert busy && clips.size()==1 && stops==0;
        app.position(4000,52+42/M,50+(recover?10:42)/EAST,72,recover?0:40);
        assert busy==recover && stops==(recover?0:1) && clips.size()==1:recover+" "+stops;
        app.close();
    }
    public static void main(String[] args)throws Exception{
        new TrackingTest().passedWhileSpeaking();
        new TrackingTest().shallowExit(false);
        new TrackingTest().shallowExit(true);
        System.out.println("PASS passed voice releases next camera, shallow exit and single missing fix");
        roadFrame();
        new TrackingTest().closing();
        System.out.println("PASS rotated camera frames, direction-specific coverage and measured closing");
        for(int sign:new int[]{-1,1}){
            new TrackingTest().steering(sign,true);
            new TrackingTest().steering(sign,false);
            new TrackingTest().bend(sign);
            new TrackingTest().diagonal(sign);
            for(int range:new int[]{0,50,100})for(int side:new int[]{12,20})
                for(int start:new int[]{0,23})new TrackingTest().parallel(range,sign*side,start);
            for(int v=0;v<4;v++)corner(sign,v);
        }
        for(int shift:new int[]{-30,-25,-20,0,20,25,30}){
            new TrackingTest().light(shift,false);
            new TrackingTest().light(shift,true);
        }
        System.out.println("PASS light on approach, return to controlled road, parking and parallel side exits");
        new TrackingTest().firstCamera();
        System.out.println("PASS bends, diagonal crossings, noisy parallels, early camera and verified slow turns");
        for(int angle:new int[]{20,25,30,-30})for(int pause:new int[]{0,3})for(int side:new int[]{0,40})
            new TrackingTest().lane(angle,side,pause);
        for(int i=0;i<5;i++)new TrackingTest().outage(i);
        new TrackingTest().exit(true);
        new TrackingTest().exit(false);
        new TrackingTest().pair();
        new TrackingTest().shortNotice();
        motion();coverage();
        System.out.println("PASS lane changes, parallel roads, GPS retry budget, reverse, exits, speed and PCM timing");
    }
}
