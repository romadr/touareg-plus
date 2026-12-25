package dozor;

/** Produces a queue of asset paths. No Android classes or audio engine dependency. */
public final class Speech {
    private static final int[] steps={10,20,30,40,50,100,150,200,300,400,500,600,700,800,900,1000};
    public static int rounded(int metres) {
        int best=0;
        for (int i=0;i<steps.length;i++) if (Math.abs(steps[i]-metres)<Math.abs(best-metres)) best=steps[i];
        return best;
    }
    static String tone(Settings s,String name) {
        return s.accent?"accent-"+name:name;
    }
    public static String clips(Settings s,Detector.Event e) {
        return clips(s,e,false);
    }
    static String clips(Settings s,Detector.Event e,boolean brief) {
        if (e==null || !s.enabled || s.voice==0 || s.volume==0) return "";
        if (e.notice!=null) return e.notice;
        if (e.doubleBeep) return tone(s,"double_beep.mp3");
        if (e.beep) return tone(s,"beep.mp3");
        if (!e.announce) return "";
        if (s.voice==3) return tone(s,"alert.mp3");
        String dir=s.voice==2?"danil_rus/":"";
        int limit=e.voiceLimit<0?e.limit:e.voiceLimit;
        int kind=e.kind==3?Junction.voice(e.controls):e.kind;
        boolean compact=brief || e.kind==3 && limit>0 && kind!=1;
        String ending=compact && (kind==1 || kind>=801 && kind<=807)?"-brief.mp3":".mp3";
        String list=(e.grouped || brief?"":tone(s,"alert.mp3")+" ")+dir+"cam-type-"+kind+ending;
        if ((limit>=20 || e.kind==725 && limit==10) && limit<=130 && limit%10==0)
            list+=" "+dir+(kind==1 || kind==5 || kind==725?"na_":"ogr_")+limit+".mp3";
        int d=rounded(e.distance);
        if (!brief && s.sayDistance && d!=0 && e.distance<=1050) list+=" "+dir+"distance-"+d+".mp3";
        if (e.mode==3 || e.mode==4) list+=" "+dir+(e.mode==3?"rear_mode":"rear_and_front_mode")+".mp3";
        if (e.sectionStart) list+=" "+dir+"average_speed_section_start.mp3";
        return list;
    }
}
