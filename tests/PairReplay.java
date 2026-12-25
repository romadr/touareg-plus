package dozor;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/** One-second fixes with actual PCM lengths. No sound, network or car APIs.
 * Keep speech requests, simulated completions and cancellations distinct. */
public final class PairReplay extends RoadTest implements Cadence.VoicePlayer {
    final File pcm;
    long now,until,last;
    int complete,cut,clear;
    Detector.Voice current;
    PairReplay(File dir){pcm=dir;}
    public boolean accepts(long now){return true;}
    public boolean playing(){return now<until;}
    public long sinceLastClip(long t){return last<=0?-1:t-last;}
    void tick(long t){
        now=t;
        if(!playing() && current!=null){current.completed=true;current=null;complete++;}
    }
    public void playVoice(String names,int volume,long t,Detector.Voice result){
        assert current==null:names;
        clips.add(names);current=result;
        play(names,volume,t);
    }
    public void play(String names,int volume,long t){
        if(names.contains("cam_stop_voice"))clear++;
        try{
            Pcm.Layout layout=new Pcm.Layout(pcm,names);
            last=t+layout.lastMs;
            until=t+layout.duration;
        }catch(IOException ex){throw new AssertionError(ex);}
    }
    public void stop(){if(current!=null)cut++;current=null;until=last=0;}
    void drive(String name,int v,int speed,int gap,int offset)throws Exception{
        Path dir=folder(name,new int[][]{{450,1,0,0,60},{450+gap,1,0,0,40}});
        Files.writeString(dir.resolve("settings.csv"),"1,"+v+",0,1,0,1,65,1,0,0,255,1,1");
        CameraApp app=new CameraApp(dir.toFile(),this);app.loadDatabase();
        for(int i=0;offset+i*speed/3.6<650+gap;i++){
            tick(1000L*(i+1));
            app.position(now,52+(offset+i*speed/3.6)/M,50,speed,0);
        }
        tick(now+10000);app.close();
        assert clips.size()<=2 && clear<=1 && complete+cut==clips.size():name+" "+clips;
    }
    public static void main(String[] args)throws Exception{
        for(int speed:new int[]{36,54,72,90,110,130}){
            int cases=0,requested=0,finished=0,cancelled=0,clear=0;
            for(int v=1;v<=2;v++)for(int gap:new int[]{20,40,80,120,180,300})for(int offset:new int[]{0,5,10}){
                PairReplay p=new PairReplay(new File(args[0]));
                p.drive("drive-"+speed+"-"+v+"-"+gap+"-"+offset,v,speed,gap,offset);
                cases++;
                if(p.clips.size()==2)requested++;
                if(p.complete==2)finished++;
                if(p.cut>0)cancelled++;
                clear+=p.clear;
            }
            if(Boolean.getBoolean("requirePairs"))
                assert requested==cases && finished==cases && cancelled==0 && clear==cases:speed+" "+finished;
            System.out.printf("speed=%d cases=%d both_requested=%d both_completed=%d cut=%d clear=%d%n",speed,cases,requested,finished,cancelled,clear);
        }
    }
}
