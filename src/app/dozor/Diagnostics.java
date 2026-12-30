package dozor;

import java.io.*;

/** No diagnostic thread or filesystem polling when disabled.
 * One bounded event queue. Disk I/O stays off the application and video threads. */
public final class Diagnostics {
    private static volatile Session writer;
    private static volatile int sessionNumber;
    public static int sessionNumber(){return sessionNumber;}
    private static final String[] MOUNTS={"/fs/sda0","/fs/sdb0","/fs/usb0_0","/fs/usb1_0"};
    private static final long FILE_LIMIT=8L*1024*1024, DISK_LIMIT=64L*1024*1024;
    private static final int LOCAL_LIMIT=512*1024;
    private static final int SEARCH_MS=3000, FLUSH_MS=900;
    private final File preference;
    private final String[] mounts;
    private final MediaAccess access;
    private final boolean fallback;
    private volatile String status="Выкл.";
    private volatile int generation;
    private volatile boolean selected;
    private boolean running;
    private Session current;
    Diagnostics(File folder){this(folder,MOUNTS,new MediaAccess(),true);}
    Diagnostics(File folder,String[] devices){
        this(folder,devices,new MediaAccess());
    }
    Diagnostics(File folder,String[] devices,MediaAccess policy){
        this(folder,devices,policy,false);
    }
    Diagnostics(File folder,String[] devices,MediaAccess policy,boolean saveLocally){
        preference=new File(folder,"diagnostics.on");mounts=devices;access=policy;fallback=saveLocally;
    }
    // P2869 /etc/mcd.mnt normally mounts FAT media read-only. ModKit requests
    // write access once at startup, which does not cover later insertions.
    static class MediaAccess {
        private static final String[] MOUNT_TOOLS={"/proc/boot/mount","/bin/mount",
            "/usr/bin/mount","/mnt/app/armle/bin/mount","/mnt/app/armle/usr/bin/mount"};
        String failure="remount_refused";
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
            String tool=null;
            for(int i=0;i<MOUNT_TOOLS.length;i++){
                if(new File(MOUNT_TOOLS[i]).isFile()){tool=MOUNT_TOOLS[i];break;}
            }
            if(tool==null){failure="mount_missing";return false;}
            Process p=Runtime.getRuntime().exec(new String[]{tool,"-uw",path});
            boolean exited=false;
            try{
                for(int i=0;i<50;i++){
                    try{
                        int rc=p.exitValue();
                        exited=true;
                        if(rc!=0)failure="mount_rc_"+rc;
                        return rc==0;
                    }
                    catch(IllegalThreadStateException busy){Thread.sleep(30);}
                }
                failure="mount_timeout";
                return false;
            }finally{
                if(!exited)p.destroy();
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
        final File older;
        final boolean replay;
        long limit;
        private final String[] lines=new String[64];
        private int count;
        private long sequence,lost;
        private boolean flushed;
        private long motionAt=-1;
        private MotionFields sensors;
        Session(File file,long available,boolean enabled){
            log=file;limit=Math.min(FILE_LIMIT,available);replay=enabled;older=null;
        }
        Session(File folder){
            log=new File(folder,"headunit.log");older=new File(folder,"headunit-previous.log");
            limit=LOCAL_LIMIT;replay=false;
        }
        synchronized void motion(long now,Object sample,double kmh,int lever){
            if(writer!=this || LiveFeed.fresh(now,motionAt,199))return;
            motionAt=now;
            if(sensors==null)sensors=new MotionFields(sample.getClass(),true);
            add(sensors.line(now,sample,kmh,lever));
        }
        synchronized void add(String msg){
            if(writer!=this)return;
            append(msg);
        }
        private void append(String msg){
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
            // Up to 64 UTF-8 events and one overflow notice per batch.
            if(older!=null && limit-log.length()<64*(576*3+1)+128){
                if(!direct(older) || older.exists() && !older.delete() || !log.renameTo(older))
                    throw new IOException();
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
    private static boolean direct(File f)throws IOException{
        return f.getAbsolutePath().equals(f.getCanonicalPath());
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
            File run=new File(base,files[i]);
            available-=new File(run,"events.log").length()+new File(run,"headunit.log").length()+
                new File(run,"headunit-previous.log").length();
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
            if(run.mkdir()){
                File log=new File(run,"events.log");
                try{if(log.createNewFile())return new Session(log,available,replay);}
                catch(IOException denied){}
                run.delete();
                throw new CannotCreateRun();
            }
            if(!run.exists())throw new CannotCreateRun();
        }
        throw new IOException();
    }
    private boolean valid(int id){return selected&&generation==id;}
    private synchronized void pause(int id,int ms)throws InterruptedException{if(valid(id))wait(ms);}
    private boolean publish(int id,Session s,String label,boolean reopened)throws IOException{
        s.append("DZ1 start v1");
        if(reopened)s.append("DZ1 media write_access=renewed");
        if(s.older!=null)s.append("DZ1 media storage=headunit");
        if(s.replay)s.append("DZ1 replay enabled=1");
        s.flush();
        synchronized(this){
            if(!valid(id))return false;
            sessionNumber++;current=s;writer=s;
            status=s.replay?label+" + GPS":label;
        }
        DisplayCheck.report();
        Runtime rt=Runtime.getRuntime();
        long limit=rt.maxMemory();
        event("DZ1 heap freeKiB="+CameraDB.available()/1024+" totalKiB="+rt.totalMemory()/1024+
            " maxKiB="+(limit>0?String.valueOf(limit/1024):"unknown"));
        return true;
    }
    private void record(int id,File disk,Session s,boolean reopened)throws IOException,InterruptedException{
        try{
            if(!publish(id,s,disk.getName().startsWith("usb")?"Запись USB":"Запись SD",reopened))return;
            if(fallback){
                Session local=new Session(preference.getParentFile());
                File run=s.log.getParentFile();
                try{
                    long room=s.limit-s.log.length();
                    s.limit-=export(local.older,run,room);
                    s.limit-=export(local.log,run,s.limit-s.log.length());
                }catch(IOException failed){event("DZ1 media export=failed");}
            }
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
    private static long export(File from,File run,long available)throws IOException{
        if(!direct(from) || !from.isFile())return 0;
        long size=from.length();
        if(size<=0 || size>LOCAL_LIMIT || size>available)return 0;
        File to=new File(run,from.getName());
        File temp=new File(run,"headunit.tmp");
        if(!direct(to) || !direct(temp) || !temp.createNewFile())throw new IOException();
        try{
            InputStream in=new FileInputStream(from);
            try{
                FileOutputStream out=new FileOutputStream(temp);
                try{
                    byte[] bytes=new byte[4096];
                    for(long left=size;left>0;){
                        int n=in.read(bytes,0,(int)Math.min(left,bytes.length));
                        if(n<0)throw new IOException();
                        out.write(bytes,0,n);
                        left-=n;
                    }
                    out.getFD().sync();
                }finally{out.close();}
            }finally{in.close();}
            if(!temp.renameTo(to))throw new IOException();
            from.delete();
            return size;
        }finally{temp.delete();}
    }
    private Session saveLocally(int id,Session local,String label,String[] issues,String[] reported)throws IOException{
        if(!valid(id))return null;
        if(local==null){
            local=new Session(preference.getParentFile());
            if(!publish(id,local,label,false))return null;
            for(int i=0;i<reported.length;i++)reported[i]=null;
        }
        for(int i=0;i<mounts.length;i++){
            if(!issues[i].equals(reported[i])){
                event("DZ1 media slot="+new File(mounts[i]).getName()+" state="+issues[i]);
                reported[i]=issues[i];
            }
        }
        local.flush();
        return local;
    }
    private void runSession(int id)throws InterruptedException{
        // A QNX mount path can stay present across a pull/reinsert. Only
        // a quota stop is tied to a file. I/O errors always get a new probe.
        File[] full=new File[mounts.length];
        int[] failures=new int[mounts.length],skip=new int[mounts.length];
        String[] issues=new String[mounts.length],reported=new String[mounts.length];
        Session local=null;
        try{
            while(valid(id)){
                for(int i=0;i<mounts.length && valid(id);i++){
                    File disk=new File(mounts[i]);
                    Session s=null;
                    try{
                        if(!disk.isDirectory()){
                            issues[i]="missing";full[i]=null;failures[i]=skip[i]=0;continue;
                        }
                        boolean update=MediaAccess.updateMedia(disk);
                        if(update && !MediaAccess.completedUpdate(disk)){
                            issues[i]="update_pending";continue;
                        }
                        // A mount directory can exist without a card. Require explicit
                        // preparation before writing to any physical slot.
                        if(!update && MediaAccess.slot(disk.getAbsolutePath()) && !MediaAccess.prepared(disk)){
                            issues[i]="unprepared";continue;
                        }
                        if(full[i]!=null && full[i].isFile()){issues[i]="quota";continue;}
                        full[i]=null;
                        if(skip[i]>0){skip[i]--;continue;}
                        issues[i]="write_error";
                        if(access.writable(disk)){
                            try{s=session(disk);}
                            catch(CannotCreateRun denied){/* FAT mode bits can still say writable. */}
                        }
                        boolean reopened=s==null;
                        if(reopened){
                            if(!valid(id))return;
                            if(!MediaAccess.prepared(disk)){issues[i]="read_only";continue;}
                            issues[i]="mount_error";
                            if(!access.request(disk)){issues[i]=access.failure;throw new IOException();}
                            issues[i]="read_only";
                            if(!valid(id))return;
                            if(!MediaAccess.prepared(disk))throw new IOException();
                            s=session(disk);
                        }
                        if(local!=null){
                            detach();
                            try{local.flush();}catch(IOException ignored){}
                            local=null;
                        }
                        issues[i]="write_error";
                        record(id,disk,s,reopened);
                        issues[i]="missing";failures[i]=skip[i]=0;
                    }catch(Full limit){
                        full[i]=s.log;issues[i]="quota";
                    }catch(IOException bad){
                        if(issues[i]==null || issues[i].equals("missing"))issues[i]="write_error";
                        if(s!=null && s.flushed)failures[i]=0;
                        skip[i]=(1<<failures[i])-1;
                        if(failures[i]<3)failures[i]++;
                    }catch(SecurityException denied){issues[i]="write_error";}
                }
                if(!valid(id))return;
                String label=mediaLabel(issues);
                if(fallback)try{
                    label="В магнитолу";
                    local=saveLocally(id,local,label,issues,reported);
                }catch(IOException bad){detach();local=null;label=mediaLabel(issues);}
                catch(SecurityException denied){detach();local=null;label=mediaLabel(issues);}
                synchronized(this){if(valid(id))status=label;}
                pause(id,SEARCH_MS);
            }
        }finally{
            detach();
            if(local!=null)try{local.flush();}catch(IOException ignored){}
        }
    }
    private static String mediaLabel(String[] issues){
        boolean error=false,pending=false,full=false;
        for(int i=0;i<issues.length;i++){
            String state=issues[i];
            if(state.startsWith("mount_") || state.equals("remount_refused") || state.equals("read_only"))
                return "Только чтение";
            if(state.equals("update_pending"))pending=true;
            else if(state.equals("quota"))full=true;
            else if(state.equals("write_error"))error=true;
        }
        return error?"Сбой записи":full?"Лимит журнала":pending?"Ждём обновление":"Ждём USB/SD";
    }
}
