package dozor;

import de.vw.mib.asl.api.system.ASLSystemFactory;
import java.io.*;
import java.nio.file.*;

/** A retired database or its saved preference must never override Touareg+. */
public final class UpdateTest {
    static void fix(CameraApp app,long time,int speed){
        LiveFeed.Fix f=new LiveFeed.Fix();
        f.source=LiveFeed.GPS;f.state=Gps.THREE_D;f.at=time;f.used=10;
        f.y=52;f.x=50;f.hdop=1;f.speed=speed;
        app.consume(f);
    }
    public static void main(String[] args)throws Exception{
        ASLSystemFactory.instance=()->()->false;
        Path dir=RoadTest.folder("updates",new int[][]{{100,1,0,0}});
        Path first=dir.resolve("tp-202612150100-20261215.tpr");
        Path second=dir.resolve("tp-202612150200-20261215.tpr");
        Path other=dir.resolve("hs-202612150100-20261215-r2.tpr");
        Path old=dir.resolve("ru-20990101000000000.bin");
        Files.move(first,old);
        RoadTest out=new RoadTest();
        CameraApp app=new CameraApp(dir.toFile(),out);
        Path choice=dir.resolve("touareg-radar/database.bin");
        try(DataOutputStream data=new DataOutputStream(Files.newOutputStream(choice))){
            data.writeInt(0x48535231);data.writeInt(~0x48535231);
        }
        RoadTest.write(other,new int[][]{{180,64,0,0},{220,64,0,0},{250,64,0,0}});
        try{app.loadDatabase();throw new AssertionError("Loaded legacy file");}catch(IOException expected){}
        Files.copy(old,first);
        app.loadDatabase();
        RoadTest.write(second,new int[][]{{100,1,0,0},{200,64,0,0}});
        Files.copy(second,dir.resolve("tp-202612170000-20261215.tpr"));
        Files.write(dir.resolve("tp-202612150300-20261215.tpr"),new byte[]{1,2,3});
        long now=System.currentTimeMillis();
        for(int i=0;i<30;i++)fix(app,now+i*1000,0);
        assert app.database().count==1;
        app.select(2);
        assert app.settings().advance()==50;
        String options=app.settings().toString();
        assert app.position(41000,52,50,72,0).announce && out.busy;
        app.select(8);
        assert out.busy && app.settings().toString().equals(options) && app.database().count==1;
        app.close();
        CameraApp saved=new CameraApp(dir.toFile(),out);saved.loadDatabase();
        assert saved.database().count==2 && saved.settings().advance()==50;
        saved.close();
        byte[] damaged=Files.readAllBytes(second);
        damaged[30]^=1;Files.write(second,damaged);
        CameraApp retry=new CameraApp(dir.toFile(),out);retry.loadDatabase();
        assert retry.database().count==1;
        retry.close();
        assert Files.exists(old) && Files.exists(first) && Files.exists(other);
        CameraApp full=new CameraApp(Resident.HOME,new DriveTest());
        full.loadDatabase();
        assert full.database().indexed && full.database().count==Integer.getInteger("dbcount");
        for(int k:new int[]{5,6,104,105,707,709})assert !full.settings().allows(k,90);
        full.close();
        System.out.println("PASS old selection ignored, only Touareg+, no rescan, corruption and fallback");
    }
}
