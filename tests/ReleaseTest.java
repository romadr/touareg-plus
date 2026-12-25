package dozor;

import java.io.*;
import java.nio.file.*;
import java.util.function.BooleanSupplier;

public class ReleaseTest {
    static final CameraApp.Output SILENT=new Silent();
    static class Silent implements CameraApp.Output{
        boolean fail;
        public void show(Detector.Event e){if(fail)throw new IllegalStateException("HUD");}
        public void settingsChanged(){}
        public void play(String clips,int volume,long now){}
        public void stop(){}
        public long sinceLastClip(long now){return 0;}
        public boolean playing(){return false;}
    }
    static final DataUpdate.Guard SAFE=()->{};
    static class Remote implements DataUpdate.Source{
        Path root;String fault;int gets;boolean moving;
        Remote(Path p,String f){root=p;fault=f;}
        public void get(String path,OutputStream out,DataUpdate.Guard g,int limit)throws Exception{
            gets++;g.check();
            if(fault.equals("404"))throw new DataUpdate.NoRelease();
            boolean manifest=path.endsWith("manifest"),idx=path.endsWith("idx");
            String name=path.substring(path.lastIndexOf('/')+1);
            if(manifest)assert path.equals("latest/download/ru-tpr1.manifest");
            else assert path.equals("download/ru-"+name.substring(3,15)+name.substring(24,27)+"/"+name);
            byte[] data=Files.readAllBytes(root.resolve(name));
            assert manifest?data.length<limit:data.length==limit;
            if(manifest&&fault.equals("path"))data=new String(data,"US-ASCII").replace("tp-","../").getBytes("US-ASCII");
            if(idx&&fault.equals("idx") || !manifest&&!idx&&fault.equals("sha"))data[data.length-1]^=1;
            if(idx&&fault.equals("drop"))throw new EOFException();
            if(idx&&fault.equals("moving"))moving=true;
            out.write(data,0,data.length-(idx&&fault.equals("short")?1:0));
            if(idx&&fault.equals("long"))out.write(0);
        }
    }
    static void waitFor(BooleanSupplier condition)throws Exception{
        long until=System.nanoTime()+4500000000L;
        while(!condition.getAsBoolean()){
            if(System.nanoTime()>until)throw new AssertionError("diagnostic state timeout");
            Thread.sleep(25);
        }
    }
    static String contents(Path path){
        try{return Files.readString(path);}catch(IOException e){return "";}
    }
    static void diagnostics(Path p)throws Exception{
        Path disk=p.resolve("usb0_0"),base=disk.resolve("TouaregPlus/Logs");
        String[] devices={disk.toString()};
        Files.createDirectories(disk.resolve("YandexDiag"));
        Diagnostics d=new Diagnostics(p.toFile(),devices);
        d.restore();
        for(int i=0;i<10000;i++)Diagnostics.event("DZ1 off");
        assert !d.selected()&&!Diagnostics.active()&&!Files.exists(base);
        Files.move(disk,p.resolve("empty"));
        d.toggle();Diagnostics.event("DZ1 waiting");assert d.selected()&&!Diagnostics.active();
        Files.createDirectory(disk);
        waitFor(Diagnostics::active);Diagnostics.event("DZ1 one");Diagnostics.event("raw");
        Path first=base.resolve("run-1/events.log");
        waitFor(()->contents(first).contains("DZ1 one"));
        assert contents(first).contains("carplay_config expected=1664x752");
        assert !contents(first).contains("waiting")&&!contents(first).contains("raw");
        Files.move(disk,p.resolve("unplugged"));waitFor(()->!Diagnostics.active());
        Diagnostics.event("DZ1 gap");Files.move(p.resolve("unplugged"),disk);
        waitFor(Diagnostics::active);Diagnostics.event("DZ1 two");
        Path second=base.resolve("run-2/events.log");
        waitFor(()->contents(second).contains("DZ1 two"));
        assert !contents(second).contains("gap")&&!contents(second).contains("one");
        try(var files=Files.walk(base)){
            assert files.filter(Files::isRegularFile).allMatch(f->f.getFileName().toString().equals("events.log"));
        }
        d.stop();
        Diagnostics reboot=new Diagnostics(p.toFile(),devices);reboot.restore();
        waitFor(Diagnostics::active);reboot.toggle();assert !Diagnostics.active();
        reboot.restore();assert !reboot.selected();
        try(RandomAccessFile out=new RandomAccessFile(first.toFile(),"rw")){out.setLength(64L*1024*1024);}
        reboot.toggle();waitFor(()->reboot.label().equals("Сбой записи"));
        assert !Diagnostics.active()&&reboot.selected();
        reboot.toggle();reboot.toggle();reboot.toggle();
        assert !reboot.selected()&&!Diagnostics.active();
        System.out.println("PASS diagnostics off, legacy marker, waiting, USB, unplug, new session, reboot, quota, off");
    }
    static void geometry(Path folder)throws Exception{
        Path info=folder.resolve("info.txt"),marker=folder.resolve("CarPlay.checked");
        assert DisplayCheck.config(info.toFile(),marker.toFile()).endsWith("config=UNKNOWN");
        String text="Layout.Carplay.Canvas_Dimension.width=1664\nLayout.Carplay.Canvas_Dimension.height=752\n";
        Files.writeString(info,text);
        assert DisplayCheck.config(info.toFile(),marker.toFile()).endsWith("config=UNVERIFIED");
        Files.writeString(marker,DisplayCheck.VERIFIED);
        assert DisplayCheck.config(info.toFile(),marker.toFile()).endsWith("config=OK");
        Files.writeString(info,text.replace("752","760"));
        assert DisplayCheck.config(info.toFile(),marker.toFile()).endsWith("config=MISMATCH");
        assert DisplayCheck.layer(59,1,1664,752).endsWith("extent=MATCH");
        assert DisplayCheck.layer(59,0,1664,752).endsWith("extent=UNKNOWN");
        assert DisplayCheck.layer(59,1,1664,736).endsWith("extent=MISMATCH");
        assert DisplayCheck.layer(58,1,1920,639).endsWith("extent=MATCH");
        assert DisplayCheck.layer(58,1,1920,704).endsWith("extent=MISMATCH");
        System.out.println("PASS text-only CarPlay checks, missing and stale config, inactive and mismatched layers");
    }
    // Build an independent, single-page release with consistent hashes even
    // when a row or the index is intentionally wrong.
    static Path release(Path fresh,int minute,String fault)throws Exception{
        String stamp="2026120210"+String.format(java.util.Locale.ROOT,"%02d",minute);
        String revision=minute>=4?"-r5":"-r4";
        String name="tp-"+stamp+"-20261202"+revision+".tpr";
        Path dir=Files.createTempDirectory(fresh.getParent(),"snapshot");
        byte[] raw=Files.readAllBytes(fresh.resolve("tp-202612021000-20261202-r4.tpr"));
        if(fault.equals("type"))raw[40]=raw[41]='Z';
        var crc=new java.util.zip.CRC32();
        crc.update(raw,0,20);crc.update(raw,24,32);
        var data=java.nio.ByteBuffer.wrap(raw);
        data.putInt(20,(int)crc.getValue());
        crc.reset();crc.update(raw,24,32);
        var index=java.nio.ByteBuffer.allocate(41);
        index.put(raw,0,24).putInt(1).putInt(data.getInt(28)-(fault.equals("lat")?1:0));
        index.putInt((int)crc.getValue()).put((byte)0);
        crc.reset();crc.update(index.array(),0,37);
        index.putInt((int)crc.getValue());
        var md=java.security.MessageDigest.getInstance("SHA-256");
        Files.write(dir.resolve(name),raw);Files.write(dir.resolve(name+".idx"),index.array());
        Files.writeString(dir.resolve("ru-tpr1.manifest"),"TPR1 ru-"+stamp+revision+" "+name+
            " 1 56 "+DataUpdate.hex(md.digest(raw))+" 41 "+DataUpdate.hex(md.digest(index.array()))+"\n");
        return dir;
    }
    static void recovery(Path old,Path fresh)throws Exception{
        CameraApp a=new CameraApp(old.toFile(),SILENT);
        a.loadDatabase();
        Path maps=a.updates.toPath(),latest=a.database().file().toPath();
        assert latest.startsWith(maps);
        a.close();
        for(String damage:new String[]{"data","lost-index","bad-index"}){
            Path idx=Path.of(latest+".idx");
            if(damage.equals("data"))Files.write(latest,new byte[]{1});
            if(damage.equals("lost-index"))Files.delete(idx);
            if(damage.equals("bad-index"))Files.write(idx,new byte[]{2});
            a=new CameraApp(old.toFile(),SILENT);a.loadDatabase();
            assert a.database().date==20261201;
            Remote remote=new Remote(fresh,"ok");
            DataUpdate.install(a,remote,SAFE);
            assert remote.gets==3 && a.database().date==20261202 && a.database().word(24)==1;
            a.close();
        }
        // A bad update must not shadow the identically named embedded file.
        Path embedded=fresh.resolve(latest.getFileName());
        a=new CameraApp(fresh.toFile(),SILENT);
        Files.createDirectories(a.updates.toPath());
        Path clash=a.updates.toPath().resolve(embedded.getFileName());
        Files.write(clash,new byte[]{1});Files.copy(Path.of(embedded+".idx"),Path.of(clash+".idx"));
        a.loadDatabase();assert a.database().file().equals(embedded.toFile());a.close();

        Silent output=new Silent();
        a=new CameraApp(old.toFile(),output);a.loadDatabase();
        CameraDB original=a.database();
        for(String fault:new String[]{"lat","type"}){
            Remote bad=new Remote(release(fresh,1,fault),"ok");
            try{DataUpdate.install(a,bad,SAFE);throw new AssertionError(fault);}
            catch(DataUpdate.Invalid expected){assert bad.gets==3;}
            assert a.database()==original;
        }
        Path next=release(fresh,1,"ok");
        output.fail=true;
        try{DataUpdate.install(a,new Remote(next,"ok"),SAFE);throw new AssertionError("HUD");}
        catch(IllegalStateException expected){assert expected.getMessage().equals("HUD");}
        output.fail=false;
        assert a.database()==original && original.word(24)==1 && a.installed("",SAFE).file().equals(original.file());
        Path incoming=maps.resolve("tp-202612021001-20261202-r4.tpr.idx");
        try{
            DataUpdate.install(a,new Remote(next,"ok"),()->{
                if(Files.exists(incoming))throw new DataUpdate.Cancelled();
            });
            throw new AssertionError("P");
        }catch(DataUpdate.Cancelled expected){assert !Files.exists(incoming) && a.database()==original;}
        Path debris=Files.createDirectories(maps.resolve("pending")).resolve(latest.getFileName());
        Files.writeString(debris,"partial");
        Path keep=Files.writeString(maps.resolve("personal.tpr"),"untouched");
        for(int i=1;i<=5;i++){
            Path src=release(fresh,i,"ok");
            DataUpdate.install(a,new Remote(src,"ok"),SAFE);
            assert a.database().word(24)==1 && a.database().groupedBumps==(i>=4);
            try(var files=Files.list(maps)){
                assert files.filter(p->p.getFileName().toString().startsWith("tp-")).count()==4;
            }
        }
        assert !Files.exists(debris)&&Files.readString(keep).equals("untouched");
        latest=a.database().file().toPath();a.close();
        byte[] damaged=Files.readAllBytes(latest);damaged[24]^=1;Files.write(latest,damaged);
        a=new CameraApp(old.toFile(),SILENT);a.loadDatabase();
        try{a.database().word(24);throw new AssertionError("corrupt page");}
        catch(CameraDB.ReadFailure expected){a.dropDatabase();}
        a.loadDatabase();
        assert a.database().file().getName().startsWith("tp-202612021004-") && a.database().word(24)==1;
        a.close();
        System.out.println("PASS damaged pair repair, same-name fallback, invalid bounds/type, HUD and P rollback, retention");
    }
    static void passiveRadar(){
        LiveFeed feed=new LiveFeed();
        long t=System.currentTimeMillis();
        feed.selector(t,1);feed.vehicle(t,1,1,0,0);
        assert feed.parkedInP();
        assert feed.speedRefreshDue(t+1000) && !feed.stationary(t+1501);
        for(int gear:new int[]{1,2,3,0,14}){
            feed.selector(t,gear);feed.vehicle(t,1,1,0,0);
            for(int i=0;i<60000;i+=250)assert !feed.radarRefreshDue(t+i);
            feed.vehicle(t+5000,1,1,0,0);
            assert !feed.radarRefreshDue(t+5000);
        }
        for(int gear:new int[]{4,5,6,13}){
            feed.selector(t,gear);feed.vehicle(t,1,1,0,0);
            assert !feed.radarRefreshDue(t+699);
            assert feed.radarRefreshDue(t+700) && feed.radarRefreshDue(t+3001);
            assert !feed.speedRefreshDue(t+849) && feed.speedRefreshDue(t+850);
            // A refresh request alone cannot make either signal fresh.
            assert !feed.stationary(t+3001);
            feed.selector(t+3100,gear);feed.vehicle(t+3100,1,1,0,2);
            assert !feed.radarRefreshDue(t+3100) && feed.radarRefreshDue(t+4100);
        }
        feed.vehicle(t,1,1,0,0);
        feed.selector(t-2500,4);
        assert !feed.parkedInP() && feed.radarRefreshDue(t);
        feed.vehicle(t,1,1,0,30);
        assert !feed.radarRefreshDue(t) && !feed.radarRefreshDue(t+5000) && !feed.parkedInP();
        feed.vehicle(t,1,1,0,0);
        feed.close();
        assert !feed.radarRefreshDue(t);
        System.out.println("PASS passive radar in P/R/N, fresh P guard, quiet forward speed and selector");
    }
    static void queueSpeed(){
        LiveFeed feed=new LiveFeed();
        LiveFeed.Fix fix=new LiveFeed.Fix();
        feed.direct(1000,1000,52,50,12,2);
        feed.vehicle(1000,1,1,0,0);feed.selector(1000,4);
        // Quiet speed and selector, 250 ms worker, 50 ms asynchronous reply.
        assert !feed.radarRefreshDue(1500) && feed.radarRefreshDue(1750);
        feed.vehicle(1800,1,1,0,0);feed.selector(1800,4);
        feed.direct(2000,2000,52,50,12,2);
        assert feed.take(2000,fix)==1 && fix.vehicleSpeed && fix.forwardGear && fix.speed==0;
        // A missing reply must never extend the 350 ms speed lease.
        assert feed.radarRefreshDue(2750);
        feed.direct(3000,3000,52,50,12,2);
        assert feed.take(3000,fix)==1 && !fix.vehicleSpeed;
        for(int t=4000;t<=10000;t+=500){
            feed.vehicle(t,1,1,0,0);feed.selector(t,4);
            assert !feed.radarRefreshDue(t+499);
        }
    }
    public static void main(String[] args)throws Exception{
        Path root=Path.of(args[0]).toRealPath(),old=root.resolve("old"),fresh=root.resolve("new");
        // A stand-in for the QNX process. The C tests cover allowed redirects.
        Path helper=root.resolve("tp-fetch");
        Files.writeString(helper,"#!/bin/sh\ncase \"$2\" in missing) exit 3;; invalid) exit 2;; broken) printf abc; exit 1;; esac\nprintf abc\n");
        assert !helper.toFile().canExecute();
        Github github=new Github(root.toFile());
        ByteArrayOutputStream body=new ByteArrayOutputStream();
        github.get("good",body,SAFE,3);
        assert body.toString("US-ASCII").equals("abc");
        for(String path:new String[]{"missing","invalid","broken","oversize","moving"}){
            body.reset();
            try{
                github.get(path,body,()->{
                    if(path.equals("moving") && body.size()>0)throw new DataUpdate.Cancelled();
                },path.equals("oversize")?2:3);
                throw new AssertionError(path);
            }catch(IOException expected){
                if(path.equals("missing"))assert expected instanceof DataUpdate.NoRelease;
                if(path.equals("invalid") || path.equals("oversize"))assert expected instanceof DataUpdate.Invalid;
                if(path.equals("moving"))assert expected instanceof DataUpdate.Cancelled;
            }
        }
        CameraApp a=new CameraApp(old.toFile(),SILENT);
        a.loadDatabase();assert a.database().date==20261201;
        for(String fault:new String[]{"404","drop","sha","idx","short","long","path","moving","disk"}){
            Remote source=new Remote(fresh,fault);
            Path tmp=a.updates.toPath().resolve("pending");
            if(fault.equals("disk"))Files.writeString(tmp,"conflict");
            try{
                DataUpdate.install(a,source,()->{if(source.moving)throw new DataUpdate.Cancelled();});
                throw new AssertionError(fault);
            }catch(IOException expected){
                if(fault.equals("moving"))assert expected instanceof DataUpdate.Cancelled;
                if(fault.equals("disk"))assert expected instanceof DataUpdate.Disk;
            }
            if(fault.equals("disk"))Files.delete(tmp);
            assert !Files.exists(tmp)&&a.installed("",SAFE).file().getName().startsWith("tp-20261201");
            assert a.database().date==20261201;
        }
        Remote ok=new Remote(fresh,"ok");
        String label=DataUpdate.install(a,ok,SAFE);
        assert ok.gets==3 && label.startsWith("02.12.2026")&&a.database().date==20261202;
        assert label.equals(DataUpdate.install(a,ok,SAFE))&&ok.gets==4;
        Remote stale=new Remote(old,"ok");
        assert label.equals(DataUpdate.install(a,stale,SAFE))&&stale.gets==1;
        a.close();
        CameraApp b=new CameraApp(old.toFile(),SILENT);
        b.loadDatabase();assert b.database().date==20261202;b.close();
        CameraApp off=new CameraApp(root.resolve("off").toFile(),SILENT);
        DataUpdate.install(off,ok,SAFE);
        assert off.radarSession()==null&&off.database().count==0&&off.installed("",SAFE)!=null;
        off.close();
        System.out.println("PASS update, HTTPS helper, size, SHA, incomplete pair, P, disk, rollback, older and same release, restart, radar off");
        recovery(old,fresh);passiveRadar();queueSpeed();
        geometry(root);diagnostics(root);
    }
}
