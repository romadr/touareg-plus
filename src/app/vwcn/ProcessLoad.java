package vwcn;

import dozor.Diagnostics;
import java.io.*;
import java.util.StringTokenizer;

/** P2869 ps values are cumulative CPU seconds per process, not per layer.
 * Only emit names from this list, PIDs and numeric clocks. */
final class ProcessLoad {
    private static final String[] TARGETS={"navStartup","screen","displaymanager","videoencoderservice",
        "j9","clusterd","cl_render","dio_manager","mapviewer","navigation"};
    static String parse(String line){
        try{
            StringTokenizer parts=new StringTokenizer(line);
            int pid=Integer.parseInt(parts.nextToken());
            StringTokenizer time=new StringTokenizer(parts.nextToken(),":");
            if(time.countTokens()!=3 || pid<1)return null;
            long h=Long.parseLong(time.nextToken());
            int m=Integer.parseInt(time.nextToken()),s=Integer.parseInt(time.nextToken());
            if(h<0 || h>999999 || m<0 || m>=60 || s<0 || s>=60)return null;
            String name=parts.nextToken();
            name=name.substring(name.lastIndexOf('/')+1);
            for(int i=0;i<TARGETS.length;i++){
                String key=TARGETS[i];
                if(name.equals(key) || name.startsWith(key+"."))
                    return " "+key+"="+pid+"/"+((h*60+m)*60+s);
            }
        }catch(RuntimeException invalid){}
        return null;
    }
    static void sample(int session){
        long start=System.currentTimeMillis();
        Process p=null;
        StringBuffer data=new StringBuffer();
        boolean ok=false;
        try{
            p=Runtime.getRuntime().exec(new String[]{"/mnt/app/armle/bin/ps","-A","-o","pid,time,comm"});
            InputStream in=p.getInputStream();
            byte[] buf=new byte[2048];
            StringBuffer row=new StringBuffer();
            // Drain while running. Bound the reader even if ps cannot finish.
            for(int i=0;i<100;i++){
                int available=in.available();
                if(available==0){
                    try{ok=p.exitValue()==0;break;}
                    catch(IllegalThreadStateException busy){Thread.sleep(15);continue;}
                }
                int n=in.read(buf,0,Math.min(available,buf.length));
                if(n<1)break;
                for(int j=0;j<n;j++){
                    if(buf[j]==10){
                        String value=parse(row.toString());
                        if(value!=null && data.length()+value.length()<410)data.append(value);
                        row.setLength(0);
                    }else if(row.length()<256)row.append((char)buf[j]);
                }
            }
        }catch(Exception unavailable){}
        finally{
            if(p!=null){
                if(!ok)try{p.destroy();}catch(Exception ignored){}
                try{p.getOutputStream().close();}catch(IOException ignored){}
                try{p.getInputStream().close();}catch(IOException ignored){}
                try{p.getErrorStream().close();}catch(IOException ignored){}
            }
        }
        if(Diagnostics.active() && Diagnostics.sessionNumber()==session)
            Diagnostics.event("TP25 perf=cpu sampleMs="+(System.currentTimeMillis()-start)+
                (ok && data.length()>0?data.toString():" unavailable=1"));
    }
}
