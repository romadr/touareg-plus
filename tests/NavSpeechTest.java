package dozor;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import vwcn.*;
import org.dsi.ifc.carvehiclestates.*;
import org.dsi.ifc.global.*;

/** Use the packaged PCM reader, audio worker, VW channel and mock wave device. */
public final class NavSpeechTest extends LiveTest {
    final Path sample=Path.of("data/sample.wav"), state=Path.of("data/cluster_cp.state");
    final Resident service=new Resident(Resident.HOME,new TripLog());
    final NavSpeech planner=new NavSpeech();
    final File bank=new File(Resident.HOME,"nav-v3.tpv");
    Settings cfg=new Settings("0,1,0,1,0,1,65,1,0,0,255,1,0,0");
    static long now(){return System.currentTimeMillis();}
    void checkBank()throws Exception{
        File out=new File("data/test-prompt.wav");
        for(int v=1;v<=2;v++){
            for(int k=1;k<=119;k++){
                if(k>=75 && k<=80 || k==100 || k==101 || k==111)continue;
                Pcm.Layout prompt=new Pcm.Layout(bank,v,new int[]{k});
                WaveWriter.write(prompt,65,out);
                assert out.length()==44+prompt.total && prompt.duration>100 && prompt.duration<=10000;
            }
            for(int d=60;d<=74;d++)for(int t=1;t<=53;t++){
                Pcm.Layout pair=new Pcm.Layout(bank,v,new int[]{d,t});
                int gap=v==1?0:95*Pcm.PER_MS;
                assert pair.total==pair.sizes[0]+pair.sizes[1]+gap;
                assert pair.lastMs==(pair.sizes[0]+gap)/Pcm.PER_MS;
            }
            assert new Pcm.Layout(bank,v,new int[]{1,56,2}).gapBytes==95*Pcm.PER_MS;
            assert new Pcm.Layout(bank,v,new int[]{57,106}).gapBytes==95*Pcm.PER_MS;
            for(int km=3;km<=100;km++)new Pcm.Layout(bank,v,NavSpeech.longLeg(km*1000,true));
        }
        Pcm.Layout joined=new Pcm.Layout(bank,1,new int[]{65,1});
        WaveWriter.write(joined,100,out);
        byte[] phrase=Files.readAllBytes(out.toPath());
        assert phrase.length==44+joined.sizes[0]+joined.sizes[1];
        try(RandomAccessFile input=new RandomAccessFile(bank,"r")){
            for(int i=0;i<2;i++){
                input.seek(joined.offsets[i]);
                byte[] part=new byte[joined.sizes[i]];input.readFully(part);
                int pos=44+(i==0?0:joined.sizes[0]);
                assert Arrays.equals(phrase,pos,pos+part.length,part,0,part.length);
            }
        }
        Files.delete(out.toPath());
        System.out.println("PASS all 15 distances x 53 actions x 2 voices, gapless Svetlana playback and unchanged other gaps");
        assert !NavSpeech.enabled(cfg,false) && NavSpeech.enabled(cfg,true);
        for(int voice:new int[]{0,3})assert !NavSpeech.enabled(new Settings("0,"+voice+",0,1,0,1,65,1,0,0,255,1,0,0"),true);
        assert !NavSpeech.enabled(new Settings("0,2,0,1,0,1,0,1,0,0,255,1,0,0"),true);
        System.out.println("PASS both TPV1 indexes and CRCs, 53 types, 3-100 km, silent modes");
    }
    PhoneTurn read(int d,int type,String extra)throws Exception{
        String data=ProjectionTest.sample(d,type).replace("slot_count:n:1","slot_count:n:2");
        Files.writeString(state,data+"dist_to_maneuver_units:n:2\n"+extra);
        CameraHud.phone(false,true);
        PhoneTurn turn=CameraHud.voiceTurn();
        assert turn!=null && turn.metres==d && turn.type==type && turn.metric && Bridge.started==0;
        return turn;
    }
    void tick(PhoneTurn turn,double speed){
        long t=now();planner.update(service.audio,turn,t,t,speed,cfg);
    }
    void sound(int... ids)throws Exception{
        until(()->!service.audio.playing());
        assert target==null && Files.isRegularFile(sample):service.audio.status();
        File expected=new File("data/expected.wav");
        WaveWriter.write(new Pcm.Layout(bank,cfg.voice,ids),cfg.volume,expected);
        assert Arrays.equals(Files.readAllBytes(sample),Files.readAllBytes(expected.toPath())):Arrays.toString(ids);
        Files.delete(sample);
    }
    void silent(){assert !service.audio.playing() && !Files.exists(sample);}
    void radarBudget()throws Exception{
        File pcm=new File(Resident.HOME,"pcm-v6");
        String full="alert.mp3 cam-type-1.mp3 na_60.mp3 distance-500.mp3";
        for(int budget:new int[]{2400,1050}){
            Detector.Voice v=new Detector.Voice();
            v.camera=true;v.completed=false;v.shortSignal="alert.mp3";
            v.shortPhrase="cam-type-1-brief.mp3 na_60.mp3";
            v.usefulUntil=now()+budget;
            service.audio.play(full,65,now(),v);
            until(()->!service.audio.playing());
            assert v.completed && v.signalOnly==(budget==1050):service.audio.status();
            String expected=budget==1050?v.shortSignal:v.shortPhrase;
            assert Files.size(sample)==44+new Pcm.Layout(pcm,expected).total;
            Files.delete(sample);
        }
        Path hang=Files.createFile(Path.of("data/hang"));
        NavSpeech.Cue turn=new NavSpeech.Cue(NavSpeech.MAIN,1,new int[]{65,1},cfg,now(),now()+10000);
        assert service.audio.navigate(turn);
        until(()->turn.started && Files.exists(sample));
        Detector.Voice later=new Detector.Voice();
        later.completed=false;later.camera=true;later.speechMs=1900;
        later.usefulUntil=turn.infoAt+5200;
        service.audio.play(full,65,now(),later);
        assert later.deferred && later.retryAfter>turn.infoAt && !turn.done;
        service.audio.cancelNavigation();
        until(()->target==null);
        Files.delete(sample);
        service.audio.play(full,65,now());
        until(()->Files.exists(sample));
        call=true;
        until(()->!service.audio.playing());
        assert !service.audio.accepts(now()) && service.audio.accepts(now()+1600);
        call=false;
        Files.delete(hang);Files.delete(sample);
        System.out.println("PASS compact camera phrase, late signal, deferral during turn and short post-call recovery");
    }
    void speedOnly()throws Exception{
        Settings saved=service.app.settings();
        service.app.change(cfg);
        assert service.app.radarSession()==null;
        var speech=Resident.class.getDeclaredMethod("speech",long.class);
        speech.setAccessible(true);
        read(300,1,"");
        speech.invoke(service,now());
        assert vehicle!=null && nav==null;
        var high=new DynamicVehicleInfoHighFrequent();
        high.speed=new CarBCSpeed();high.speed.state=1;high.speed.unit=0;high.speed.value=50;
        vehicle.updateDynamicVehicleInfoHighFrequent(high,1);
        var mid=new DynamicVehicleInfoMidFrequent();mid.selector=2;
        vehicle.updateDynamicVehicleInfoMidFrequent(mid,1);
        speech.invoke(service,now());silent();
        mid.selector=4;vehicle.updateDynamicVehicleInfoMidFrequent(mid,1);
        speech.invoke(service,now());sound(65,1);
        CameraHud.phone(false,false);speech.invoke(service,now());
        assert vehicle==null && nav==null && service.app.radarSession()==null && Bridge.started==0;
        service.app.change(saved);
        System.out.println("PASS voice only, radar and HUD off, no position service, reverse mute, release on stop");
    }
    void scenarios()throws Exception{
        setup();assert service.open();
        assert !service.app.speakTurns();
        service.app.select(CameraApp.TOGGLE_SPEECH);
        assert service.app.speakTurns();
        Resident second=new Resident(Resident.HOME,new TripLog());
        assert second.open() && second.app.speakTurns();
        speedOnly();
        service.app.select(CameraApp.TOGGLE_SPEECH);
        assert !service.app.speakTurns();
        checkBank();
        PhoneTurn left=read(300,1,"");
        tick(left,0);silent();
        tick(left,50);sound(65,1);
        tick(left,50);silent();
        planner.update(service.audio,null,-1,now(),50,cfg);
        tick(left,50);silent();
        tick(read(75,1,""),50);sound(1);
        tick(read(70,1,""),50);silent();
        tick(read(25,2,""),50);silent();
        tick(read(300,3,""),50);silent();
        tick(read(70,3,""),50);silent();
        tick(read(80,3,"lane_active:b:true\nlane_count:n:2\nlane_0_pos:n:1\nlane_0_status:n:1\nlane_0_dir:n:0\nlane_1_pos:n:2\nlane_1_status:n:0\nlane_1_dir:n:90\n"),50);sound(3);
        tick(read(1100,23,""),100);sound(72,23);
        tick(read(600,23,""),100);sound(68,23);
        tick(read(150,23,""),100);sound(23);
        String two="slot_1_iap_idx:n:8\nslot_1_type:n:2\nslot_1_junction_type:n:0\n";
        tick(read(80,1,two+"slot_0_distance:n:80\nslot_1_distance:n:0\n"),50);sound(1);
        planner.clear(service.audio);
        tick(read(110,1,two+"slot_0_distance:n:110\nslot_1_distance:n:170\n"),50);silent();
        tick(read(80,1,two+"slot_0_distance:n:80\nslot_1_distance:n:140\n"),50);sound(1,56,2);
        cfg=new Settings("0,2,0,1,0,1,65,1,0,0,255,1,0,0");
        PhoneTurn road=read(60000,3,"");
        planner.update(service.audio,road,now()-1600,now()-1600,95,cfg);
        tick(road,95);sound(57,106);
        tick(read(59900,3,""),95);silent();
        tick(read(50,2,""),60);sound(55);
        // Revoke a command while the channel is still pending.
        reply=-1;
        tick(read(80,1,""),50);until(()->target!=null);
        planner.clear(service.audio);until(()->target==null);silent();
        reply=0;call=true;
        int count=requests;
        tick(read(80,2,""),50);until(()->!service.audio.playing());silent();assert count==requests;
        call=false;planner.clear(service.audio);
        Path hang=Files.createFile(Path.of("data/hang"));
        tick(read(80,1,""),50);until(()->Files.exists(sample));
        Files.delete(hang);Files.delete(sample);
        service.audio.play("cam-type-1.mp3",65,now(),new Detector.Voice());
        until(()->!service.audio.playing());
        assert Files.size(sample)==44+new File(Resident.HOME,"pcm-v6/cam-type-1.pcm").length();
        assert target==null && failure==null;
        Files.delete(sample);Files.delete(state);CameraHud.phone(false);
        radarBudget();
        System.out.println("PASS live prompt timing, 60 km once, lane choice, paired and unknown gaps, settings, calls, cancellation and radar priority");
    }
    public static void main(String[] args)throws Exception{new NavSpeechTest().scenarios();}
}
