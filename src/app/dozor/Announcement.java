package dozor;

import java.io.*;

/** One worker, one pending request. Only our PCM amplitude changes. VW arbitrates CL 117. */
final class Announcement implements Runnable {
    private final File pcm;
    private final TripLog log;
    private boolean working,active;
    private String pending;
    private Detector.Voice pendingVoice;
    private NavSpeech.Cue navigation;
    private NavAudio awaiting;
    private final File bank;
    private int level,generation;
    private long queuedAt,pulseToken;
    private Cadence.Rhythm pulseClock;
    synchronized void tone(String clips,int volume,long now,Cadence.Rhythm series){
        if(playing() || !accepts(now) || volume<=0)return;
        play(clips,volume,now,null);
        pulseClock=series;pulseToken=series.generation();
    }
    private int requestId;
    private static boolean pulse(String clips){return clips!=null && clips.endsWith("beep.mp3");}
    // A single replaceable pulse. Only the worker can retain a VW grant.
    private long lastPulse=-1;
    private String lastTone;
    private File toneFile;
    private int toneVolume;
    private long toneSize;
    private void discardTone(){
        try{if(toneFile!=null && !toneFile.delete())record("cleanup_failed");}
        catch(SecurityException denied){record("cleanup_failed");}
        toneFile=null;
    }
    private long last=-1, blockedUntil;
    private volatile long setupMs=450;
    private int playbackFailures;
    private volatile String status="";
    Announcement(File clips,TripLog trace){pcm=clips;log=trace;bank=new File(clips.getParentFile(),"nav-v3.tpv");}
    private void record(String s){if(log.enabled())log.audio(System.currentTimeMillis(),"stage="+s);}
    String status(){return status;}
    synchronized boolean accepts(long now){return now>=blockedUntil || blockedUntil-now>6000;}
    synchronized boolean playing(){return active || pending!=null;}
    synchronized boolean playingRadar(){return navigation==null && playing();}
    synchronized void cancelNavigation(){if(navigation!=null)stop();}
    synchronized void stopRadar(){if(navigation==null)stop();}
    synchronized boolean navigate(NavSpeech.Cue cue){
        if(playing() || !accepts(cue.requested))return false;
        queuedAt=cue.requested;navigation=cue;level=cue.volume;pending="nav";pendingVoice=null;
        record("turn_request type="+cue.type+" step="+cue.stage+" voice="+cue.voice);
        startWorker();
        return navigation==cue;
    }
    synchronized long since(long now){return last<0 || pending!=null?-1:now-last;}
    synchronized void stop(){
        if(awaiting!=null)awaiting.cancelWait();
        if(navigation!=null){
            navigation.delivered=navigation.confirmed(System.currentTimeMillis());
            navigation.done=true;navigation=null;
        }
        generation++;lastPulse=-1;pending=null;pendingVoice=null;active=false;last=-1;status="";blockedUntil=0;
        notifyAll();
    }
    void play(String clips,int volume,long now){play(clips,volume,now,null);}
    synchronized void play(String clips,int volume,long now,Detector.Voice voice){
        if(volume<=0 || !accepts(now)){
            if(voice!=null)voice.retryAfter=Math.max(now+500,blockedUntil);
            return;
        }
        if(navigation!=null){
            // Allow one new position and the observed channel setup delay
            // after the actual end of the instruction, then reassess.
            if(voice!=null && voice.camera && voice.usefulUntil!=Long.MAX_VALUE && navigation.started &&
                    navigation.infoAt>=now &&
                    voice.usefulUntil-navigation.infoAt>1250+setupMs+(voice.signalOnly?350:voice.speechMs)){
                voice.deferred=true;
                voice.retryAfter=Math.max(now+500,navigation.infoAt+100);
                record("camera_deferred reason=turn");
                return;
            }
            if(voice==null && (clips.endsWith("beep.mp3") || clips.endsWith("cam_stop_voice.mp3")))return;
            stop();
        }
        if(pending!=null && !pulse(pending)){
            if(voice!=null)voice.retryAfter=now+500;
            return;
        }
        pulseClock=null;queuedAt=now;pending=clips;pendingVoice=voice;level=volume;
        record("request volume="+volume+" clips="+clips.replace(' ',','));
        startWorker();
    }
    private void startWorker(){
        if(working){notifyAll();return;}
        working=true;
        try {
            Thread t=new Thread(this,"Dozor wave");
            t.setDaemon(true); t.start();
        } catch(Throwable failed){working=false;stop();status="Нет потока звука";record("thread_error");}
    }
    private static String executable() throws IOException {
        if(new File("/usr/bin/wave").isFile())return "/usr/bin/wave";
        if(new File("/mnt/app/armle/usr/bin/wave").isFile())return "/mnt/app/armle/usr/bin/wave";
        throw new FileNotFoundException();
    }
    // Only report known wave diagnostics, never arbitrary process output.
    private void drain(InputStream in,byte[] buffer) throws IOException {
        int n=in.available();
        if(n<=0)return;
        n=in.read(buffer,0,Math.min(n,buffer.length));
        if(n<=0 || !log.enabled())return;
        String info=new String(buffer,0,n,"US-ASCII");
        if(info.indexOf("open_name")>=0)record("wave_error=open_name");
        else if(info.indexOf("Busy")>=0 || info.indexOf("busy")>=0)record("wave_error=busy");
        else if(info.indexOf("snd_pcm_plugin")>=0)record("wave_error=format");
        else if(info.indexOf("Using device ANN_M")>=0)record("wave_device=ANN_M");
    }
    private synchronized boolean current(int token){return generation==token;}
    // Idle time is interruptible. Speech and a different camera always get
    // a fresh lease. Never call into VW with the player monitor held.
    private boolean waitForPulse(NavAudio nav,int token,Cadence.Rhythm series,long seq,boolean pair,long started){
        series.warm(seq);
        try{
            while(nav.granted()){
                long now=System.currentTimeMillis();
                if(!LiveFeed.fresh(now,started,1100) || !series.dense(seq,now,pair) || NavAudio.busy()!=null)break;
                synchronized(this){
                    if(generation!=token)break;
                    if(pending!=null)return pulseClock==series && pulseToken==seq;
                    wait(50);
                }
            }
        }catch(Throwable unavailable){/* Release even when a VW service disappears. */}
        finally{series.warm(-1);}
        return false;
    }
    public void run(){
        NavAudio retained=null,release=null;
        Cadence.Rhythm owner=null;
        long ownerSeq=0;
        int ownerToken=0,burst=0;
        while(true){
            if(release!=null){release.close();release=null;}
            int token,volume,serial;
            long requested,priorPulse,seriesToken;
            Cadence.Rhythm series;
            String clips;
            Detector.Voice voice;
            NavSpeech.Cue cue;
            synchronized(this){
                // A stop or replacement may win the race after waitForPulse.
                if(retained!=null && (generation!=ownerToken || pending==null || pulseClock!=owner || pulseToken!=ownerSeq)){
                    release=retained;retained=null;continue;
                }
                if(pending==null && toneFile!=null){
                    // Retain one prepared tone for a series, without holding VW
                    // audio focus. The sole worker owns this file.
                    try{wait(1800);}catch(InterruptedException ignored){}
                }
                if(pending==null){working=false;discardTone();return;}
                requested=queuedAt;serial=++requestId;priorPulse=lastPulse;
                series=pulseClock;seriesToken=pulseToken;pulseClock=null;
                clips=pending;pending=null;token=generation;volume=level;
                voice=pendingVoice;pendingVoice=null;
                cue=navigation;
                active=true;last=-1;status="Подготовка…";
            }
            boolean tone=pulse(clips);
            boolean pair=tone && clips.endsWith("double_beep.mp3");
            String stage="player";
            File file=null;
            Process child=null;
            NavAudio nav=retained;
            retained=null;
            boolean playerError=false,finishedPulse=false;
            try {
                String command=executable();
                stage="pcm";
                Pcm.Layout sound=cue==null?new Pcm.Layout(pcm,clips):new Pcm.Layout(bank,cue.voice,cue.parts);
                if(cue!=null){
                    long now=System.currentTimeMillis();
                    if(!cue.live(now))continue;
                    if(now+sound.duration+450>cue.finishBy){
                        int[] shorter=cue.shorter();
                        if(shorter==null)continue;
                        sound=new Pcm.Layout(bank,cue.voice,shorter);
                        if(now+sound.duration+450>cue.finishBy)continue;
                    }
                }
                if(CameraDB.available()<512*1024+2*WaveWriter.BLOCK)throw new IOException();
                if(!current(token))continue;
                if(voice!=null && voice.expired(System.currentTimeMillis())){
                    status="";record("expired_before_nav");continue;
                }
                stage="Служба VW";
                String busy=NavAudio.busy();
                if(busy!=null){stage=busy;throw new IOException();}
                if(tone && (series!=null?!series.valid(seriesToken,System.currentTimeMillis(),pair):
                        System.currentTimeMillis()-requested>900)){record("pulse_expired");continue;}
                boolean warm=nav!=null;
                if(!warm){nav=new NavAudio();burst=0;}
                stage="Запрос NAV";
                synchronized(this){if(!current(token))continue;awaiting=nav;}
                if(!warm){
                    record("request_nav cl=117");
                    nav.request();
                }else record("reuse_nav cl=117");
                // VW answers asynchronously. Use that time to stream the WAV.
                stage="temp";
                long start=System.currentTimeMillis();
                boolean reuse=tone && toneFile!=null && clips.equals(lastTone) && toneVolume==volume &&
                    toneSize==44+sound.total && toneFile.length()==toneSize;
                if(reuse)file=toneFile;
                else{
                    discardTone();
                    file=File.createTempFile("dozor-", ".wav",new File("/tmp/"));
                    WaveWriter.write(sound,volume,file,nav);
                    if(tone){
                        toneFile=file;lastTone=clips;toneVolume=volume;toneSize=44+sound.total;
                    }
                }
                if(log.enabled())record("wave_stream bytes="+sound.total+" block="+WaveWriter.BLOCK+
                    " writeMs="+(System.currentTimeMillis()-start)+" cached="+reuse+" request="+serial+
                    " queuedAt="+requested);
                if(!current(token))continue;
                if(voice!=null && voice.expired(System.currentTimeMillis())){
                    status="";record("expired_during_write");continue;
                }
                stage="Запрос NAV";
                if(!warm)nav.awaitGrant();
                if(!current(token))continue;
                if(!warm)record("grant_nav cl=117 result="+nav.outcome()+" waitMs="+nav.waitMs());
                // Wait briefly for a fresh confirmation of the same turn. A
                // real stop, changing index or released channel always wins.
                for(int i=0;cue!=null && cue.waitingForTurn && i<20 && current(token)
                        && nav.granted() && cue.live(System.currentTimeMillis());i++)Thread.sleep(15);
                if(tone && priorPulse>=0){
                    // Do not bunch together a delayed beep and its successor.
                    long left=priorPulse+800-System.currentTimeMillis();
                    if(left>0 && left<=170 && nav.granted() && current(token))Thread.sleep(left);
                }
                if(!current(token))continue;
                if(!nav.granted()){stage="NAV "+nav.outcome();throw new IOException();}
                busy=NavAudio.busy();
                if(busy!=null){stage=busy;throw new IOException();}
                if(!current(token))continue;
                if(!nav.granted()){stage="Канал занят";throw new IOException();}
                // A slow channel grant must not start a stale phrase.
                long ready=System.currentTimeMillis();
                if(!warm)setupMs=Math.max(300,Math.min(1700,ready-requested));
                if(tone && ((series!=null?!series.valid(seriesToken,ready,pair):ready-requested>950) ||
                        priorPulse>=0 && ready-priorPulse<750)){
                    record("pulse_expired");continue;
                }
                if(voice!=null){
                    if(voice.expired(ready)){
                        status="";record("passed");continue;
                    }
                    // A late grant may still fit the object and speed if we
                    // omit the preamble and distance. Never lose the limit
                    // merely because the full recording would be cut short.
                    if(voice.shortSignal!=null && ready+sound.duration>voice.usefulUntil){
                        if(voice.signalOnly){status="";record("alert_expired");continue;}
                        Pcm.Layout brief=voice.shortPhrase==null?null:new Pcm.Layout(pcm,voice.shortPhrase);
                        if(brief!=null && ready+brief.duration+50>voice.usefulUntil)brief=null;
                        if(brief==null && ready+sound.infoMs>voice.usefulUntil){
                            brief=new Pcm.Layout(pcm,voice.shortSignal);
                            voice.signalOnly=true;
                        }
                        if(brief!=null){
                            sound=brief;
                            if(ready+sound.duration>voice.usefulUntil){
                                status="";record("alert_expired");continue;
                            }
                            WaveWriter.write(sound,volume,file,nav);
                            ready=System.currentTimeMillis();
                            if(!current(token) || voice.expired(ready) || ready+sound.duration>voice.usefulUntil ||
                                    !nav.granted() || NavAudio.busy()!=null)continue;
                            record(voice.signalOnly?"short_signal":"short_phrase");
                        }
                    }
                }else if(clips.endsWith("alert.mp3") && ready-requested>950){
                    status="";record("alert_expired");continue;
                }
                if(cue!=null){
                    long now=System.currentTimeMillis();
                    if(cue.waitingForTurn || !cue.live(now) || now+sound.duration>cue.finishBy){record("turn_expired");continue;}
                }
                stage="Выход NAV";
                // Named QSA playback device. The PCM config ordinal is not
                // a verified device number. Never fall back to preferred PCM.
                if(!current(token) || !nav.granted() || voice!=null && voice.expired(System.currentTimeMillis()))continue;
                playerError=true;
                child=Runtime.getRuntime().exec(new String[]{command,"-aANN_M",file.getAbsolutePath()});
                playerError=false;
                synchronized(this){
                    if(!current(token))continue;
                    long started=System.currentTimeMillis();
                    if(tone)lastPulse=started;
                    if(cue!=null){cue.infoAt=started+sound.duration;cue.started=true;}
                    else last=started+sound.lastMs;
                    if(voice!=null)voice.infoAt=started+sound.infoMs;
                    status="Воспроизведение…";
                }
                stage="playback";
                record("started cl=117 pcm=ANN_M durationMs="+sound.duration+" lastMs="+sound.lastMs+
                    " request="+serial+" execMs="+(System.currentTimeMillis()-ready));
                child.getOutputStream().close();
                InputStream out=child.getInputStream(),err=child.getErrorStream();
                byte[] buf=new byte[512];
                int rc=-1;
                for(int ms=0;ms<sound.duration+2500 && current(token);ms+=25){
                    if(voice!=null && voice.passed)break;
                    if(cue!=null && !cue.live(System.currentTimeMillis()))break;
                    if(!nav.granted()){stage="Канал занят";throw new IOException();}
                    if(ms%100==0){
                        busy=NavAudio.busy();
                        if(busy!=null){stage=busy;throw new IOException();}
                    }
                    drain(out,buf);
                    drain(err,buf);
                    try {rc=child.exitValue();break;}
                    catch(IllegalThreadStateException waiting){Thread.sleep(25);}
                }
                if(!current(token) || voice!=null && voice.passed ||
                        cue!=null && !cue.live(System.currentTimeMillis()))continue;
                if(rc!=0)try{drain(err,buf);drain(out,buf);}catch(IOException closed){}
                stage=rc<0?"timeout":"rc_"+rc;
                if(rc!=0){playerError=true;throw new IOException();}
                synchronized(this){
                    if(current(token)){
                        if(cue!=null)cue.delivered=true;
                        if(voice!=null)voice.completed=true;
                        finishedPulse=tone && series!=null && ++burst<3 && series.dense(seriesToken,System.currentTimeMillis(),pair);
                        playbackFailures=0;
                        status="Повторить пример";
                    }
                }
                record("done rc=0");
            } catch(Throwable failure){
                synchronized(this){
                    if(current(token)){
                        if(nav!=null && !nav.granted())stage="NAV "+nav.outcome();
                        status="Ошибка звука · "+stage;
                        // Throttle new requests after an error. Discard interrupted audio.
                        long failed=System.currentTimeMillis();
                        // Calls, VW prompts and revoked grants are temporary.
                        // Back off only repeated player failures, up to 6 s.
                        if(cue==null){
                            long delay=1500;
                            if(playerError){
                                delay<<=playbackFailures;
                                if(playbackFailures<2)playbackFailures++;
                            }
                            blockedUntil=failed+delay;
                        }
                        if(voice!=null && !voice.passed && !voice.withdrawn && !voice.completed &&
                                (voice.infoAt<0 || failed<voice.infoAt) && blockedUntil<voice.usefulUntil)
                            voice.retryAfter=blockedUntil;
                        pending=null;pendingVoice=null;last=-1;
                        record("error reason="+stage+" type="+failure.getClass().getName());
                    }
                }
            } finally {
                if(child!=null){
                    try {child.exitValue();} catch(Throwable alive){try{child.destroy();}catch(Throwable ignored){}}
                    try {child.getInputStream().close();}catch(Throwable ignored){}
                    try {child.getErrorStream().close();}catch(Throwable ignored){}
                    try {child.getOutputStream().close();}catch(Throwable ignored){}
                }
                if(nav!=null && !finishedPulse)nav.close();
                try {if(file!=null && file!=toneFile && !file.delete())record("cleanup_failed");}catch(Throwable ignored){}
                synchronized(this){
                    if(awaiting==nav)awaiting=null;
                    if(cue!=null){
                        cue.done=true;
                        if(navigation==cue){
                            navigation=null;
                            if(!cue.delivered && current(token) && !status.startsWith("Ошибка"))status="";
                        }
                    }
                    if(current(token))active=false;else record("cancel");
                }
                if(finishedPulse){
                    if(waitForPulse(nav,token,series,seriesToken,pair,lastPulse)){
                        retained=nav;owner=series;ownerSeq=seriesToken;ownerToken=token;
                    }else nav.close();
                }
            }
        }
    }
}
