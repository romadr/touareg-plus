package dozor;

import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import vwcn.*;
import de.vw.mib.genericevents.EventGeneric;

/** Protocol and channel-order regressions, with no customer route in the fixture. */
public final class GuidanceTest extends LiveTest {
    private static final Path state=Path.of("data/cluster_cp.state");
    private static final Path sample=Path.of("data/sample.wav");
    private volatile int pendingReply;

    public void send(EventGeneric event){
        if(event.event==4000002)pendingReply=event.reply;
        super.send(event);
    }
    private PhoneTurn publish(String payload,long mtime)throws Exception{
        Files.writeString(state,payload);
        Files.setLastModifiedTime(state,FileTime.fromMillis(mtime));
        CameraHud.phone(false,true);
        return CameraHud.voiceTurn();
    }
    private void overlap()throws Exception{
        // Keep VW silent until the entire phrase has been written.
        var stages=new java.util.concurrent.CopyOnWriteArrayList<String>();
        TripLog trace=new TripLog(){
            boolean enabled(){return true;}
            void audio(long at,String event){stages.add(event.split(" ")[0]);}
        };
        Announcement audio=new Announcement(new java.io.File(Resident.HOME,"pcm-v6"),trace);
        reply=-1;pendingReply=0;
        audio.play("cam-type-1.mp3 na_60.mp3",65,System.currentTimeMillis());
        until(()->stages.contains("stage=wave_stream"));
        assert pendingReply!=0 && !Files.exists(sample) && audio.playing();
        assert stages.indexOf("stage=request_nav")>=0 &&
            stages.indexOf("stage=request_nav")<stages.indexOf("stage=wave_stream"):stages;
        EventGeneric answer=newEvent(pendingReply);answer.result=0;target.gotEvent(answer);
        until(()->!audio.playing());
        assert target==null && Files.exists(sample) && stages.indexOf("stage=grant_nav")>stages.indexOf("stage=wave_stream");
        Files.delete(sample);
        reply=0;
        System.out.println("PASS WAV ready before asynchronous VW reply, no playback before grant");
    }
    private void bursts(Resident owner,Settings cfg,Detector.Event camera)throws Exception{
        Cadence.Rhythm rhythm=owner.rhythm();
        Announcement audio=owner.audio;
        int count=requests,closed=releases;
        for(int i=0;i<3;i++){
            if(i>0)Thread.sleep(1000);
            long now=System.currentTimeMillis();
            rhythm.observe(cfg,camera,62,now,-1);
            rhythm.tick(owner,now);
            until(()->!audio.playing());
            assert requests==count+1 && Files.isRegularFile(sample):i+" requests "+requests;
            assert (target!=null)==(i<2) && releases==closed+(i<2?0:1);
            Files.delete(sample);
            if(i==0){
                assert rhythm.tick(owner,now+400)>0;
                assert !audio.playing();
            }
        }
        // A new series must be interrupted without a fourth scheduled pulse.
        for(int reason=0;reason<7;reason++){
            audio.stop();rhythm.clear();
            long now=System.currentTimeMillis();
            camera.over=true;
            rhythm.observe(cfg,camera,62,now,-1);
            long token=rhythm.generation();
            rhythm.tick(owner,now);
            until(()->!audio.playing());
            assert Files.exists(sample) && target!=null && requests==count+2+reason;
            Files.delete(sample);
            int before=releases;
            if(reason==0){camera.over=false;rhythm.observe(cfg,camera,52,now+100,-1);}
            if(reason==1){camera.id++;rhythm.observe(cfg,camera,62,now+100,-1);}
            if(reason==2)call=true;
            if(reason==3){var revoke=newEvent(4000015);revoke.value=117;target.gotEvent(revoke);}
            if(reason==4)audio.stop();
            if(reason==5){rhythm.clear();audio.play("cam-type-1.mp3",65,System.currentTimeMillis());}
            // reason 6: no new GPS fix, release on the idle timeout.
            until(()->!audio.playing() && target==null);
            assert !observing && releases==before+(reason==3?0:reason==5?2:1):reason;
            if(reason<=1)assert !rhythm.valid(token,now+100,false);
            if(reason==5){assert Files.exists(sample);Files.delete(sample);count++;}
            else assert !Files.exists(sample);
            call=false;
        }
        rhythm.clear();
        System.out.println("PASS three pulses on one NAV grant, release on slowdown, target, call, revoke, stop, speech and expiry");
    }
    private void input()throws Exception{
        long now=System.currentTimeMillis();
        String data=ProjectionTest.sample(140,1)+"dist_to_maneuver_units:n:2\n";
        assert publish(data,now-1200).metres==140;
        // A key embedded in another key or in a road label is not a field.
        String decoys="old_dist_to_maneuver:n:1\nroad:s:dist_to_maneuver:n:2\ndist_to_maneuver_units:n:2\n";
        assert publish(data.replace("dist_to_maneuver:n:",decoys+"dist_to_maneuver:n:"),now).metres==140;
        assert publish(data.replace("140","18446744073709551756"),now)==null;
        assert publish(data.replace("140","140x"),now)==null;
        assert publish(data.replace("140","-140"),now)==null;
        assert publish(data.replace("140","120"),now-1200).metres==120;
        assert publish(data,System.currentTimeMillis()+5).metres==140;
        assert publish(data,now-6000)==null;
        String header="snapshot_seq:n:7\nroute_epoch:n:3\nhead_index:n:7\ndistance_known:n:1\n";
        String v2=data+header+"snapshot_end:n:7\n";
        assert publish(v2,now).epoch==3;
        assert publish(v2.replace("end:n:7","end:n:6"),now)==null && CameraHud.voiceStamp()<0;
        assert publish(v2.replace("head_index:n:7","head_index:n:8"),now)==null;
        assert publish(v2.replace("units:n:2","units:n:1"),now).metric==false;
        String km=v2.replace("units:n:2","units:n:0").replace("140","2500");
        PhoneTurn p=publish(km,now);
        assert p.metric && p.metres==2500;
        assert !publish(km.replace("2500","2"),now).metric;
        assert publish(v2.replace("distance_known:n:1","distance_known:n:0"),now)==null;
        assert publish(v2.replace("route_state:n:1","route_state:n:0"),now)==null && CameraHud.voiceStamp()==0;
        int starts=Bridge.started,ends=Bridge.ended;
        ProjectionTest.phone(v2);
        until(()->layout.length==2);
        String pending=v2.replace("head_index:n:7","head_index:n:8").replace("idx:n:7","idx:n:8")
            .replace("distance_known:n:1","distance_known:n:0\ndistance_pending:n:1");
        ProjectionTest.phone(pending);
        assert CameraHud.voiceTurn()==null && CameraHud.voiceStamp()==0 && Bridge.ended==ends;
        String missing=v2.replace("slot_count:n:1","slot_count:n:0").replace("current_slot:n:0","current_slot:n:-1")
            .replace("head_index:n:7","head_index:n:8").replace("140","380");
        ProjectionTest.phone(missing);
        until(()->layout.length==1 && distance==3800 && "По маршруту".equals(Bridge.street));
        assert CameraHud.voiceTurn()==null && Bridge.ended==ends;
        ProjectionTest.phone(v2.replace("head_index:n:7","head_index:n:8").replace("idx:n:7","idx:n:8"));
        until(()->layout.length==2 && distance==1400);
        assert Bridge.started==starts+1 && Bridge.ended==ends;
        CameraHud.clearLive();until(()->Bridge.ended==ends+1);
        System.out.println("PASS same mtime, clock skew, units, torn generations, missing head and late description in one HUD session");
    }
    private void audioChecks()throws Exception{
        Resident owner=new Resident(Resident.HOME,new TripLog());
        assert owner.open();
        Announcement a=owner.audio;
        Settings cfg=new Settings("1,1,0,1,0,1,65,0,0,0,255,1,0,0");
        NavSpeech planner=new NavSpeech();
        long t=System.currentTimeMillis();
        PhoneTurn turn=publish(ProjectionTest.sample(300,1)+"dist_to_maneuver_units:n:2\n",t);
        reply=-1;
        planner.update(a,turn,t,t,50,cfg);
        until(()->pendingReply!=0);
        planner.update(a,null,-1,System.currentTimeMillis(),50,cfg);
        EventGeneric answer=newEvent(pendingReply);answer.result=0;target.gotEvent(answer);
        Thread.sleep(60);
        assert !Files.exists(sample) && a.playing();
        t=System.currentTimeMillis();
        planner.update(a,turn,t,t,50,cfg);
        until(()->!a.playing());
        assert Files.exists(sample) && target==null;
        Files.delete(sample);
        planner.clear(a);reply=0;
        PhoneTurn urban=publish(ProjectionTest.sample(140,49)+"dist_to_maneuver_units:n:2\n",t);
        t=System.currentTimeMillis();
        planner.update(a,urban,t-2000,t-2000,18,cfg);
        assert !a.playing();
        planner.update(a,urban,t,t,18,cfg);
        until(()->!a.playing());
        assert Files.exists(sample);
        Files.delete(sample);
        planner.clear(a);
        t=System.currentTimeMillis();
        String early=ProjectionTest.sample(1400,28)+"dist_to_maneuver_units:n:0\n";
        PhoneTurn first=publish(early,t);
        planner.update(a,first,t-2000,t-2000,55,cfg);
        assert !a.playing();
        turn=publish(early.replace("1400","1360"),t);
        planner.update(a,turn,t,t,55,cfg);
        until(()->!a.playing());
        assert Files.exists(sample);
        Files.delete(sample);
        planner.update(a,turn,t,t+50,55,cfg);assert !a.playing();
        planner.clear(a);
        t=System.currentTimeMillis();
        PhoneTurn slow=publish(ProjectionTest.sample(810,28)+"dist_to_maneuver_units:n:2\n",t);
        planner.update(a,slow,t-2000,t-2000,26,cfg);
        assert !a.playing();
        slow=publish(ProjectionTest.sample(760,28)+"dist_to_maneuver_units:n:2\n",t);
        planner.update(a,slow,t,t,30,cfg);
        until(()->!a.playing());
        assert Files.exists(sample);
        Files.delete(sample);planner.clear(a);
        System.out.println("PASS no speech in read gap, same turn resumes pending channel, metric long exit once");
        Cadence.Rhythm rhythm=owner.rhythm();
        Detector.Event camera=new Detector.Event();
        camera.id=42;camera.kind=1;camera.distance=160;
        Settings approach=new Settings("1,1,0,1,0,0,65,1,0,0,255,1,0,0");
        t=System.currentTimeMillis();
        assert owner.sinceLastClip(t)<0;
        rhythm.observe(approach,camera,52,t,-1);
        assert rhythm.tick(owner,t)==1100 && !a.playing();
        Thread.sleep(1100);
        t=System.currentTimeMillis();
        rhythm.observe(approach,camera,52,t,-1);
        rhythm.tick(owner,t);
        until(()->!a.playing() && target==null);
        assert Files.exists(sample);
        Files.delete(sample);
        rhythm.clear();
        System.out.println("PASS double approach pulse restarts after speech without an overspeed signal");
        camera.over=true;
        t=System.currentTimeMillis();rhythm.observe(cfg,camera,62,t,-1);
        long token=rhythm.generation();
        assert rhythm.valid(token,t+1000,false) && !rhythm.valid(token,t+1250,false);
        assert !rhythm.valid(token,t+500,true);
        a.stop();
        bursts(owner,cfg,camera);
        // A distant camera can be re-evaluated after a short instruction.
        // The active direction must not be cancelled while there is time.
        a.stop();
        Path hang=Files.createFile(Path.of("data/hang"));
        t=System.currentTimeMillis();
        planner.update(a,urban,t,t,30,cfg);
        until(()->Files.exists(sample));
        // The full PCM takes 3196 ms. The camera arrives mid-sentence.
        Thread.sleep(450);
        long refresh=System.currentTimeMillis();
        planner.update(a,urban,refresh,refresh,30,cfg);
        Detector.Voice far=new Detector.Voice();
        far.camera=true;
        far.usefulUntil=t+18000;
        a.play("cam-type-1.mp3",65,System.currentTimeMillis(),far);
        assert far.deferred && far.retryAfter>t && a.playing() && !a.playingRadar();
        camera.voice=far;
        rhythm.observe(cfg,camera,62,refresh,-1);
        assert !rhythm.valid(rhythm.generation(),refresh,false);
        Files.delete(hang);
        planner.clear(a);
        until(()->target==null);
        Files.delete(sample);
        // Tighten the prediction while VW is arbitrating the channel.
        // The limit no longer fits, but there is time for one signal.
        reply=-1;pendingReply=0;
        Detector.Voice late=new Detector.Voice();
        late.completed=false;late.shortSignal="alert.mp3";
        late.usefulUntil=System.currentTimeMillis()+8000;
        a.play("cam-type-1.mp3 na_60.mp3",65,System.currentTimeMillis(),late);
        until(()->pendingReply!=0);
        late.usefulUntil=System.currentTimeMillis()+1100;
        answer=newEvent(pendingReply);answer.result=0;target.gotEvent(answer);
        until(()->!a.playing());
        assert target==null && late.completed && late.signalOnly;
        assert Files.size(sample)==44+Files.size(Resident.HOME.toPath().resolve("pcm-v6/alert.pcm"));
        Files.delete(sample);reply=0;
        System.out.println("PASS slow NAV grant substitutes the signal when essential speech cannot finish");
        Files.delete(state);CameraHud.clearLive();
        System.out.println("PASS a distant camera lets the short instruction finish, pending a fresh fix");
        overlap();
    }
    public static void main(String[] args)throws Exception{
        GuidanceTest test=new GuidanceTest();
        test.setup();test.input();test.audioChecks();
    }
}
