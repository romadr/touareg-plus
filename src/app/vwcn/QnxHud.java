package vwcn;

import java.io.*;
import dozor.Resident;

/** One bounded Screen process per continuous live presentation. */
final class QnxHud {
    private final int tag;
    private int tile=-1,right=-1;
    private String geometry="";
    private File file;
    // At most one private executable, never discovered by scanning /tmp.
    // Hand it back only after clean shutdown of the Screen process.
    private static File cached;
    private static long size,modified;
    private static int generation;
    private int lease;
    static synchronized void releaseCache(){
        generation++;
        if(cached!=null){cached.delete();cached=null;}
    }
    private static synchronized File take(QnxHud owner){
        owner.lease=generation;
        File saved=cached;
        cached=null;
        return saved;
    }
    private static synchronized boolean keep(QnxHud owner){
        if(owner.lease!=generation || cached!=null)return false;
        cached=owner.file;
        return true;
    }
    private Process child;
    private InputStream input;
    private OutputStream output;
    // One writer, one outstanding frame. Reuse the wire buffer after flush.
    private final byte[] packet=new byte[6+2*178];
    private final StringBuffer line=new StringBuffer();
    private int ack=-1;
    private boolean ready,ended,failed;
    private long started,ackTotal,ackMax;
    private int changed,repeats,slow;
    QnxHud(int tag){this.tag=tag;}
    private void trace(String s){if(dozor.Diagnostics.active())Resident.report("hud=qnx id="+tag+" "+s);}
    private static boolean exited(Process p){
        try{p.exitValue();return true;}catch(IllegalThreadStateException running){return false;}
    }
    private static void closeProcess(Process p){
        if(!exited(p))try{p.destroy();}catch(Throwable ignored){}
        try{p.getOutputStream().close();}catch(Throwable ignored){}
        try{p.getInputStream().close();}catch(Throwable ignored){}
        try{p.getErrorStream().close();}catch(Throwable ignored){}
    }
    void prepare()throws Exception{
        started=System.currentTimeMillis();
        file=take(this);
        if(file!=null){
            if(file.isFile() && file.length()==size && file.lastModified()==modified &&
               file.getCanonicalPath().equals(file.getAbsolutePath())){
                trace("stage=cached");
                return;
            }
            file.delete();
        }
        trace("stage=extract");
        file=File.createTempFile("tp-hud-", ".arm",new File("/tmp/"));
        InputStream in=QnxHud.class.getResourceAsStream("/vwcn/hud/qnx-arm");
        if(in==null)throw new IOException();
        try{
            FileOutputStream out=new FileOutputStream(file);
            try{
                byte[] buf=new byte[4096];
                int n,total=0;
                while((n=in.read(buf))>0){
                    total+=n;
                    if(total>262144)throw new IOException();
                    out.write(buf,0,n);
                }
                if(total<1024)throw new IOException();
            }finally{out.close();}
        }finally{in.close();}
        String path=file.getAbsolutePath();
        trace("stage=chmod");
        Process permissions=Runtime.getRuntime().exec(new String[]{"/bin/chmod","500",path});
        try{
            trace("stage=chmod_spawned");
            for(int i=0;i<50 && !exited(permissions);i++)Thread.sleep(20);
            if(!exited(permissions) || permissions.exitValue()!=0)throw new IOException();
        }finally{closeProcess(permissions);}
        size=file.length();
        modified=file.lastModified();
    }
    boolean start()throws Exception{
        trace("stage=exec");
        child=Runtime.getRuntime().exec(new String[]{file.getAbsolutePath(),"live"});
        trace("stage=exec_return");
        input=child.getInputStream();
        output=child.getOutputStream();
        // Cold process launch is independent of the per-frame deadline.
        for(int i=0;i<200;i++){
            drain();
            if(failed)return false;
            if(ready)return true;
            if(exited(child)){drain();return false;}
            Thread.sleep(10);
        }
        trace("no_ready");
        return false;
    }
    private void accept(String s)throws IOException{
        if(s.startsWith("ok ")){
            if(!s.equals("ok "+(ack+1)))throw new IOException();
            ack++;return;
        }
        trace(s);
        if(s.equals("ready"))ready=true;
        if(s.startsWith("error "))failed=true;
        if(s.startsWith("end rc=0 "))ended=true;
    }
    private void drain()throws IOException{
        int readyBytes;
        while((readyBytes=input.available())>0){
            int n=input.read(packet,0,Math.min(readyBytes,packet.length));
            if(n<=0)break;
            for(int i=0;i<n;i++){
                int c=packet[i]&255;
                if(c==10){accept(line.toString());line.setLength(0);}
                else if(line.length()<240 && c>=32 && c<127)line.append((char)c);
                else throw new IOException();
            }
        }
    }
    boolean frame(int index,int key,int sign,String details)throws Exception{
        long start=dozor.Diagnostics.active()?System.currentTimeMillis():-1;
        boolean update=tile!=key || right!=sign || !geometry.equals(details);
        if(update){
            if(key<0 || key>0xffffff || sign< -1 || sign>255)throw new IOException();
            if(details.length()>178)throw new IOException();
            packet[0]=(byte)(sign<0?'T':'S');packet[1]=(byte)(key>>>16);packet[2]=(byte)(key>>>8);
            packet[3]=(byte)key;
            int offset=4;
            if(sign>=0)packet[offset++]=(byte)sign;
            packet[offset++]=(byte)details.length();
            for(int i=0;i<details.length();i++){
                int word=details.charAt(i);
                packet[offset++]=(byte)(word>>>8);packet[offset++]=(byte)word;
            }
            output.write(packet,0,offset);
            tile=key;right=sign;geometry=details;
        }else output.write('F');
        output.flush();
        for(int i=0;i<60;i++){
            drain();
            if(failed)return false;
            if(ack==index){
                if(start>=0){
                    long now=System.currentTimeMillis(),ms=Math.max(0,now-start);
                    if(update)changed++;else repeats++;
                    ackTotal+=ms;ackMax=Math.max(ackMax,ms);
                    if(ms>=100)slow++;
                    if(index==0)trace("stage=first_ack startupMs="+(now-started)+" ackMs="+ms);
                    if((changed+repeats)%50==0)stats();
                }
                return true;
            }
            if(exited(child)){drain();break;}
            Thread.sleep(10);
        }
        if(dozor.Diagnostics.active())trace("no_ack frame="+index);
        return false;
    }
    private void stats(){
        trace("stage=frames changed="+changed+" reuse="+repeats+" ackTotalMs="+ackTotal+
              " ackMaxMs="+ackMax+" slow100="+slow);
    }
    boolean finish(){
        if(dozor.Diagnostics.active() && changed+repeats>0)stats();
        boolean ok=false;
        try{
            if(child!=null){
                if(!exited(child)){output.write('Q');output.flush();}
                for(int i=0;i<40 && !exited(child);i++)Thread.sleep(10);
                drain();
                ok=exited(child) && child.exitValue()==0 && ended;
            }
        }catch(Throwable stopped){if(dozor.Diagnostics.active())trace("close="+stopped.getClass().getName());}
        finally{
            if(child!=null)closeProcess(child);
            if(file!=null && !(ok && keep(this)) && !file.delete())trace("cleanup_failed");
            file=null;
        }
        return ok;
    }
}
