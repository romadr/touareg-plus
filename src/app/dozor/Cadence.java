package dozor;

/** Timing is evaluated on fresh fixes. The reference clock is the start of
 * the most recent clip (including the final spoken word), not the GPS tick. */
public final class Cadence {
    private Cadence() {}
    public interface Player {
        boolean playing();
        // Negative while more clips are queued, including a pending double beep.
        long sinceLastClip(long now);
        void play(String clips,int volume,long now);
        void stop();
    }
    interface VoicePlayer extends Player {
        boolean accepts(long now);
        void playVoice(String clips,int volume,long now,Detector.Voice voice);
    }
    interface TimedPlayer extends VoicePlayer {
        Rhythm rhythm();
        boolean freeForTone();
        void playTone(String clips,int volume,long now);
    }
    /** Fresh fixes authorize the series. A short clock schedules the next
     * request relative to actual playback, never to a growing FIFO. */
    static final class Rhythm {
        private volatile long at=-1,expires=-1;
        private long resume=-1,attempt=-1,idleSince=-1;
        private volatile int metres;
        private int id;
        private volatile long generation;
        private volatile long warm=-1;
        long generation(){return generation;}
        void warm(long token){warm=token;}
        boolean dense(long token,long now,boolean pair){
            return valid(token,now,pair) && (over || interval(metres)<=1000);
        }
        boolean valid(long token,long now,boolean pair){
            return token==generation && settings!=null && now>=at && now<expires && (pair?approach:over);
        }
        private volatile boolean over,approach;
        private volatile Settings settings;
        void clear(){if(settings!=null)generation++;settings=null;attempt=idleSince=-1;}
        void observe(Settings s,Detector.Event e,double speed,long now,long resumed){
            if(e==null || e.announce || e.notice!=null || speed<=0 || e.rear ||
               (e.voice!=null && e.voice.deferred) ||
               !s.enabled || s.voice==0 || s.volume<=0){clear();return;}
            approach=approaching(e,s);
            over=s.beeper && e.over;
            if(!over && !approach){clear();return;}
            if(settings!=null && (id!=e.id || now<at || now>=expires))clear();
            id=e.id;at=now;resume=resumed;metres=e.distance;settings=s;
            expires=(e.positionAt>=0?e.positionAt:now)+LiveFeed.POSITION_MS;
            if(e.distance>0)expires=Math.min(expires,now+(long)(3600.0*e.distance/speed));
        }
        // Called from the resident loop after radar and speech planning.
        long tick(TimedPlayer player,long now){
            synchronized(player){
                if(settings==null)return 1000;
                if(now<at || now>=expires){clear();return 1000;}
                if(!player.freeForTone() || !player.accepts(now)){idleSince=-1;return 100;}
                if(idleSince<0)idleSince=now;
                long elapsed=player.sinceLastClip(now);
                int period=interval(metres);
                // A retained grant does not need the usual setup lead.
                long lead=warm==generation?0:220;
                long wait=1000;
                if(approach){
                    long afterResume=resume<0?0:resume+period-now;
                    // A navigation cue has no radar clip timestamp. Restart
                    // from the first quiet instant after it releases NAV.
                    long afterClip=elapsed<0?idleSince+period-now:Math.max(650,period-lead)-elapsed;
                    wait=Math.max(afterResume,afterClip);
                }
                boolean pair=approach && wait<=0;
                if(over)wait=Math.min(wait,elapsed<0?0:1000-lead-elapsed);
                if(attempt>=0)wait=Math.max(wait,attempt+500-now);
                if(wait>0)return wait;
                if(expires-now<180)return 200;
                attempt=now;idleSince=-1;
                int level=pair?settings.volume:Math.round(settings.volume*gain(metres));
                player.playTone(Speech.tone(settings,pair?"double_beep.mp3":"beep.mp3"),level,now);
                return 100;
            }
        }
    }
    static boolean approaching(Detector.Event e,Settings s){
        return s.approach && !e.quiet && e.id!=0 && Kinds.group(e.kind)==Kinds.CAMERAS && (e.kind!=18 || e.limit>0);
    }
    public static int interval(int metres) {
        int d=metres;
        if (d>500) d+=100;
        else if (d>400) d+=50;
        else if (d<=250) d-=50;
        return Math.max(750,d*10);
    }
    public static float gain(int metres) {
        return Math.min(1f,Math.max(.05f,1.6f-.002f*metres));
    }
    public static void dispatch(Player player,Settings s,Detector.Event e,double speed,long now) {
        dispatch(player,s,e,speed,now,-1);
    }
    static void dispatch(Player player,Settings s,Detector.Event e,double speed,long now,long resumedAt) {
        if(player instanceof TimedPlayer)synchronized(player){
            ((TimedPlayer)player).rhythm().observe(s,e,speed,now,resumedAt);
            if(e==null || !e.announce && e.notice==null)return;
        }
        if (e==null || !s.enabled || s.voice==0 || s.volume==0) return;
        synchronized (player) {
            if (!e.announce && e.notice==null && speed>0) {
                // The approach check runs before the overspeed branch. It may enqueue
                // one double beep during the final word, never a backlog.
                if (approaching(e,s) && (resumedAt<0 || now-resumedAt>=interval(e.distance))
                    && (player.sinceLastClip(now)>=interval(e.distance) ||
                        (resumedAt>=0 && player.sinceLastClip(now)<0 && !player.playing())))
                    e.doubleBeep=true;
                else if (s.beeper && e.over && !player.playing()) e.beep=true;
            }
            String clips=e.announce && e.toneOnly?Speech.tone(s,"alert.mp3"):Speech.clips(s,e,e.brief);
            if (clips.length()==0) return;
            if (e.announce && e.voice!=null && player instanceof VoicePlayer) {
                e.voice.completed=false;
                if(!e.brief && !e.voice.signalOnly)e.voice.shortPhrase=Speech.clips(s,e,true);
                ((VoicePlayer)player).playVoice(clips,s.volume,now,e.voice);
            } else
                player.play(clips,e.beep?Math.round(s.volume*gain(e.distance)):s.volume,now);
        }
    }
}
