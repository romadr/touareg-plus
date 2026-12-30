package dozor;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.*;
import java.util.function.BooleanSupplier;

/** Runs unchanged against host classes and the packaged Java 1.4 application. */
public class DiagRegression {
    public static final class MotionPacket {
        public int wheelAngle=-193;
        public float yawRate=-20.3f,longitudinalAcceleration=-0.48f,brakePressure=0;
        // A missing lateralAcceleration must not hide steering and yaw.
    }
    private static final long MIB=1024L*1024;
    private static void waitFor(BooleanSupplier condition)throws Exception{
        long until=System.nanoTime()+6000000000L;
        while(!condition.getAsBoolean()){
            if(System.nanoTime()>until)throw new AssertionError("diagnostics timeout");
            Thread.sleep(15);
        }
    }
    private static Thread worker(){
        for(Thread t:Thread.getAllStackTraces().keySet())
            if(t.isAlive() && t.getName().equals("TP diagnostics"))return t;
        return null;
    }
    private static boolean asleep(){
        Thread t=worker();
        return t!=null && t.getState()==Thread.State.TIMED_WAITING;
    }
    private static Path log(Path disk,int run){
        return disk.resolve("TouaregPlus/Logs/run-"+run+"/events.log");
    }
    private static String contents(Path log){
        try{return Files.readString(log);}catch(IOException e){return "";}
    }
    private static void resize(Path log,long size)throws IOException{
        Files.createDirectories(log.getParent());
        try(RandomAccessFile f=new RandomAccessFile(log.toFile(),"rw")){f.setLength(size);}
    }
    private static void stop(Diagnostics d)throws Exception{
        d.toggle();
        assert !Diagnostics.active() && !d.selected();
        waitFor(()->worker()==null);
    }
    private static void tail(Path p)throws Exception{
        Path usb=p.resolve("usb0"),one=log(usb,1),two=log(usb,2);
        Diagnostics d=new Diagnostics(p.toFile(),new String[]{usb.toString()});
        d.toggle();
        waitFor(DiagRegression::asleep);
        Files.createDirectory(usb);
        Thread.sleep(1300);
        assert !Diagnostics.active() && !Files.exists(one) : "sub-second search";
        waitFor(()->contents(one).contains("DZ1 heap freeKiB=") && asleep());
        assert contents(one).contains("TP25 carplay_config");
        assert !Diagnostics.replay();
        Diagnostics.replay("must_not_be_recorded");
        MotionPacket sample=new MotionPacket();
        Diagnostics.motion(1000,sample,15,4);
        Files.createFile(usb.resolve("TouaregPlus/replay.on"));
        assert !Diagnostics.replay();
        for(int i=0;i<256;i++)Diagnostics.event("DZ1 overflow");
        waitFor(()->contents(one).contains("DZ1 dropped count="));
        Diagnostics.event("DZ1 first_tail");
        d.toggle();
        assert !Diagnostics.active();
        Diagnostics.event("DZ1 off_gap");
        d.toggle();
        waitFor(()->contents(two).contains("TP25 carplay_config") && asleep());
        assert Diagnostics.replay();
        Diagnostics.replay("opt_in");
        Diagnostics.motion(1000,sample,15,4);
        sample.wheelAngle=187;sample.yawRate=20.1f;
        Diagnostics.motion(1199,sample,15,4);
        Diagnostics.motion(1200,sample,16,4);
        sample.wheelAngle=Integer.MIN_VALUE;sample.yawRate=Float.POSITIVE_INFINITY;
        Diagnostics.motion(1400,sample,16,4);
        Diagnostics.motion(1600,sample,-1,4);
        Diagnostics.event("DZ1 second_tail");
        d.toggle();
        assert !Diagnostics.active();
        Diagnostics.event("DZ1 off_gap");
        waitFor(()->worker()==null);
        assert contents(one).contains("DZ1 first_tail");
        assert !contents(one).contains("off_gap") && !contents(one).contains("second_tail");
        assert !contents(one).contains("must_not_be_recorded");
        assert !contents(one).contains("opt_in") && contents(two).contains("DZ1 replay opt_in");
        assert !contents(one).contains("steer_deg=");
        String motion=contents(two);
        assert motion.contains("motion t=1000 kmh=15.0 steer_deg=-193.0 yaw_dps=-20.3 ax_ms2=-0.48 ay_g=NaN brake_bar=0.0");
        assert motion.contains("motion t=1200 kmh=16.0 steer_deg=187.0 yaw_dps=20.1");
        assert motion.contains("motion t=1400 kmh=16.0 steer_deg=NaN yaw_dps=NaN");
        assert !motion.contains("motion t=1199") && !motion.contains("motion t=1600");
        assert contents(two).contains("DZ1 second_tail");
        assert !contents(two).contains("off_gap") && !contents(two).contains("first_tail");
    }
    private static void diskQuota(Path p,long spare)throws Exception{
        Path usb=p.resolve("usb0"),sd=Files.createDirectories(p.resolve("sda0"));
        Path old=log(usb,1),next=log(usb,2),backup=log(sd,1);
        resize(old,64*MIB-spare);
        Diagnostics d=new Diagnostics(p.toFile(),new String[]{usb.toString(),sd.toString()});
        d.toggle();
        waitFor(()->d.label().equals("Запись SD") && contents(backup).contains("carplay_config"));
        stop(d);
        assert Files.size(old)==64*MIB-spare;
        if(spare==0)assert !Files.exists(next);
        else {
            assert Files.size(next)<=spare;
            assert contents(next).endsWith("DZ1 start v1 seqNo=1\n") : "incomplete UTF-8 entry";
        }
    }
    private static void fileQuota(Path p)throws Exception{
        Path usb=Files.createDirectories(p.resolve("usb0")),file=log(usb,1);
        Diagnostics d=new Diagnostics(p.toFile(),new String[]{usb.toString()});
        d.toggle();
        waitFor(()->contents(file).contains("carplay_config") && asleep());
        long end=8*MIB-48;
        resize(file,end);
        Diagnostics.event("DZ1 проверка целой строки");
        waitFor(()->d.label().equals("Лимит журнала"));
        stop(d);
        assert Files.size(file)==end && !Files.exists(log(usb,2));
    }
    private static void sameSlot(Path p)throws Exception{
        // QNX can retain the mount directory while the SD is absent, or
        // remount the same path between two searches.
        Path slot=Files.createDirectories(p.resolve("sda0"));
        Path base=slot.resolve("TouaregPlus");
        Files.writeString(base,"not ready");
        Diagnostics d=new Diagnostics(p.toFile(),new String[]{slot.toString()});
        d.toggle();
        waitFor(()->d.label().equals("Сбой записи"));
        Thread original=worker();
        Files.move(base,p.resolve("old"));
        Files.createDirectory(base);
        Path marker=Files.createFile(base.resolve("replay.on"));
        Path one=log(slot,1),two=log(slot,2);
        waitFor(()->contents(one).contains("TP25 carplay_config") && asleep());
        assert Diagnostics.replay();
        // A write fails after a previously successful flush. Keep the
        // mount and run directories present throughout the fault.
        Path saved=Files.move(one,p.resolve("saved"));
        Files.createDirectory(one);
        Diagnostics.replay("discard_on_error");
        Diagnostics.event("DZ1 discard_on_error");
        waitFor(()->d.label().equals("Сбой записи") && !Diagnostics.active());
        Files.delete(marker);
        Files.delete(one);
        Files.move(saved,one);
        waitFor(()->contents(two).contains("TP25 carplay_config"));
        assert original==worker() && d.selected() && d.label().equals("Запись SD");
        assert !Diagnostics.replay() && !contents(two).contains("discard_on_error");
        assert contents(one).contains("replay enabled=1");
        stop(d);
        System.out.println("PASS transient mount and I/O errors, same-slot recovery, fresh replay consent, no reboot");
    }
    private static final class Mounted extends Diagnostics.MediaAccess {
        volatile boolean writable,allow;
        volatile int requests;
        boolean writable(java.io.File disk){return writable;}
        boolean request(java.io.File disk){
            requests++;
            writable=allow;
            return writable;
        }
    }
    private static void readOnlySlot(Path p)throws Exception{
        Path slot=Files.createDirectories(p.resolve("sda0")),dir=slot.resolve("TouaregPlus/Logs");
        Mounted access=new Mounted();
        Diagnostics d=new Diagnostics(p.toFile(),new String[]{slot.toString()},access);
        assert Diagnostics.MediaAccess.slot("/fs/sda0") && Diagnostics.MediaAccess.slot("/fs/sdb0");
        for(String bad:new String[]{"/","/mnt/app","/fs/sda0/..","/fs/sda1","/fs/usb0_0/test",slot.toString()})
            assert !Diagnostics.MediaAccess.slot(bad);
        d.toggle();
        waitFor(()->d.label().equals("Только чтение"));
        stop(d);
        assert !Files.exists(dir) && access.requests==0;
        Files.createDirectories(dir);
        for(String name:new String[]{"Meta","Mods","TouaregPlus.card","failsafe.sh","Recovery","TouaregPlusUpdate"}){
            Path marker=Files.createFile(slot.resolve(name));
            assert !Diagnostics.MediaAccess.prepared(slot.toFile());
            Files.delete(marker);
        }
        assert !new Diagnostics.MediaAccess().request(slot.toFile());
        d.toggle();
        waitFor(()->d.label().equals("Только чтение") && access.requests==1);
        assert !Diagnostics.active() && !Files.exists(log(slot,1));
        access.allow=true;
        waitFor(()->contents(log(slot,1)).contains("DZ1 media write_access=renewed"));
        assert access.requests==2 && !Diagnostics.replay() && d.label().equals("Запись SD");
        Thread same=worker();
        Path saved=Files.move(slot,p.resolve("removed"));
        waitFor(()->!Diagnostics.active());
        access.writable=false;
        Files.move(saved,slot);
        waitFor(()->contents(log(slot,2)).contains("DZ1 media write_access=renewed"));
        assert access.requests==3 && worker()==same && !Diagnostics.replay();
        stop(d);
        d.toggle();
        waitFor(()->contents(log(slot,3)).contains("DZ1 start"));
        stop(d);
        assert access.requests==3 && !contents(log(slot,3)).contains("write_access=renewed");
        System.out.println("PASS P2869 read-only SD, prepared media only, refused request, hot reinsertion, writable media unchanged");
    }
    private static void completedUpdate(Path p)throws Exception{
        Path slot=Files.createDirectories(p.resolve("sda0"));
        Path marker=Files.writeString(slot.resolve("TouaregPlus.card"),"10010\n");
        Files.createFile(slot.resolve("failsafe.sh"));
        Path status=Files.writeString(slot.resolve("TouaregPlus-status.txt"),"INSTALLED 10010 CARPLAY_CHECKED=OK\n");
        assert !Diagnostics.MediaAccess.completedUpdate(slot.toFile());
        Path latch=Files.createDirectories(slot.resolve("TouaregPlusUpdate/Started"));
        for(String bad:new String[]{"","WAITING_FOR_POST","UNKNOWN_INSTALLATION","INSTALLED 10009 x",
                                    "INSTALLED 10010","INSTALLED 10010 bad".repeat(20)}){
            Files.writeString(status,bad+"\n");
            assert !Diagnostics.MediaAccess.prepared(slot.toFile());
        }
        Mounted access=new Mounted();
        Diagnostics d=new Diagnostics(p.toFile(),new String[]{slot.toString()},access);
        Files.writeString(status,"WAITING_FOR_POST\n");
        access.writable=true;
        d.toggle();
        waitFor(DiagRegression::asleep);
        assert !Diagnostics.active() && !Files.exists(slot.resolve("TouaregPlus"));
        Files.writeString(status,"INSTALLED 10010 CARPLAY_CHECKED=OK WIRELESS_5F=VERIFIED\n");
        for(String folder:new String[]{"Meta","Data","Mods","Recovery","TPCheck","TouaregPlus-restored"}){
            Path f=Files.createDirectory(slot.resolve(folder));
            assert !Diagnostics.MediaAccess.completedUpdate(slot.toFile());
            Files.delete(f);
        }
        waitFor(()->contents(log(slot,1)).contains("DZ1 start"));
        assert !Diagnostics.replay() && d.label().equals("Запись SD");
        stop(d);
        Files.createFile(slot.resolve("TouaregPlus/replay.on"));
        Files.writeString(status,"ALREADY_INSTALLED\n");
        access.writable=false;access.allow=true;
        d.toggle();
        waitFor(()->contents(log(slot,2)).contains("DZ1 media write_access=renewed"));
        assert d.label().equals("Запись SD + GPS") && Diagnostics.replay() && access.requests==1;
        Diagnostics.replay("fix t=123 source=1 y=52.0 x=50.0");
        stop(d);
        assert contents(log(slot,2)).contains("DZ1 replay fix t=123");
        assert Files.exists(latch) && Files.readString(marker).equals("10010\n");
        assert Files.readString(status).equals("ALREADY_INSTALLED\n");
        System.out.println("PASS SD Update pending, failure, success, same version, unchanged latch, logs and opt-in GPS");
    }
    private static void fallback(Path p)throws Exception{
        Path slot=Files.createDirectories(p.resolve("sda0/TouaregPlus/Logs")).getParent().getParent();
        Path home=Files.createDirectory(p.resolve("headunit"));
        Path local=home.resolve("headunit.log"),older=home.resolve("headunit-previous.log");
        Files.createFile(slot.resolve("TouaregPlus/replay.on"));
        Files.createFile(home.resolve("diagnostics.on"));
        resize(local,500*1024);
        Files.writeString(local,"DZ1 previous_boot\n",StandardOpenOption.APPEND);
        Mounted access=new Mounted();
        Diagnostics d=new Diagnostics(home.toFile(),new String[]{slot.toString()},access,true);
        d.restore();
        waitFor(()->d.label().equals("В магнитолу") &&
            contents(local).contains("state=remount_refused"));
        assert Diagnostics.active() && !Diagnostics.replay() && !Files.exists(log(slot,1));
        assert Files.size(local)+Files.size(older)<=MIB;
        Diagnostics.replay("do_not_export");
        Diagnostics.event("DZ1 hud_drop");
        Thread same=worker();
        access.allow=true;
        Path run=log(slot,1).getParent();
        waitFor(()->contents(run.resolve("headunit.log")).contains("DZ1 hud_drop"));
        assert contents(run.resolve("headunit-previous.log")).contains("DZ1 previous_boot");
        assert !contents(run.resolve("headunit.log")).contains("do_not_export");
        assert worker()==same && Diagnostics.replay() && d.label().equals("Запись SD + GPS");
        stop(d);
        assert !Files.exists(local) && !Files.exists(older);
        assert contents(log(slot,1)).contains("DZ1 media write_access=renewed");
        System.out.println("PASS internal fallback rotation, no GPS, same-worker recovery and export to SD");
    }
    private static void numbering(Path p)throws Exception{
        Path usb=p.resolve("usb0"),old=log(usb,7),base=old.getParent().getParent();
        Files.createDirectories(old.getParent());
        Files.writeString(old,"old");
        Files.createFile(base.resolve("run-8"));
        for(String suffix:new String[]{"","notes","-3","0040","2147483648"})
            Files.createDirectory(base.resolve("run-"+suffix));
        Diagnostics d=new Diagnostics(p.toFile(),new String[]{usb.toString()});
        d.toggle();
        waitFor(()->contents(log(usb,9)).contains("DZ1 start v1"));
        stop(d);
        assert !Files.exists(log(usb,1).getParent()) && contents(old).equals("old");
        Files.createDirectory(log(usb,Integer.MAX_VALUE).getParent());
        Files.createDirectory(log(usb,1).getParent());
        d.toggle();
        waitFor(()->contents(log(usb,2)).contains("DZ1 start v1"));
        stop(d);
        assert !Files.exists(log(usb,1)) && contents(old).equals("old");
        System.out.println("PASS diagnostic run numbering with gaps, occupied names, malformed suffixes and wraparound");
    }
    private static void prediction(){
        for(int test=0;test<=10;test++){
            LiveFeed feed=new LiveFeed();
            LiveFeed.Fix f=new LiveFeed.Fix();
            feed.selector(1000,4);
            feed.direct(1000,1,52,50,11,1);
            feed.vehicle(1000,1,1,0,36,20,10);
            feed.vehicle(1200,1,1,0,36,60,12);
            feed.direct(1200,2,52,50,11,1);
            assert feed.take(1200,f)==1 && f.projected;
            Trajectory.Arc arc=new Trajectory.Arc();
            arc.project(30,1000,f);
            assert arc.approach(0,70,0,0,30)==1;
            arc.project(0,1000,f);
            assert arc.approach(0,70,0,0,0)==0; // close
            assert arc.approach(0,170,0,0,0)==-1;
            long t=1400;
            switch(test){
                case 0:feed.selector(t,2);break;
                case 1:feed.vehicle(t,1,1,0,36,Float.NaN,12);break;
                case 2:feed.vehicle(t,1,1,0,36,70,Float.POSITIVE_INFINITY);break;
                case 3:feed.vehicle(t,1,1,0,36,-80,10);break;
                case 4:feed.vehicle(t,1,1,0,55,80,10);break;
                case 5:feed.vehicle(t,1,1,0,0,80,10);break;
                case 6:t=1601;feed.vehicle(t,1,1,0,36,70,10);break;
                case 7:t=1551;break;
                case 8:t=1100;feed.vehicle(t,1,1,0,36,70,10);break;
                case 9:feed.selector(t,1);feed.selector(t,4);feed.vehicle(t,1,1,0,36,70,10);break;
                case 10:feed.vehicle(t,1,1,0,36);break;
            }
            feed.direct(t,3,52,50,11,1);
            if(test==8){
                assert feed.take(t,f)==0; // the GPS clock also needs a second fix
                feed.direct(t+1,4,52,50,11,1);
                t++;
            }
            assert feed.take(t,f)==1 && !f.projected:test;
        }
        System.out.println("PASS arc alignment, close range, stale fix, gear, clocks and invalid signals");
    }
    public static void main(String[] args)throws Exception{
        prediction();
        Path root=Files.createDirectories(Path.of(args[0],"diag-regression")).toRealPath();
        tail(root.resolve("tail"));
        sameSlot(root.resolve("remount"));
        readOnlySlot(root.resolve("readonly"));
        completedUpdate(root.resolve("update"));
        fallback(root.resolve("fallback"));
        numbering(root.resolve("numbering"));
        diskQuota(root.resolve("full"),0);
        diskQuota(root.resolve("almost-full"),48);
        fileQuota(root.resolve("file"));
        System.out.println("PASS delayed search, OFF drain, session isolation, SD fallback, disk and UTF-8 file limits");
    }
}
