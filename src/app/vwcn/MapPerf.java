package vwcn;

import dozor.Diagnostics;
import java.io.*;
import java.util.StringTokenizer;

/** Passive sampling for one diagnostic run. No calls to display setters. */
final class MapPerf implements Runnable {
    private static final String BASE="/tmp/tp_perf_";
    private static final String[] NAMES={"rx","out","bind"};
    private static final String[] FIELDS={
        "pid start ms mode reason bypass frames bytes published idrs skipped waited pauses shows retries fallbacks g100 gap cpuMs firstMs idrMs resumeMs pausedMs",
        "pid start ms dec cb post refresh gap g100 g250 merged nodst noslot decodeerr bliterr posterr ringreset backlog cpuMs firstMs ageMs ready",
        "pid start bindMs wall starts timeouts"
    };
    private static boolean running;
    private final int session=Diagnostics.sessionNumber();
    private final byte[] buffer=new byte[384];
    private final String[] previous=new String[NAMES.length];
    private final File lease=new File(BASE+"on");
    private boolean active(){return Diagnostics.active() && Diagnostics.sessionNumber()==session;}
    static synchronized void start(){
        if(running || !Diagnostics.active())return;
        try{
            Thread t=new Thread(new MapPerf(),"Touareg map diagnostics");
            t.setDaemon(true);t.setPriority(Thread.MIN_PRIORITY);
            running=true;t.start();
        }catch(Throwable failed){running=false;Diagnostics.event("TP25 perf worker=unavailable");}
    }
    // Accept one complete fixed-width schema only. Never copy arbitrary /tmp text.
    static String decode(int i,byte[] buf,int n){
        if(n<2 || n>=buf.length || buf[n-1]!=10)return null;
        StringTokenizer keys=new StringTokenizer(FIELDS[i]);
        StringBuffer s=new StringBuffer("TP25 perf=").append(NAMES[i]);
        int p=0;
        while(keys.hasMoreTokens()){
            if(p>=n-1)return null;
            s.append(' ').append(keys.nextToken()).append('=');
            if(buf[p]=='-'){s.append('-');p++;}
            int first=p;
            while(p<n-1 && buf[p]>='0' && buf[p]<='9')s.append((char)buf[p++]);
            if(p==first || p-first>20 || buf[p++]!=(keys.hasMoreTokens()?32:10))return null;
        }
        return p==n && s.length()<=512?s.toString():null;
    }
    private void sample(int i,long now){
        try{
            File f=new File(BASE+NAMES[i]);
            long stamp=f.lastModified();
            if(stamp<=0 || stamp>now || now-stamp>7000)return;
            FileInputStream in=new FileInputStream(f);
            int n;
            try{n=in.read(buffer);if(n<1 || in.read()!=-1)return;}finally{in.close();}
            String line=decode(i,buffer,n);
            if(line!=null && !line.equals(previous[i]) && active()){
                previous[i]=line;
                Diagnostics.event(line);
            }
        }catch(IOException unavailable){}
    }
    public void run(){
        try{
            int count=0;
            while(active()){
                if(count%2==0){
                    try{
                        FileOutputStream out=new FileOutputStream(lease);
                        try{out.write(1);}finally{out.close();}
                    }catch(IOException e){if(count%30==0)Diagnostics.event("TP25 perf heartbeat=failed");}
                }
                long now=System.currentTimeMillis();
                for(int i=0;i<NAMES.length;i++)sample(i,now);
                if(count%10==0 && active())ProcessLoad.sample(session);
                count++;
                Thread.sleep(1000);
            }
        }catch(Throwable stopped){if(active())Diagnostics.event("TP25 perf worker=stopped");}
        finally{
            try{lease.delete();}catch(Exception ignored){}
            synchronized(MapPerf.class){running=false;}
        }
    }
}
