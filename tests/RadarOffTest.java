package dozor;

import java.io.*;
import java.nio.file.*;
import java.util.concurrent.*;
import de.esolutions.fw.comm.agent.Agent;

/** Run the packaged worker with private settings and the real bundled map. */
public final class RadarOffTest extends LiveTest {
    static final class Maps extends File {
        volatile int scans;
        final CountDownLatch blocked=new CountDownLatch(1),resume=new CountDownLatch(1);
        Maps(Path root){super(root.toString());}
        @Override public File[] listFiles(FilenameFilter filter){
            // Hold the second scan across OFF/ON so only a new scan may publish.
            if(++scans==2){
                blocked.countDown();
                try{if(!resume.await(6,TimeUnit.SECONDS))throw new AssertionError("load timeout");}
                catch(InterruptedException e){throw new AssertionError(e);}
            }
            return Resident.HOME.listFiles(filter);
        }
    }
    static Object field(Object owner,String name){
        try{
            var f=owner.getClass().getDeclaredField(name);
            f.setAccessible(true);
            return f.get(owner);
        }catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    void off(Resident r,Maps root,int scans)throws Exception{
        CameraApp app=r.app;
        until(()->field(r,"inputs")==null);
        assert nav==null && vehicle==null && Agent.instance.listener==null;
        assert !app.settings().enabled && app.radarSession()==null;
        assert !app.needsDatabase() && !app.reserveLoad() && field(app,"detector")==null;
        app.loadDatabase();
        r.loadInBackground(System.currentTimeMillis());
        CameraDB empty=app.database();
        assert empty.count==0 && empty.file()==null && field(empty,"cache")==null;
        assert ((Store)field(app,"store")).current()==empty && root.scans==scans;
        assert !r.playing() && failure==null;
    }
    void check()throws Exception{
        setup();
        Path folder=Files.createDirectory(Path.of("radar-off"));
        Files.createFile(folder.resolve("READY"));
        Files.writeString(folder.resolve("settings.csv"),Settings.DEFAULT);
        Maps root=new Maps(folder);
        Resident r=new Resident(root,new TripLog());
        Thread worker=new Thread(r,"Test dashboard");
        worker.start();
        try{
            until(()->r.app!=null);
            CameraApp app=r.app;
            off(r,root,0);
            app.select(0);
            until(()->app.database().count>0 && nav!=null && vehicle!=null && Agent.instance.listener!=null);
            CameraDB warm=app.database();
            synchronized(app){
                assert warm.indexed && warm.count==Integer.getInteger("dbcount");
                int pages=Math.min(CameraDB.SLOTS,(warm.end()-CameraDB.HEADER+CameraDB.PAGE-1)/CameraDB.PAGE);
                byte[][] cache=(byte[][])field(warm,"cache");
                for(int i=0;i<pages;i++){
                    warm.word(CameraDB.HEADER+i*CameraDB.PAGE);
                    assert cache[i].length==CameraDB.PAGE;
                }
                app.select(0);
                assert field(warm,"input")==null;
                System.out.println("Radar warmed "+pages+" pages ("+pages*CameraDB.PAGE+" bytes)");
            }
            off(r,root,1);

            app.select(0);
            assert root.blocked.await(6,TimeUnit.SECONDS);
            CameraDB.Load old=app.radarSession();
            app.select(0);
            off(r,root,2);
            app.select(0);
            assert old.cancelled && app.radarSession()!=old && app.database().count==0;
            root.resume.countDown();
            until(()->app.database().count>0 && nav!=null && vehicle!=null && Agent.instance.listener!=null);
            assert root.scans==3 && app.database()!=warm && app.database().count==warm.count;
            app.select(0);
            off(r,root,3);
            assert worker.isAlive() && !Settings.load(folder.resolve("settings.csv").toFile()).enabled;
            System.out.println("PASS cold and warm radar OFF, no scans or listeners, cancelled load and fresh ON");
        }finally{
            root.resume.countDown();
            vwcn.Dash.stop=true;
            worker.join(3000);
            assert !worker.isAlive();
        }
    }
    public static void main(String[] args)throws Exception{new RadarOffTest().check();}
}
