package dozor;

import java.io.*;

/** No diagnostic thread or filesystem polling when disabled.
 * One bounded event queue. Disk I/O stays off the application and video threads. */
public final class Diagnostics {
    private static volatile Session writer;
    private static volatile int sessionNumber;
    public static int sessionNumber(){return sessionNumber;}
    private static final String[] MOUNTS={"/fs/usb0_0","/fs/usb1_0","/fs/sda0","/fs/sdb0"};
    private static final long FILE_LIMIT=8L*1024*1024, DISK_LIMIT=64L*1024*1024;
    private static final int SEARCH_MS=3000, FLUSH_MS=900;
    private final File preference;
    private final String[] mounts;
    private final MediaAccess access;
    private volatile String status="Выкл.";
    private volatile int generation;
    private volatile boolean selected;
    private boolean running;
    private Session current;
    Diagnostics(File folder){this(folder,MOUNTS);}
    Diagnostics(File folder,String[] devices){
        this(folder,devices,new MediaAccess());
    }
    Diagnostics(File folder,String[] devices,MediaAccess policy){
        preference=new File(folder,"diagnostics.on");mounts=devices;access=policy;
    }
    // P2869 /etc/mcd.mnt normally mounts FAT media read-only. ModKit requests
    // write access once at startup, which does not cover later insertions.
    static class MediaAccess {
        boolean writable(File disk){return disk.canWrite();}
        static boolean slot(String path){
            for(int i=0;i<MOUNTS.length;i++)if(MOUNTS[i].equals(path))return true;
            return false;
        }
        // Started is set even on a failed update. Require the final result
        // before opening a log. The installer remains responsible for its latch.
        private static String line(File disk,String name,int limit)throws IOException{
            File f=new File(disk,name);
            if(!f.isFile() || !f.getCanonicalPath().equals(f.getAbsolutePath()) ||
               f.length()>limit)return "";
            InputStream in=new BufferedInputStream(new FileInputStream(f),limit);
            try{
                StringBuffer value=new StringBuffer();
                for(int i=0;i<limit;i++){
                    int c=in.read();
                    if(c=='\n')return value.toString();
                    if(c<32 || c>126)return "";
                    value.append((char)c);
                }
                return "";
            }finally{in.close();}
        }
        static boolean completedUpdate(File disk)throws IOException{
            File latch=new File(disk,"TouaregPlusUpdate/Started");
            if(!latch.isDirectory() || !latch.getCanonicalPath().equals(latch.getAbsolutePath()) ||
               !new File(disk,"failsafe.sh").isFile())return false;
            String[] exclude={"Meta","Data","Mods","Recovery","TPCheck","TouaregPlus-restored"};
            for(int i=0;i<exclude.length;i++)if(new File(disk,exclude[i]).exists())return false;
            String version=line(disk,"TouaregPlus.card",16);
            if(version.length()!=5 || version.charAt(0)!='1')return false;
            for(int i=1;i<version.length();i++)
                if(version.charAt(i)<'0'||version.charAt(i)>'9')return false;
            String status=line(disk,"TouaregPlus-status.txt",256);
            return status.equals("ALREADY_INSTALLED") || status.startsWith("INSTALLED "+version+" ");
        }
        static boolean updateMedia(File disk){
            return new File(disk,"TouaregPlus.card").exists() ||
                   new File(disk,"TouaregPlusUpdate").exists();
        }
        static boolean prepared(File disk)throws IOException{
            if(updateMedia(disk))return completedUpdate(disk);
            File base=new File(disk,"TouaregPlus/Logs");
            if(!base.isDirectory() || !base.getCanonicalPath().equals(base.getAbsolutePath()))return false;
            String[] exclude={"Meta","Mods","failsafe.sh","Recovery"};
            for(int i=0;i<exclude.length;i++)if(new File(disk,exclude[i]).exists())return false;
            return true;
        }
        boolean request(File disk)throws IOException,InterruptedException{
            String path=disk.getAbsolutePath();
            if(!slot(path) || !path.equals(disk.getCanonicalPath()) || !prepared(disk))return false;
            // Same temporary mount option as the stock SD trace utility.
            // No shell, commands from removable media or persistent settings.
            Process p=Runtime.getRuntime().exec(new String[]{"/bin/mount","-uw",path});
            try{
                for(int i=0;i<50;i++){
                    try{return p.exitValue()==0;}
                    catch(IllegalThreadStateException busy){Thread.sleep(30);}
                }
                p.destroy();
                return false;
            }finally{
                try{p.getOutputStream().close();}catch(IOException ignored){}
                try{p.getInputStream().close();}catch(IOException ignored){}
                try{p.getErrorStream().close();}catch(IOException ignored){}
            }
        }
    }
    static File preferences(File home){
        File app=new File("/mnt/ota/app");
        return new File(home.equals(Resident.HOME)&&app.isDirectory()?app:home,"touareg-radar");
    }
    synchronized void restore(){if(preference.isFile()&&!selected)begin();}
    boolean selected(){return selected;}
    String label(){return status;}
    public static boolean active(){return writer!=null;}
    private void begin(){
        selected=true;status="Ждём USB/SD";
        if(!running)startWorker();
    }
    private void startWorker(){
        final int id=++generation;
        Thread t=new Thread(new Runnable(){public void run(){
            try{runSession(id);}
            catch(InterruptedException stopped){Thread.currentThread().interrupt();}
            finally{finished(id);}
        }},"TP diagnostics");
        t.setDaemon(true);t.setPriority(Thread.MIN_PRIORITY);t.start();running=true;
    }
    private synchronized void finished(int id){
        running=false;
        // A quick OFF/ON waits for the last write on the old disk, never on the UI.
        if(selected && id!=generation)startWorker();
    }
    synchronized void toggle(){
        try{
            if(selected){
                if(preference.exists()&&!preference.delete())throw new IOException();
                stop();
            }else{
                File p=preference.getParentFile();
                if(!p.isDirectory()&&!p.mkdirs())throw new IOException();
                if(!preference.isFile()&&!preference.createNewFile())throw new IOException();
                begin();
            }
        }catch(Exception e){status="Ошибка настройки";}
    }
    synchronized void stop(){
        detach();selected=false;generation++;status="Выкл.";notifyAll();
    }
    private synchronized void detach(){
        if(writer==current)writer=null;
        current=null;
    }
    public static void event(String msg){
        Session s=writer;
        if(s==null || msg==null || msg.length()>512)return;
        // Never export arbitrary legacy C11 log messages or raw route data.
        if(msg.startsWith("DZ1 ") || msg.startsWith("TP25 "))s.add(msg);
    }
    // A replay file requires BOTH the UI switch and a deliberate marker on
    // this exact volume. Do not leak a queued location to a new session.
    static boolean replay(){Session s=writer;return s!=null && s.replay;}
    static void replay(String detail){
        Session s=writer;
        if(s!=null && s.replay && detail.length()<=460)s.add("DZ1 replay "+detail);
    }
    // P2869 exposes these optional fields on the existing speed callback.
    // Sample the same packet, never a remembered steering value. Only cache
    // field handles, since VW can reuse the object between callbacks.
    static void motion(long now,Object sample,double kmh,int lever){
        Session s=writer;
        if(s!=null && s.replay && sample!=null && kmh>=0 && kmh<=300)
            s.motion(now,sample,kmh,lever);
    }
    private static final class Full extends IOException {}
    private static final class CannotCreateRun extends IOException {}
    private static final class Session {
        final File log;
        final boolean replay;
        final long limit;
        private final String[] lines=new String[64];
        private int count;
        private long sequence,lost;
        private boolean flushed;
        private long motionAt=-1;
        private MotionFields sensors;
        Session(File file,long available,boolean enabled){
            log=file;limit=Math.min(FILE_LIMIT,available);replay=enabled;
        }
        synchronized void motion(long now,Object sample,double kmh,int lever){
            if(writer!=this || LiveFeed.fresh(now,motionAt,199))return;
            motionAt=now;
            if(sensors==null)sensors=new MotionFields(sample.getClass(),true);
            add(sensors.line(now,sample,kmh,lever));
        }
        synchronized void add(String msg){
            if(writer!=this)return;
            long order=++sequence;
            if(count==lines.length){lost++;return;}
            lines[count++]=System.currentTimeMillis()+" "+msg+" seqNo="+order;
        }
        // Never materialize the whole queue as both UTF-16 and UTF-8.
        // The worker is the only consumer. Producers never wait for disk I/O.
        private final String[] batch=new String[65];
        private final byte[] buffer=new byte[4096];
        private synchronized int take(){
            int n=count;
            for(int i=0;i<n;i++){batch[i]=lines[i];lines[i]=null;}
            if(lost>0){
                batch[n++]=System.currentTimeMillis()+" DZ1 dropped count="+lost+" through="+sequence;
                lost=0;
            }
            count=0;
            return n;
        }
        void flush()throws IOException{
            int n=take();
            if(n==0)return;
            if(!log.getAbsolutePath().equals(log.getCanonicalPath()))throw new IOException();
            if(flushed && !log.isFile())throw new IOException();
            if(replay){
                File marker=new File(log.getParentFile().getParentFile().getParentFile(),"replay.on");
                if(!marker.isFile() || !marker.getCanonicalPath().equals(marker.getAbsolutePath()))throw new IOException();
            }
            long remaining=limit-log.length();
            if(remaining<=0)throw new Full();
            FileOutputStream out=new FileOutputStream(log,true);
            try{
                int used=0;
                for(int i=0;i<n;i++){
                    byte[] line=batch[i].getBytes("UTF-8");
                    batch[i]=null;
                    if(line.length+1>remaining){
                        if(used>0)out.write(buffer,0,used);
                        throw new Full();
                    }
                    if(used+line.length+1>buffer.length){out.write(buffer,0,used);used=0;}
                    System.arraycopy(line,0,buffer,used,line.length);
                    used+=line.length;
                    buffer[used++]=10;
                    remaining-=line.length+1;
                }
                if(used>0)out.write(buffer,0,used);
                if(remaining==0)throw new Full();
            }finally{out.close();}
            flushed=true;
        }
    }
    private Session session(File disk)throws IOException{
        File base=new File(disk,"TouaregPlus/Logs");
        if(!base.getCanonicalPath().equals(base.getAbsolutePath()))throw new IOException();
        if(!base.isDirectory()&&!base.mkdirs()&&!base.isDirectory()){
            if(!base.exists() && MediaAccess.updateMedia(disk))throw new CannotCreateRun();
            throw new IOException();
        }
        File marker=new File(base.getParentFile(),"replay.on");
        boolean replay=marker.isFile() && marker.getCanonicalPath().equals(marker.getAbsolutePath());
        String[] files=base.list();
        if(files==null)throw new IOException();
        long available=DISK_LIMIT;
        int last=0;
        for(int i=0;i<files.length;i++)if(files[i].startsWith("run-")){
            available-=new File(new File(base,files[i]),"events.log").length();
            if(available<=0)throw new IOException();
            String number=files[i].substring(4);
            if(number.length()==0 || number.charAt(0)<'1' || number.charAt(0)>'9')continue;
            try{last=Math.max(last,Integer.parseInt(number));}
            catch(NumberFormatException ignored){}
        }
        // A normal start needs one mkdir. Skip occupied names after integer
        // wraparound or if another writer claimed the name after list().
        for(int i=0;i<=files.length+1;i++){
            last=last==Integer.MAX_VALUE?1:last+1;
            File run=new File(base,"run-"+last);
            if(run.mkdir())return new Session(new File(run,"events.log"),available,replay);
            if(!run.exists())throw new CannotCreateRun();
        }
        throw new IOException();
    }
    private boolean valid(int id){return selected&&generation==id;}
    private synchronized void pause(int id,int ms)throws InterruptedException{if(valid(id))wait(ms);}
    private void record(int id,File disk,Session s,boolean reopened)throws IOException,InterruptedException{
        synchronized(this){
            if(!valid(id))return;
            sessionNumber++;current=s;writer=s;
            status=disk.getName().startsWith("usb")?"Запись USB":"Запись SD";
            event("DZ1 start v1");
            if(reopened)event("DZ1 media write_access=renewed");
            if(s.replay){status+=" + GPS";event("DZ1 replay enabled=1");}
        }
        try{
            DisplayCheck.report();
            Runtime rt=Runtime.getRuntime();
            long limit=rt.maxMemory();
            event("DZ1 heap freeKiB="+CameraDB.available()/1024+" totalKiB="+rt.totalMemory()/1024+
                " maxKiB="+(limit>0?String.valueOf(limit/1024):"unknown"));
            while(s.log.getParentFile().isDirectory()){
                // OFF detaches the queue immediately. Drain accepted events once
                // more even if the request arrived during a previous write.
                boolean last=!valid(id);
                s.flush();
                if(last)return;
                pause(id,FLUSH_MS);
            }
        }finally{detach();}
    }
    private void runSession(int id)throws InterruptedException{
        // A QNX mount path can stay present across a pull/reinsert. Only
        // a quota stop is tied to a file. I/O errors always get a new probe.
        File[] full=new File[mounts.length];
        int[] failures=new int[mounts.length],skip=new int[mounts.length];
        while(valid(id)){
            boolean error=false,readOnly=false;
            for(int i=0;i<mounts.length && valid(id);i++){
                File disk=new File(mounts[i]);
                Session s=null;
                try{
                    if(!disk.isDirectory()){
                        full[i]=null;failures[i]=skip[i]=0;continue;
                    }
                    if(MediaAccess.updateMedia(disk) && !MediaAccess.completedUpdate(disk))continue;
                    if(full[i]!=null && full[i].isFile()){error=true;continue;}
                    full[i]=null;
                    if(skip[i]>0){skip[i]--;error=true;continue;}
                    if(access.writable(disk)){
                        try{s=session(disk);}
                        catch(CannotCreateRun denied){/* FAT mode bits can still say writable. */}
                    }
                    boolean reopened=s==null;
                    if(reopened){
                        if(!valid(id))return;
                        if(!MediaAccess.prepared(disk)){readOnly=true;continue;}
                        if(!access.request(disk)){readOnly=true;throw new IOException();}
                        if(!valid(id))return;
                        if(!MediaAccess.prepared(disk))throw new IOException();
                        s=session(disk);
                    }
                    record(id,disk,s,reopened);
                    failures[i]=skip[i]=0;
                }catch(Full limit){
                    full[i]=s.log;error=true;
                }catch(IOException bad){
                    if(s!=null && s.flushed)failures[i]=0;
                    // Retry after 3, 6, 12, then 24 seconds. A bad disk
                    // must not starve other slots or spin on an I/O fault.
                    skip[i]=(1<<failures[i])-1;
                    if(failures[i]<3)failures[i]++;
                    error=true;
                }catch(SecurityException denied){error=true;}
            }
            synchronized(this){if(valid(id))status=readOnly?"Только чтение":error?"Сбой записи":"Ждём USB/SD";}
            pause(id,SEARCH_MS);
        }
    }
}
