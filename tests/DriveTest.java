package dozor;

import java.nio.file.*;

/** A straight approach with a traffic light, independent of the current map release. */
public class DriveTest extends RoadFixture implements CameraApp.Output {
    int announcements,points;
    public void play(String clips,int level,long ms){if(clips.contains("cam-type-"))announcements++;}
    public boolean playing(){return false;}
    public long sinceLastClip(long now){return -1;}
    public void stop(){}
    public void settingsChanged(){}
    public void show(Detector.Event e){if(e!=null && e.id!=0)points++;}
    private static Detector.Event event(int id,int metres){
        Detector.Event e=new Detector.Event();
        e.id=id;e.distance=metres;e.announce=true;e.kind=3;return e;
    }
    static void scenarios(){
        for(int i=0;i<8;i++){
            Approach a=new Approach();
            assert !a.update(event(20,242),1000,51,52,172);
            Detector.Event last=event(20,74);last.announce=false;
            assert !a.update(last,19000,50.9985,52,172);
            if(i!=7)a.stopped(22000);
            if(i==6)a.reset();
            Detector.Event after=event(i==1?21:20,i==3?150:41);
            if(i==5)after.rear=true;
            boolean skip=a.update(after,i==4?300000:68000,50.9982,52,i==2?350:173);
            assert skip==(i==0) && after.announce!=skip : i;
        }
        System.out.println("PASS 242 to 41 m, other camera, U-turn, reopening distance, expiry, rear, reset and no stop");
    }
    CameraApp route(String name)throws Exception{
        Path dir=RoadTest.folder(name,new int[][]{PairTest.cam(450,60)});
        CameraApp app=new CameraApp(dir.toFile(),this);
        app.loadDatabase();
        return app;
    }
    static double latitude(int i){return 52+i*17.5/Gps.METRES;}
    void drive(int seconds)throws Exception{
        CameraApp app=route("drive-"+seconds);
        int next=100000;
        for(int i=1;i<=35;i++){
            double y=latitude(i),x=50;
            app.gps(next,y,x,2,12,1.1,true);next+=1000;
            if(i==21){
                assert announcements==1:announcements;
                int before=points;
                for(int s=0;s<seconds;s++){
                    app.gps(next,y,x,2,12,1.1,false);next+=1000;
                }
                assert points==before;
            }
        }
        app.close();
        assert announcements==(seconds<240?1:2):announcements;
        System.out.println("PASS GPS stop "+seconds+" s, spoken "+announcements);
    }
    public static void main(String[] args)throws Exception{
        scenarios();
        java.io.File disk=new java.io.File("data").getCanonicalFile();
        Diagnostics diag=new Diagnostics(disk,new String[]{disk.toString()});
        diag.toggle();LiveTest.until(Diagnostics::active);
        Path sample=Path.of("data","damaged-seed.bin");
        Path seed=Resident.HOME.listFiles(f->f.getName().startsWith("tp-") && f.getName().endsWith(".tpr"))[0].toPath();
        Files.copy(seed,sample);
        Files.copy(Path.of(seed+".idx"),Path.of(sample+".idx"));
        try{
            try(var file=new java.io.RandomAccessFile(sample.toFile(),"rw")){
                file.seek(24000);
                int value=file.readUnsignedByte();
                file.seek(24000);
                file.writeByte(value^1);
            }
            try{
                new CameraDB(sample.toFile());
                throw new AssertionError("Damaged seed accepted");
            }catch(java.io.IOException e){
                assert "TPR1 seed page".equals(e.getMessage()):e;
            }
            System.out.println("PASS full verification rejects damaged seed before publication");
            Path dir=Files.createDirectory(Path.of("data","paged-start"));
            Files.writeString(dir.resolve("settings.csv"),"1"+Settings.DEFAULT.substring(1));
            Path local=dir.resolve(seed.getFileName());
            Files.copy(sample,local);
            Files.copy(Path.of(sample+".idx"),Path.of(local+".idx"));
            CameraApp app=new CameraApp(dir.toFile(),new DriveTest());
            app.loadDatabase();
            CameraDB db=app.database();
            assert db.indexed && db.reads==0;
            assert db.word(CameraDB.HEADER)>0 && db.reads==1;
            try{
                db.word(24000);
                throw new AssertionError("Used corrupt page");
            }catch(CameraDB.ReadFailure rejected){app.dropDatabase();}
            assert app.database().count==0;
            try{
                app.loadDatabase();
                throw new AssertionError("Recovery republished damaged seed");
            }catch(java.io.IOException expected){}
            Files.copy(seed,local,StandardCopyOption.REPLACE_EXISTING);
            app.loadDatabase();assert app.database().count==db.count;app.close();
            // A corrupt index must not grant the fast path, even with a full-size TPR.
            Files.write(Path.of(local+".idx"),new byte[]{0,0,0,0},StandardOpenOption.WRITE);
            CameraApp fallback=new CameraApp(dir.toFile(),new DriveTest());
            fallback.loadDatabase();
            assert fallback.database().count==db.count && !fallback.database().indexed;
            fallback.close();
            System.out.println("PASS header + index startup, CRC before use, full recovery scan and invalid index fallback");
        }finally{diag.toggle();Files.delete(sample);}
        for(int seconds:new int[]{67,120,260})new DriveTest().drive(seconds);
    }
}
