package dozor;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Exercise the actual ECJ-compiled classes without Android, network access or a live HU. */
public class RoadTest extends DriveTest {
    final List<String> clips=new ArrayList<>();
    boolean busy;
    int stops;
    public void play(String names,int level,long t){clips.add(names);busy=true;}
    public boolean playing(){return busy;}
    public void stop(){if(busy)stops++;busy=false;}
    static Settings distance(int value){
        return new Settings(PROFILE.replaceFirst("1,1,0,","1,1,"+value+","));
    }
    static void advance()throws Exception{
        File prefs=new File("early.csv");
        for(int value:new int[]{0,50,100,200,300,500,700,1000}){
            Settings s=distance(value);
            s.save(prefs);
            Settings copy=Settings.load(prefs);
            assert copy.distance==value && copy.advance()==(value<=100?value:0);
            assert copy.fixedDistance()==(value<=100?0:value);
        }
        Settings s=distance(100);
        Settings last=s.toggleGroup(13);
        last.save(prefs);
        Settings restored=Settings.load(prefs);
        assert restored.distance==100 && !restored.allows(171,40) && !restored.allows(17,40);
        assert restored.allows(763,0) && restored.allows(730,0);
        Path path=Path.of("tp-202612150100-20261215-r3.tpr");
        for(int mode:new int[]{0,1,2}){
            int base=mode==2?250:mode==0?165:150;
            for(int m:new int[]{base+30,base+80,base+130}){
                write(path,new int[][]{{m,64,mode==2?180:0,0,0,0,mode}});
                CameraDB db=new CameraDB(path.toFile());
                for(int value:new int[]{0,50,100,200}){
                    var event=new Detector(db).update(distance(value),1000,52,50,72,0);
                    int limit=value==200?(mode==0?220:200):base+value;
                    assert (event!=null)==(m<limit):mode+" "+m+" "+value;
                    if(event!=null)assert event.announce && Math.abs(event.distance-m)<2;
                }
                db.closeReads();
            }
        }
        for(int range:new int[]{500,2000}){
            write(path,new int[][]{{range+120,1,0,0,0,0,1,range}});
            CameraDB db=new CameraDB(path.toFile());
            int initial=0;
            for(int value:new int[]{0,50,100}){
                Detector detector=new Detector(db);
                Detector.Event event=null;
                for(int i=0;i<40 && event==null;i++)
                    event=detector.update(distance(value),1000+i*1000,52+i*10/M,50,36,0);
                assert event!=null && event.announce;
                if(value==0)initial=event.distance;
                assert initial>range*.85 && Math.abs(event.distance-initial-value)<3:range+" "+value+" "+event.distance;
                if(range==2000)assert !Speech.clips(distance(value),event).contains("distance-1000");
            }
            db.closeReads();
        }
        // A rear camera's post-pass distance is 250 m with or without an advance.
        write(path,new int[][]{{200,1,0,0,0,0,3,150}});
        CameraDB rear=new CameraDB(path.toFile());
        for(int value:new int[]{0,100}){
            Detector detector=new Detector(rear);
            for(int i=0;i<=24;i++){
                var event=detector.update(distance(value),1000+i*1000,52+i*20/M,50,72,0);
                if(i==0)assert (event!=null)==(value==100);
                if(i==22)assert event!=null && event.kind==1;
                if(i==24)assert event==null || event.id==0;
            }
        }
        rear.closeReads();
        System.out.println("PASS saved +50/+100 m, fixed distance, both directions, 2 km approach and actual spoken distances");
    }
    static final class BusyTurn extends RoadTest implements Cadence.TimedPlayer {
        final Cadence.Rhythm clock=new Cadence.Rhythm();
        boolean navigation=true;
        public boolean accepts(long t){return true;}
        public boolean freeForTone(){return !navigation && !playing();}
        public Cadence.Rhythm rhythm(){return clock;}
        public void playTone(String c,int v,long t){throw new AssertionError(c);}
        public void playVoice(String c,int v,long t,Detector.Voice voice){play(c,v,t);}
        void check()throws Exception{
            Path root=folder("bump-turn",new int[][]{{130,64,0,0}});
            CameraApp app=new CameraApp(root.toFile(),this);app.loadDatabase();
            for(int i=0;i<3;i++)app.position(1000L+i*1000,52+i*10/M,50,36,0);
            assert clips.isEmpty():clips;
            navigation=false;
            for(int i=3;i<6;i++)app.position(1000L+i*1000,52+i*10/M,50,36,0);
            assert clips.size()==1 && clips.get(0).contains("cam-type-64"):clips;
            app.close();
        }
    }
    void bump()throws Exception{
        new BusyTurn().check();
        Path root=folder("bump",new int[][]{{100,64,0,0}});
        CameraApp app=new CameraApp(root.toFile(),this);app.loadDatabase();
        var event=app.position(1000,52,50,72,0);
        assert event.kind==64 && event.announce && !event.over;
        assert !app.pageTitle().contains("переход");
        for(int voice=1;voice<=2;voice++){
            Settings s=new Settings(PROFILE.replaceFirst("1,1,","1,"+voice+","));
            String sound=Speech.clips(s,event);
            assert sound.contains("cam-type-64.mp3") && !sound.contains("cam-type-7.mp3");
            assert new Pcm(new File(Resident.HOME,"pcm-v6"),sound,65).duration>0;
        }
        app.toggleGroup(7);
        assert app.position(3000,52,50,72,0)==null;
        app.close();
        System.out.println("PASS ordinary bump, one phrase in both voices, no overspeed, group switch");
    }
    void series()throws Exception{
        Path path=folder("series",new int[][]{{150,64,0,0},{175,64,0,1},{200,65,0,0},{285,64,0,0}});
        CameraApp app=new CameraApp(path.toFile(),this);app.loadDatabase();
        for(int i=0;i<66;i++){
            if(i%4==0)busy=false;
            app.position(1000+i*1000,52+i*5/M,50,18,0);
        }
        assert clips.size()==2 && clips.get(0).contains("cam-type-65.mp3") &&
            clips.get(1).contains("cam-type-64.mp3"):clips;
        assert app.diagnosticCounts().contains("bumpJoined=0"):app.diagnosticCounts();
        app.close();clips.clear();busy=false;
        // The second bump sits well outside its own early-warning rectangle.
        // It must still be found when the first one becomes audible.
        path=folder("short-neighbour",new int[][]{{900,64,0,0,0,0,1,500},{950,64,0,0,0,0,1,100}});
        app=new CameraApp(path.toFile(),this);app.loadDatabase();
        Nearby near=new Nearby(app.database());
        assert near.select(52,50,0)==1;
        for(int i=0;i<48;i++)app.position((i+1)*1000L,52+i*10/M,50,36,0);
        assert clips.size()==1 && clips.get(0).contains("cam-type-65.mp3"):clips;
        app.close();clips.clear();busy=false;
        path=folder("parallel",new int[][]{{110,64,0,0},{135,64,0,0,0,180},{145,64,180,0}});
        app=new CameraApp(path.toFile(),this);app.loadDatabase();
        assert app.position(1000,52,50,36,0).kind==64;
        busy=false;app.position(2000,52+10/M,50,36,0);
        assert clips.size()==2:clips;
        app.close();clips.clear();busy=false;
        path=folder("pendingSeries",new int[][]{{65,1,0,0},{100,64,0,0},{125,64,0,0}});
        app=new CameraApp(path.toFile(),this);app.loadDatabase();
        for(int i=0;i<13;i++){
            if(i%2==0)busy=false;
            app.position(1000+i*1000,52+i*10/M,50,36,0);
        }
        assert clips.size()==2 && clips.get(0).contains("cam-type-1.mp3") &&
            clips.get(1).contains("cam-type-65.mp3"):clips;
        app.close();clips.clear();busy=false;
        path=folder("turn",new int[][]{{40,64,0,0}});
        app=new CameraApp(path.toFile(),this);app.loadDatabase();
        assert app.position(1000,52,50,12,31).kind==64;
        assert app.position(2000,52+4/M,50,12,70)==null;
        assert busy && stops==0;
        app.close();
        Gps gps=new Gps();
        for(int i=0;i<=6;i++){
            int action=gps.sample(1000+i*1000,52+i*.84/M,50,Gps.THREE_D,12,1,true,3,true);
            assert (action==Gps.MOVE)==(i==6):gps.diagnostic();
        }
        System.out.println("PASS bump series, adjacent road, opposite direction, camera first, exit turn and slow GPS");
    }
    void exportedSeries()throws Exception{
        for(int start:new int[]{0,170,320,640}){
            Path home=folder("exported-"+start,new int[][]{
                {150,64,0,0,0,0,2,100,44555,33333,1},
                {277,64,0,0,0,0,2,100,44555,33333,3},
                {510,64,0,0,0,0,1,100,44555,0,0},
                {544,64,180,0,0,0,1,100,33333,0,1}});
            Files.move(home.resolve("tp-202612150100-20261215.tpr"),home.resolve("tp-202612150100-20261215-r5.tpr"));
            CameraApp app=new CameraApp(home.toFile(),this);app.loadDatabase();
            assert app.database().groupedBumps && app.database().fullExport;
            boolean reverse=start==640;
            for(int t=0;t<=64;t++){
                busy=false;
                app.position(t*1000L+1000,52+(start+(reverse?-10:10)*t)/M,50,36,reverse?180:0);
            }
            assert clips.size()==1 && clips.get(0).contains(start==320?"cam-type-64":"cam-type-65"):start+" "+clips;
            app.close();clips.clear();
        }
        Path path=folder("interleaved",new int[][]{
            {100,64,0,0,0,0,1,100,51,0,1},{180,64,0,0},{235,64,0,0,0,0,1,100,51,0,0}});
        Files.move(path.resolve("tp-202612150100-20261215.tpr"),path.resolve("tp-202612150100-20261215-r5.tpr"));
        CameraApp app=new CameraApp(path.toFile(),this);app.loadDatabase();
        for(int i=0;i<27;i++){busy=false;app.position(1000+i*1000L,52+i*10/M,50,36,0);}
        assert clips.size()==2 && clips.get(0).contains("cam-type-65") && clips.get(1).contains("cam-type-64"):clips;
        app.close();
        System.out.println("PASS precomputed series both directions, side entrance, interleaved object and lone tail");
    }
    void clusters()throws Exception{
        for(int i=0;i<6;i++){
            int[][] rows={
                {90,64,0,0}, {110,1,0,0,60}, {115,725,0,0,i==1?50:60}};
            if(i==2)rows=new int[][]{{90,64,0,0},{105,7,0,0}};
            if(i==3)rows=new int[][]{{60,64,0,0},{145,1,0,0,60}};
            if(i==4)rows=new int[][]{{65,1,0,0,60},{90,64,0,0},{105,7,0,0}};
            if(i==5)rows=new int[][]{{85,725,0,0,60},{120,1,0,0,60}};
            Path home=folder("cluster-"+i,rows);
            CameraApp app=new CameraApp(home.toFile(),this);app.loadDatabase();
            for(int t=0;t<3;t++){
                busy=false;app.position(1000+t*1000L,52+t*20/M,50,72,0);
            }
            assert clips.get(0).contains("cam-type-"+(i==2?7:i==3?64:1)+".mp3"):i+" "+clips;
            if(i==0)assert clips.size()==2 && clips.get(1).contains("cam-type-64"):clips;
            if(i==1)assert clips.size()==3 && clips.get(1).contains("na_50"):clips;
            if(i==4)assert clips.size()==3 && clips.get(1).contains("cam-type-7"):clips;
            if(i==5)assert clips.size()==2 && clips.get(1).contains("cam-type-725"):clips;
            app.close();clips.clear();busy=false;
        }
        Path path=folder("lower-sign",new int[][]{{100,725,0,0,40},{110,1,0,0,60}});
        CameraApp app=new CameraApp(path.toFile(),this);app.loadDatabase();
        var e=app.position(1000,52,50,72,0);
        assert e.kind==1 && e.limit==60 && !e.announce && clips.get(0).contains("cam-type-725.mp3 na_40.mp3"):clips;
        app.position(2000,52+20/M,50,72,0);
        assert stops==0 && clips.size()==1:clips;
        busy=false;app.position(3000,52+40/M,50,72,0);
        assert clips.size()==2 && clips.get(1).contains("na_60.mp3"):clips;
        app.close();
        System.out.println("PASS clusters, camera and crossing before bumps, duplicate limit, stricter sign and separate limits");
    }
    void limits()throws Exception{
        Path root=folder("limits",new int[][]{{40,7,0,0}});
        Path newest=root.resolve("tp-202612150100-20261215-r2.tpr");
        write(newest,new int[][]{{40,725,0,0,60}});
        CameraApp app=new CameraApp(root.toFile(),this);app.loadDatabase();
        assert app.position(1000,52,50,60,0)==null;
        var e=app.position(2000,52+10/M,50,80,0);
        assert e.kind==725 && e.announce && e.voiceLimit==60 && e.limit==0 && !e.over;
        assert clips.get(0).contains("cam-type-725.mp3 na_60.mp3"):clips;
        assert app.pageTitle().contains("60 км/ч");
        app.toggleGroup(2);
        app.select(4);
        Settings saved=Settings.load(root.resolve("settings.csv").toFile());
        assert saved.volume==70 && !saved.allows(725,140);
        assert saved.allows(18,18) && !saved.allows(18,19);
        assert saved.allows(7,40) && !saved.allows(7,39);
        assert saved.allows(721,30) && !saved.allows(721,29);
        assert app.position(3000,52+20/M,50,80,0)==null;
        app.close();
        write(newest,new int[][]{{60,729,0,0,70}});
        CameraDB signs=new CameraDB(newest.toFile());
        assert new Detector(signs).update(saved,1000,52,50,85,0)==null;
        app=new CameraApp(root.toFile(),this);
        app.toggleGroup(2); // Both legacy SD and current SL
        Settings above=app.settings();
        assert new Detector(signs).update(above,1000,52,50,70,0)==null;
        assert new Detector(signs).update(above,1000,52,50,85,180)==null;
        var warning=new Detector(signs).update(above,1000,52,50,85,0);
        assert warning.kind==725 && warning.voiceLimit==70 && warning.limit==0 && !warning.over;
        assert Speech.clips(above,warning).contains("cam-type-725.mp3 na_70.mp3");
        String old=PROFILE+",0,000000000000000003400000000X0000000V";
        assert new Settings(old).allows(725,80);
        assert new Settings(old.replace("X0000000V","00000000X")).allows(725,80);
        assert Settings.load(root.resolve("settings.csv").toFile()).groups==AlertLimits.ALL;
        assert new Detector(signs).update(above,1000,52,50,60,0)==null;
        Path drop=root.resolve("drop.tpr");
        write(drop,new int[][]{{60,725,0,0,70}});
        CameraDB drops=new CameraDB(drop.toFile());
        for(int voice=1;voice<=2;voice++){
            Settings config=new Settings(above.toString().replaceFirst("1,1,","1,"+voice+","));
            var other=new Detector(drops).update(config,1000,52,50,85,0);
            assert other.kind==725 && Speech.clips(config,other).equals(Speech.clips(config,warning));
        }
        drops.closeReads();
        app.close();signs.closeReads();
        Files.writeString(newest,"broken");
        Store store=new Store(root.toFile());store.publish(store.open(new CameraDB.Load()));
        Detector detector=new Detector(store.current());
        assert detector.update(saved,1000,52,50,39,0)==null;
        assert detector.update(saved,2000,52+10/M,50,40,0).kind==7;
        store.current().closeReads();
        for(int kind:new int[]{7,1}){
            Path path=root.resolve("strips.tpr");
            write(path,new int[][]{{75,721,0,0},{100,kind,0,0}});
            CameraDB db=new CameraDB(path.toFile());
            detector=new Detector(db);
            var first=detector.update(saved,1000,52,50,72,0);
            assert first.announce && first.kind==kind && first.pending==null;
            var second=detector.update(saved,2000,52+20/M,50,72,0);
            assert !second.announce && second.kind==kind && second.pending==null;
            db.closeReads();
        }
        System.out.println("PASS numeric limit ahead without speeding, saved groups, automatic thresholds and fallback");
    }
    void near()throws Exception{
        Path root=folder("near",new int[][]{{100,1,0,0},{140,64,0,1}});
        CameraApp app=new CameraApp(root.toFile(),this);app.loadDatabase();
        var first=app.position(1000,52,50,72,0);
        assert first.announce && first.kind==1 && first.next.kind==64;
        assert clips.size()==1 && clips.get(0).contains("cam-type-1.mp3"):clips;
        app.position(2000,52+20/M,50,72,0);assert clips.size()==1;
        busy=false;
        app.position(3000,52+40/M,50,72,0);
        assert clips.size()==2 && clips.get(1).contains("cam-type-64.mp3") && clips.get(1).contains("distance-100.mp3"):clips;
        for(int i=3;i<7;i++)app.position(1000+i*1000,52+i*20/M,50,72,0);
        assert clips.size()==2 && stops==0:clips;
        busy=false;app.position(8000,52+140/M,50,72,0);
        app.position(9000,52+160/M,50,72,0);
        assert clips.size()==2:clips;
        app.close();
        System.out.println("PASS different second target after speech, no repeat");
    }
    static void section(CameraDB db,int start,int offset,int voice)throws Exception{
        Settings s=new Settings(PROFILE.replaceFirst("1,1,","1,"+voice+","));
        String prefix=voice==2?"danil_rus/":"";
        int p=24;
        while(p<db.end() && db.word(p)!=start)p+=32;
        assert p<db.end();
        int q=db.sectionMarker(db.word(p+12));
        assert q>0;
        double y=db.word(p+4)*1e-6,x=db.word(p+8)*1e-6,mx=M*Math.cos(Math.toRadians(y));
        double dy=(db.word(q+4)*1e-6-y)*M,dx=(db.word(q+8)*1e-6-x)*mx;
        double length=Math.hypot(dx,dy),heading=(360+Math.toDegrees(Math.atan2(dx,dy)))%360;
        Detector d=new Detector(db);
        boolean entered=false,exited=false,saidStart=false,saidEnd=false;
        for(int m=-500;m<length+120;m+=20){
            Detector.Event e=d.update(s,(m+500)*50L,y+(m*dy-offset*dx)/length/M,
                x+(m*dx+offset*dy)/length/mx,72,heading);
            if(e==null)continue;
            if(e.averageLimit>0)entered=true;
            else if(entered)exited=true;
            String clips=Speech.clips(s,e);
            if(clips.length()>0){
                assert new Pcm(new File(Resident.HOME,"pcm-v6"),clips,65).duration>0;
                if(e.id==start)saidStart=clips.contains(prefix+(start==500158?"cam-type-41.mp3":"average_speed_section_start.mp3"));
                if(m>length/2 && clips.contains(prefix+(start==500158?"cam-type-42.mp3":"average_speed_section_finish.mp3")))saidEnd=true;
            }
        }
        assert entered && exited && saidStart && saidEnd:start+" "+offset+" "+voice+" "+entered+exited+saidStart+saidEnd;
    }
    static void files()throws Exception{
        File map=Resident.HOME.listFiles(f->f.getName().startsWith("tp-") && f.getName().endsWith(".tpr"))[0];
        CameraDB active=new CameraDB(map);
        String[] tags={"SC","RL","BL","DM","VD","PT","DP","BP","BG","GW","ST","RX",
            "WC","WS","PC","SS","MK","BX","LC","MC","PK","CP","OC","PX","CH","RH","RS","FD","RB","TG","TB","EN","EX","NO","OE","SD","SL"};
        int[] kinds={1,3,11,16,15,17,2,64,65,702,703,706,
            171,171,107,103,13,106,726,10,18,727,728,7,701,62,721,722,720,723,724,704,705,710,711,725,725};
        Map<Integer,Integer> found=new HashMap<>();
        assert active.fullExport && active.indexed;
        for(int p=CameraDB.HEADER;p<active.end();p+=CameraDB.STEP){
            int kind=active.kind(p);
            assert Kinds.group(kind)!=0 && active.small(p+20)>0:kind;
            found.put(active.small(p+16),kind);
            if(kind==3)assert active.small(p+29)==0x5231 && active.u(p+31)<64;
        }
        active.closeReads();
        for(int kind:new HashSet<Integer>(found.values())){
            assert !AlertLimits.label(kind).equals("Предупреждение"):kind;
            for(int voice=1;voice<=2;voice++){
                Settings settings=new Settings(PROFILE.replaceFirst("1,1,","1,"+voice+","));
                Detector.Event event=new Detector.Event();event.kind=kind;event.announce=true;
                if(kind==725)event.voiceLimit=10;
                String sound=Speech.clips(settings,event);
                assert sound.contains("cam-type-"+(kind==3?1:kind)+".mp3") && (kind!=725 || sound.contains("na_10.mp3"));
                assert new Pcm(new File(Resident.HOME,"pcm-v6"),sound,65).duration>0:kind;
            }
        }
        assert found.containsValue(710) && found.containsValue(728) && found.containsValue(732);

        for(int i=0;i<tags.length;i++){
            int tag=tags[i].charAt(0)<<8|tags[i].charAt(1);
            if(found.containsKey(tag))assert found.get(tag)==kinds[i]:tags[i];
            for(int voice=1;voice<=2;voice++){
                Settings settings=new Settings(PROFILE.replaceFirst("1,1,","1,"+voice+","));
                Detector.Event event=new Detector.Event();event.kind=kinds[i];event.announce=true;
                assert new Pcm(new File(Resident.HOME,"pcm-v6"),Speech.clips(settings,event),65).duration>0;
            }
        }
        try {
            new CameraDB(new File(Resident.HOME,"ru-20261213185700001.bin"));
            throw new AssertionError("Old data format accepted");
        } catch(IOException expected){assert "TPR1 header".equals(expected.getMessage());}
        System.out.println("PASS TPR1 alerts in both voices, old binary refused");
        // Test linked sections against a separate legacy fixture, never installed in the new packages.
        CameraDB seed=new CameraDB(new File("sections.tpr"));
        for(int voice=1;voice<=2;voice++){
            section(seed,500158,12,voice);
            section(seed,538284,0,voice);
        }
        System.out.println("PASS section entry and exit, 12 m lateral offset, both PCM voices and generic camera markers");
    }
    public static void main(String[] args)throws Exception{
        files();advance();new RoadTest().limits();new RoadTest().bump();new RoadTest().near();new RoadTest().series();
        new RoadTest().exportedSeries();new RoadTest().clusters();
    }
}
