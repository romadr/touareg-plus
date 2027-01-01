package dozor;

import java.io.*;
import java.util.StringTokenizer;

/** Immutable snapshots shared by UI and detector. Distance 0/50/100 uses the point range plus that offset. */
public final class Settings {
    public final boolean enabled, sayDistance, beeper, approach, gpsVoice, passVoice, hud, accent, guidance;
    // Reserved for backwards-compatible CSV. The car handles audio focus.
    final int legacyMusic,scheme;
    private static final int MAX_CSV=109;
    public final int voice, distance, margin, volume, groups;
    public static final String DEFAULT = "0,1,0,1,0,1,65,0,0,1,G"+AlertLimits.ALL+",1,0,0";
    public Settings(String csv) {
        StringTokenizer t=new StringTokenizer(csv,",");
        if (t.countTokens()==7) {
            csv+=",1"; // previous lab config
            t=new StringTokenizer(csv,",");
        }
        if (t.countTokens()==8) {
            csv+=",0"; // Keep old profiles at their original music level.
            t=new StringTokenizer(csv,",");
        }
        if (t.countTokens()==9) {
            csv+=",1,255,1";
            t=new StringTokenizer(csv,",");
        }
        if (t.countTokens()==12) {
            csv+=",0"; // Existing profiles did not request automatic projection.
            t=new StringTokenizer(csv,",");
        }
        if (t.countTokens()==13) {
            csv+=",0"; // Legacy default. Both older codes use the retained tone.
            t=new StringTokenizer(csv,",");
        }
        if ((t.countTokens()!=14 && t.countTokens()!=15) || csv.length()>MAX_CSV) throw new IllegalArgumentException();
        enabled=number(t,1)==1;
        voice=number(t,3); // silent, female, male, tone only
        distance=number(t,1000);
        sayDistance=number(t,1)==1;
        margin=number(t,20);
        beeper=number(t,1)==1;
        volume=number(t,100);
        approach=number(t,1)==1;
        legacyMusic=number(t,1);
        gpsVoice=number(t,1)==1;
        // G distinguishes the new 14 toggles from an old eight-bit mask.
        // Ignore old per-type choices, but keep the rest of a valid profile.
        String token=t.nextToken();
        boolean legacy=!token.startsWith("G");
        int bits=Integer.parseInt(legacy?token:token.substring(1));
        if(bits<0 || bits>(legacy?Kinds.ALL:AlertLimits.ALL))throw new IllegalArgumentException();
        groups=legacy?AlertLimits.ALL:bits;
        passVoice=number(t,1)==1;
        hud=number(t,1)==1;
        scheme=number(t,2);
        accent=scheme==2;
        // Profiles from r22 and earlier have no CarPlay field.
        String extra=t.hasMoreTokens()?t.nextToken():null;
        guidance=legacy || extra==null || "C1".equals(extra);
        if(!legacy && extra!=null && !guidance && !"C0".equals(extra))throw new IllegalArgumentException();
        String original=base(hud,legacy?String.valueOf(bits):"G"+bits);
        if(!legacy && extra!=null)original+=","+extra;
        if(legacy && extra!=null){
            String old=extra;
            if(old.length()!=36 && old.length()!=71)throw new IllegalArgumentException();
            for(int i=0;i<old.length();i++)
                if("0123456789ABCDX".indexOf(old.charAt(i))<0 && !(i==35 && old.charAt(i)=='V'))
                    throw new IllegalArgumentException();
            original+=","+old;
        }
        if (distance!=0 && distance!=50 && distance!=100 && distance!=200 && distance!=300 && distance!=500 &&
            distance!=700 && distance!=1000 || !csv.equals(original)) throw new IllegalArgumentException();
    }
    int advance(){return distance<=100?distance:0;}
    int fixedDistance(){return distance<=100?0:distance;}
    public String distanceLabel(){
        return distance==0?"По базе":distance<=100?"По базе +"+distance+" м":distance+" м";
    }
    private static int number(StringTokenizer t,int max) {
        int n=Integer.parseInt(t.nextToken());
        if (n<0 || n>max) throw new IllegalArgumentException();
        return n;
    }
    public String toString() { return csv(hud); }
    String csv(boolean showHud) { return csv(showHud,"G"+groups); }
    Settings toggleGroup(int index){
        if(index<0 || index>=2*AlertLimits.PAGE)throw new IllegalArgumentException();
        return new Settings(csv(hud,"G"+(groups^(1<<index))));
    }
    boolean allows(int kind,double speed){return AlertLimits.enabled(groups,kind,speed);}
    private String csv(boolean showHud,String mask) {
        return base(showHud,mask)+(guidance?"":",C0");
    }
    private String base(boolean showHud,String mask) {
        return (enabled?"1":"0")+","+voice+","+distance+","+(sayDistance?1:0)+","+margin+","+(beeper?1:0)+","+volume+","+(approach?1:0)+","+legacyMusic+","+(gpsVoice?1:0)+","+mask+","+(passVoice?1:0)+","+(showHud?1:0)+","+scheme;
    }
    // Alternate two checksummed records. The original installer seed stays intact.
    private static final class Slot {
        final long seq;
        final Settings value;
        Slot(long n,Settings s){seq=n;value=s;}
    }
    // ota/app is assigned to the java user in the P2869 boot configuration.
    // Leave the installer seed and any earlier checksummed copies untouched.
    private static File profile(File seed) {
        if(seed.equals(new File(Resident.HOME,"settings.csv"))) {
            File dir=new File("/mnt/ota/app");
            if(dir.isDirectory())return new File(dir,"touareg_dozor_settings.csv");
        }
        return seed;
    }
    private static File slot(File file,int index) {
        return new File(file.getPath()+(index==0?".a":".b"));
    }
    private static long crc(String line) throws IOException {
        java.util.zip.CRC32 c=new java.util.zip.CRC32();
        c.update(line.getBytes("US-ASCII")); return c.getValue();
    }
    private static Slot read(File file) throws IOException {
        if(!file.isFile() || file.length()>160)return null;
        DataInputStream in=new DataInputStream(new FileInputStream(file));
        try {
            byte[] data=new byte[(int)file.length()];
            in.readFully(data);
            String line=new String(data,"US-ASCII");
            int a=line.indexOf(':'), b=line.lastIndexOf(':');
            if(a<1 || a>=b || crc(line.substring(0,b))!=Long.parseLong(line.substring(b+1)))return null;
            long n=Long.parseLong(line.substring(0,a));
            return n>0?new Slot(n,new Settings(line.substring(a+1,b))):null;
        } catch(IllegalArgumentException bad){return null;}
        finally { in.close(); }
    }
    public static Settings load(File file) throws IOException {
        File user=profile(file);
        if(!user.equals(file)){
            Slot saved=latest(user);
            if(saved!=null)return saved.value;
        }
        Slot legacy=latest(file);
        if(legacy!=null)return legacy.value;
        return seed(file);
    }
    private static Slot latest(File file) {
        Slot latest=null;
        for(int i=0;i<2;i++)try {
            Slot s=read(slot(file,i));
            if(s!=null && (latest==null || latest.seq<s.seq))latest=s;
        } catch(IOException ignored){}
        return latest;
    }
    private static Settings seed(File file) throws IOException {
        if (!file.exists()) return new Settings(DEFAULT);
        if (file.length()>MAX_CSV) return new Settings(DEFAULT);
        byte[] data=new byte[(int)file.length()];
        DataInputStream in=new DataInputStream(new FileInputStream(file));
        try { in.readFully(data); } finally { in.close(); }
        try { return new Settings(new String(data,"US-ASCII")); }
        catch (IllegalArgumentException corrupt) { return new Settings(DEFAULT); }
    }
    public void save(File file) throws IOException {
        file=profile(file);
        Slot a=read(slot(file,0)), b=read(slot(file,1));
        long n=1+Math.max(a==null?0:a.seq,b==null?0:b.seq);
        if(n<=0)throw new IOException("sequence");
        File dest=slot(file,a==null || (b!=null && a.seq<b.seq)?0:1);
        String line=n+":"+toString();
        byte[] bytes=(line+":"+crc(line)).getBytes("US-ASCII");
        FileOutputStream out=new FileOutputStream(dest);
        try {out.write(bytes);}finally{out.close();}
        Slot verify=read(dest);
        if(verify==null || verify.seq!=n || !toString().equals(verify.value.toString()))
            throw new IOException("readback");
    }
}
