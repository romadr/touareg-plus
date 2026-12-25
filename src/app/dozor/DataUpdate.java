package dozor;

import java.io.*;
import java.util.StringTokenizer;
import java.security.MessageDigest;

/** Release files are data only. The last rename makes the pair visible to Store. */
final class DataUpdate implements Runnable {
    interface Source { void get(String path,OutputStream out,Guard car,int limit) throws Exception; }
    interface Guard { void check() throws IOException; }
    static class Cancelled extends IOException {}
    static class NoRelease extends IOException {}
    static class Invalid extends IOException {}
    static class Disk extends IOException {}
    private final CameraApp app;
    volatile String label="SD / Интернет";
    private volatile boolean running,stopped;
    DataUpdate(CameraApp a){app=a;}
    synchronized void start(){
        if(running || stopped)return;
        running=true; label="Проверка…";
        Thread thread=new Thread(this,"TP data");
        thread.setDaemon(true);thread.setPriority(Thread.MIN_PRIORITY);thread.start();
    }
    void close(){stopped=true;}
    // Keep speed fresh while DNS, TLS or a disk operation is blocking the worker.
    private final class Parking implements Guard,Runnable {
        private final HudWatch.Park car;
        private volatile boolean done,unsafe;
        Parking(HudWatch.Park monitor){car=monitor;}
        public void check()throws IOException{
            if(unsafe || stopped || !car.ready()){unsafe=true;throw new Cancelled();}
        }
        public void run(){
            try{
                while(!done){
                    check();car.refreshSpeed();
                    Thread.sleep(200);
                }
            }catch(Exception e){unsafe=true;}
        }
    }
    String updateFrom(File[] slots,Source internet,Guard guard)throws Exception{
        guard.check();
        File file=SdUpdate.find(slots);
        if(file!=null){
            label="Чтение SD…";
            if(Diagnostics.active())Diagnostics.event("DZ1 update_source=SD");
            try{return SdUpdate.install(app,file,guard);}
            catch(LinkageError unsupported){throw new SdUpdate.BadCard();}
        }
        label="Загрузка…";
        if(Diagnostics.active())Diagnostics.event("DZ1 update_source=GitHub");
        return install(app,internet,guard);
    }
    public void run(){
        final HudWatch.Park car=new HudWatch.Park();
        Parking guard=new Parking(car);
        Thread monitor=new Thread(guard,"TP park");
        try{
            if(Diagnostics.active())Diagnostics.event("DZ1 update=start freeKiB="+CameraDB.available()/1024);
            car.open();
            for(int i=0;i<20 && !car.ready() && !stopped;i++){
                car.refreshSpeed();Thread.sleep(150);
            }
            guard.check();
            monitor.setDaemon(true);monitor.start();
            label=updateFrom(SdUpdate.slots(),new Github(),guard);
        } catch(Cancelled e){label="Нужна стоянка в P";}
          catch(SdUpdate.TwoCards e){label="Оставьте одну SD";}
          catch(SdUpdate.BadCard e){label="Проверьте ZIP на SD";}
          catch(NoRelease e){label="Нет выпуска";}
          catch(Invalid e){label="Ошибка проверки";}
          catch(Disk e){label="Проверьте память";}
          catch(LinkageError e){label="HTTPS недоступен";}
          catch(Exception e){label="Сбой обновления";}
        finally {
            if(Diagnostics.active())Diagnostics.event("DZ1 update="+label+" freeKiB="+CameraDB.available()/1024);
            guard.done=true;
            try{monitor.join(1000);}catch(InterruptedException ignored){}
            try{car.close();}finally{running=false;}
        }
    }
    static String hex(byte[] bytes){
        StringBuffer b=new StringBuffer();
        for(int i=0;i<bytes.length;i++){
            int n=bytes[i]&255;
            if(n<16)b.append('0');
            b.append(Integer.toHexString(n));
        }
        return b.toString();
    }
    static MessageDigest sha256(){
        try{return MessageDigest.getInstance("SHA-256");}
        catch(java.security.NoSuchAlgorithmException missing){return new MapSha256();}
    }
    static void download(Source src,String path,File f,final int len,String sha,Guard car)throws Exception{
        car.check();
        final MessageDigest md=sha256();
        final FileOutputStream out;
        try{out=new FileOutputStream(f);}catch(IOException e){throw new Disk();}
        try{
            src.get(path,new OutputStream(){
                int n;
                private final byte[] one=new byte[1];
                public void write(int v)throws IOException{one[0]=(byte)v;write(one,0,1);}
                public void write(byte[] b,int off,int size)throws IOException{
                    if(size>len-n)throw new Invalid();
                    try{out.write(b,off,size);}catch(IOException e){throw new Disk();}
                    md.update(b,off,size);n+=size;
                }
            },car,len);
            out.getFD().sync();
        }finally{out.close();}
        if(f.length()!=len || !hex(md.digest()).equals(sha))throw new Invalid();
    }
    static String record(String stamp,int count){
        return stamp.substring(6,8)+"."+stamp.substring(4,6)+"."+stamp.substring(0,4)+" · "+count;
    }
    // Only the update worker writes this directory. The downloaded pair has
    // passed SHA, CRC and record validation. A same-name target here failed
    // strict validation or lacks its index. The final rename publishes the pair.
    static void promote(CameraDB next,File dir,Guard guard)throws IOException{
        File data=next.file(),idx=new File(data+".idx");
        File target=new File(dir,data.getName()),index=new File(target+".idx");
        guard.check();
        if(target.exists() && (!target.isFile() || !target.delete()))throw new Disk();
        if(index.exists() && (!index.isFile() || !index.delete()))throw new Disk();
        if(!idx.renameTo(index))throw new Disk();
        boolean moved=false;
        try{
            guard.check();
            moved=data.renameTo(target);
            if(!moved)throw new Disk();
        }finally{if(!moved)index.delete();}
        next.movedTo(target);
    }
    private static void clearPending(File tmp,Guard guard)throws IOException{
        File[] files=tmp.listFiles();
        if(files==null)throw new Disk();
        for(int i=0;i<files.length;i++){
            File f=files[i];
            String n=f.getName();
            if(n.endsWith(".idx"))n=n.substring(0,n.length()-4);
            if(Store.owned(n) && f.isFile()){
                guard.check();
                if(!f.delete())throw new Disk();
            }
        }
    }
    static String install(CameraApp app,Source src,Guard car)throws Exception{
        car.check();
        ByteArrayOutputStream text=new ByteArrayOutputStream();
        src.get("latest/download/ru-tpr1.manifest",text,car,512);
        StringTokenizer parts=new StringTokenizer(text.toString("US-ASCII"));
        if(parts.countTokens()!=8 || !"TPR1".equals(parts.nextToken()))throw new Invalid();
        String tag=parts.nextToken(), name=parts.nextToken();
        int count=Integer.parseInt(parts.nextToken()), len=Integer.parseInt(parts.nextToken());
        String hash=parts.nextToken();
        int ilen=Integer.parseInt(parts.nextToken());
        String ihash=parts.nextToken();
        if(name.length()!=31 || len<56 || len>16777216 || count<1 || 24L+32L*count!=len ||
           ilen!=32+9*((len-24+4095)/4096) || hash.length()!=64 || ihash.length()!=64)throw new Invalid();
        String stamp=name.substring(3,15);
        for(int i=0;i<12;i++)if(stamp.charAt(i)<'0'||stamp.charAt(i)>'9')throw new Invalid();
        if(!Store.owned(name) || !tag.equals("ru-"+stamp+name.substring(24,27)))throw new Invalid();
        File dir=app.updates;
        if(!dir.isDirectory() && !dir.mkdirs())throw new Disk();
        CameraDB active=app.installed(name,car);
        if(active!=null){
            car.check();
            String local=active.file().getName();
            if(local.equals(name) && active.count!=count)throw new Invalid();
            if(active.file().getParentFile().equals(dir))app.prune(active.file(),car);
            return record(local.substring(3,15),active.count);
        }
        File tmp=new File(dir,"pending");
        if(!tmp.isDirectory() && !tmp.mkdir())throw new Disk();
        clearPending(tmp,car);
        File data=new File(tmp,name), idx=new File(tmp,name+".idx");
        String prefix="download/"+tag+"/"+name;
        try{
            download(src,prefix,data,len,hash,car);
            download(src,prefix+".idx",idx,ilen,ihash,car);
            car.check();
            CameraDB verified;
            try{verified=new CameraDB(data,new CameraDB.Load(car),false);}
            catch(Cancelled stopped){throw stopped;}
            catch(IOException bad){throw new Invalid();}
            if(!verified.indexed || verified.count!=count ||
               !String.valueOf(verified.date).equals(stamp.substring(0,8)) || verified.build!=verified.date)throw new Invalid();
            if(Diagnostics.active())Diagnostics.event("DZ1 update=verified freeKiB="+CameraDB.available()/1024);
            app.activate(verified,car);
            app.prune(verified.file(),car);
            return record(stamp,count);
        }finally{data.delete();idx.delete();tmp.delete();}
    }
}
