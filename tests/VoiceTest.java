package dozor;

import java.io.File;
import java.nio.file.*;
import java.util.zip.CRC32;

/** Check settings migration, the real preview and the queues used on the road. */
public class VoiceTest extends RoadTest {
    final File bank=new File(Resident.HOME,"pcm-v6");
    void playable(String clips,String expected)throws Exception{
        assert clips.equals(expected):clips+" instead of "+expected;
        assert new Pcm(bank,clips,65).duration>0;
    }
    void run()throws Exception {
        Path directory=Files.createDirectory(Path.of("audio-settings"));
        File seed=directory.resolve("settings.csv").toFile();
        Settings defaults=Settings.load(seed);
        assert defaults.voice==1 && defaults.beeper && !defaults.approach;
        assert CameraApp.voiceLabel(1).equals("Светлана") && CameraApp.voiceLabel(2).equals("Дмитрий");
        String legacy="7:0,2,300,1,5,1,65,1,1,1,245,1,0";
        CRC32 crc=new CRC32();crc.update(legacy.getBytes("US-ASCII"));
        Files.writeString(directory.resolve("settings.csv.a"),legacy+":"+crc.getValue());
        CameraApp app=new CameraApp(directory.toFile(),this);
        assert app.settings().voice==2 && !app.settings().accent && app.settings().hud;
        assert app.settings().groups==AlertLimits.ALL && app.settings().margin==5 && app.settings().approach;
        for(int retired=8;retired<=13;retired++)app.select(retired);
        assert app.settings().voice==2 && !app.settings().enabled && !app.settings().accent;
        app.select(CameraApp.TOGGLE_THEME);
        app.select(CameraApp.TOGGLE_HUD);
        app.select(4);
        app.close();
        app=new CameraApp(directory.toFile(),this);
        assert app.settings().accent && !app.settings().hud && app.settings().voice==2 && app.settings().volume==70;
        for(int mode=0;mode<2;mode++){
            boolean accent=mode==0;
            String tone=accent?"accent-":"";
            for(int voice=1;voice<=3;voice++){
                for(int i=0;i<4 && app.settings().voice!=voice;i++)app.select(1);
                Settings saved=Settings.load(seed);
                assert saved.legacyMusic==1 && saved.voice==voice && saved.accent==accent && !saved.hud && !saved.enabled;
                String dir=voice==2?"danil_rus/":"";
                String phrase=dir+"cam-type-1.mp3 "+dir+"na_60.mp3 "+dir+"distance-300.mp3";
                String expected=tone+"alert.mp3"+(voice==3?"":" "+phrase);
                clips.clear();app.select(7);
                assert clips.size()==1;
                playable(clips.get(0),expected);
                app.select(0);
                Settings s=app.settings();
                Detector.Event e=new Detector.Event();
                e.kind=1;e.limit=60;e.distance=300;e.announce=true;
                playable(Speech.clips(s,e),expected);
                if(voice!=3){
                    e.grouped=true;
                    playable(Speech.clips(s,e),phrase);
                    String camera=dir+"cam-type-1-brief.mp3";
                    playable(Speech.clips(s,e,true),camera+" "+dir+"na_60.mp3");
                    e.grouped=false;
                    playable(Speech.clips(s,e,true),camera+" "+dir+"na_60.mp3");
                    Pcm.Layout full=new Pcm.Layout(bank,phrase);
                    Pcm.Layout quick=new Pcm.Layout(bank,Speech.clips(s,e,true));
                    assert quick.sizes[0]<full.sizes[0] && quick.duration<full.duration;
                    assert quick.duration>750 && quick.duration<=2000:quick.duration;
                    e.kind=5;
                    playable(Speech.clips(s,e,true),dir+"cam-type-5.mp3 "+dir+"na_60.mp3");
                    e.kind=3;e.controls=3;e.limit=0;
                    playable(Speech.clips(s,e),tone+"alert.mp3 "+dir+"cam-type-803.mp3 "+dir+"distance-300.mp3");
                    playable(Speech.clips(s,e,true),dir+"cam-type-803-brief.mp3");
                    e.controls=2;
                    playable(Speech.clips(s,e,true),dir+"cam-type-13.mp3");
                    e.controls=4;
                    playable(Speech.clips(s,e,true),dir+"cam-type-726.mp3");
                    e.controls=7;e.limit=60;
                    playable(Speech.clips(s,e,true),dir+"cam-type-807-brief.mp3 "+dir+"ogr_60.mp3");
                    e.controls=0;
                    playable(Speech.clips(s,e,true),camera+" "+dir+"na_60.mp3");
                    GpsVoice gps=new GpsVoice();
                    gps.update(1,Gps.THREE_D,true,s);
                    playable(gps.update(11000,0,false,s),dir+"gps_lost.mp3");
                    playable(gps.update(22000,Gps.THREE_D,true,s),dir+"gps_found.mp3");
                }
                e.announce=false;e.beep=true;
                playable(Speech.clips(s,e),tone+"beep.mp3");
                e.doubleBeep=true;
                playable(Speech.clips(s,e),tone+"double_beep.mp3");
                app.select(0);
            }
            app.select(1);clips.clear();app.select(7);
            assert clips.isEmpty() && app.settings().accent==accent;
            app.select(CameraApp.TOGGLE_THEME);
        }
        app.close();
        // A profile that predates the HUD choice must not lose its tone flag.
        Path other=Files.createDirectory(Path.of("hud-default"));
        Files.writeString(other.resolve("settings.csv"),PROFILE+",1");
        app=new CameraApp(other.toFile(),this);
        assert app.settings().hud && !app.settings().accent && app.settings().scheme==1;
        app.close();
        for(String invalid:new String[]{",3",",-1",",1,0",",01"}){
            try{new Settings(PROFILE+invalid);throw new AssertionError(invalid);}
            catch(IllegalArgumentException ok){}
        }
        System.out.println("PASS both voices x both sound schemes, tones only, silent, GPS, overspeed, approach, preview, CRC profile and restart");
    }
    public static void main(String[] args)throws Exception{new VoiceTest().run();}
}
