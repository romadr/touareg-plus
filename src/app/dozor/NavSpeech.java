package dozor;

import vwcn.PhoneTurn;

/** Per-leg voice state. The resident owns planning, the wave thread only
 * acknowledges accepted requests and checks their remaining useful lifetime. */
final class NavSpeech {
    static final int LONG=1,PREPARE=2,MAIN=3,FINAL=4;
    private static final int[] DISTANCES={50,100,150,200,250,300,400,500,600,700,800,900,1000,1200,1500};
    static final class Cue {
        final int voice,volume,stage,type;
        final int[] parts;
        final long requested;
        volatile long finishBy,validUntil;
        volatile boolean started,done,delivered,waitingForTurn;
        volatile long infoAt=-1;
        boolean confirmed(long now){return delivered || started && infoAt>=0 && now>=infoAt;}
        Cue(int stage,int type,int[] parts,Settings s,long now,long deadline){
            this.stage=stage;this.type=type;this.parts=parts;voice=s.voice;volume=s.volume;
            requested=now;finishBy=deadline;validUntil=now+1200;
        }
        boolean live(long now){return now>=requested && now<=validUntil && now<finishBy;}
        int[] shorter(){
            if(parts.length>1 && stage==FINAL)return new int[]{type};
            if(parts.length==1 && (type==1 || type==20))return new int[]{54};
            if(parts.length==1 && (type==2 || type==21))return new int[]{55};
            return null;
        }
    }
    private int idx=-1,type,spoken,previous=-1,second,spacing=-1,epoch=-1;
    private boolean pairConfirmed;
    private long lastGood,firstMoving=-1,retry;
    private Cue pending;
    private static boolean straight(int t){return t==3 || t==5 || t==11;}
    private static boolean fastExit(int t){return t==8 || t==9 || t==22 || t==23 || t>=51;}
    private static int distance(int metres){
        int best=0;
        for(int i=1;i<DISTANCES.length;i++)
            if(Math.abs(DISTANCES[i]-metres)<Math.abs(DISTANCES[best]-metres))best=i;
        return 60+best;
    }
    static int[] longLeg(int metres,boolean straight){
        int km=(metres+500)/1000;
        boolean approx=Math.abs(km*1000-metres)>150;
        boolean split=km>=20 && km%10!=0;
        int[] a=new int[2+(approx?1:0)+(split?1:0)];
        int i=0;
        a[i++]=straight?57:58;
        if(approx)a[i++]=59;
        if(split){a[i++]=110+km/10;km%=10;}
        a[i]=km<20?80+km:100+km/10;
        return a;
    }
    static boolean enabled(Settings s,boolean selected){
        return selected && s.volume>0 && (s.voice==1 || s.voice==2);
    }
    void clear(Announcement audio){
        audio.cancelNavigation();
        pending=null;idx=previous=-1;type=spoken=second=0;spacing=-1;pairConfirmed=false;
        firstMoving=-1;retry=lastGood=0;
    }
    void update(Announcement audio,PhoneTurn p,long stamp,long now,double speed,Settings settings){
        if(p==null && stamp<0 && LiveFeed.fresh(now,lastGood,2600)){
            // Keep the deduplication state through a file rewrite. Do not issue
            // new instructions, or start a pending one on an empty read.
            if(pending!=null && !pending.started)pending.waitingForTurn=true;
            return;
        }
        if(p==null || !p.metric || !LiveFeed.fresh(now,stamp,2600)){
            clear(audio);return;
        }
        if(epoch!=p.epoch || idx!=p.index || type!=p.type || previous>=0 && p.metres>previous+Math.max(400,previous/2)){
            clear(audio);epoch=p.epoch;idx=p.index;type=p.type;
        }
        lastGood=now;
        if(pending!=null){
            if(pending.delivered)spoken=Math.max(spoken,pending.stage);
            if(pending.done){
                if(!pending.delivered)retry=now+600;
                pending=null;
            }
        }
        if(p.next!=second || p.gapMetres<=0 || Math.abs(spacing-p.gapMetres)>5)pairConfirmed=false;
        else if(previous>p.metres)pairConfirmed=true;
        boolean approaching=previous>p.metres;
        second=p.next;spacing=p.gapMetres;previous=p.metres;
        if(speed<3 || speed>300 || p.metres<=0){
            firstMoving=-1;
            audio.cancelNavigation();return;
        }
        if(firstMoving<0)firstMoving=now;
        double eta=p.metres*3.6/speed;
        long deadline=now+(long)(1000*eta)-1000;
        if(pending!=null){
            if(pending.voice!=settings.voice || pending.volume!=settings.volume ||
               pending.stage<FINAL && eta<=7 || pending.parts.length==3 && pending.stage==FINAL && !pairConfirmed)
                audio.cancelNavigation();
            else {pending.validUntil=now+1200;pending.finishBy=deadline;pending.waitingForTurn=false;}
            return;
        }
        if(now<retry || spoken>=FINAL || audio.playing() || !audio.accepts(now))return;
        int stage=0;
        int[] clips=null;
        if(spoken==0 && p.metres>=3000 && p.metres<=100000 && now-firstMoving>=1500){
            stage=LONG;clips=longLeg(p.metres,straight(type));
        }else if(straight(type) && !p.lanes){
            return;
        }else if(eta<=6 && eta>=1.9 && p.metres>=10){
            stage=FINAL;
            boolean pair=pairConfirmed && !straight(second) && spacing*3.6/speed<=10 && eta>=4.8;
            if(pair)clips=new int[]{type,56,second};
            else if(eta<3.4 && (type==1 || type==2))clips=new int[]{type==1?54:55};
            else clips=new int[]{type};
        }else if(!straight(type) && spoken<MAIN && eta>=10 && p.metres>=60 &&
                (eta<=22 || eta<=30 && p.metres<=200 && speed>=15 && now-firstMoving>=1500)){
            // On a slow departure the phone may keep the same rounded
            // distance until the turn. Give a distance cue while it still fits.
            stage=MAIN;
        }else if(spoken<PREPARE && approaching && now-firstMoving>=1500 &&
                (fastExit(type) || type>=28 && type<=46) &&
                p.metres>=500 && p.metres<=1500 && eta>=40 && eta<=100){
            stage=PREPARE;
        }else if(spoken<PREPARE && fastExit(type) && speed>=80 && eta<=40 && eta>=30 && p.metres<=1550){
            stage=PREPARE;
        }
        if(stage==0)return;
        if(clips==null)clips=new int[]{distance(p.metres-(int)(speed*.35/3.6)),type};
        Cue cue=new Cue(stage,type,clips,settings,now,deadline);
        if(audio.navigate(cue))pending=cue;
    }
}
