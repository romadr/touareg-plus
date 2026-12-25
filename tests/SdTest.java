package dozor;

import java.io.*;
import java.nio.file.*;

public class SdTest {
    private static final DataUpdate.Source offline=(path,out,g,limit)->{
        throw new AssertionError("Unexpected network access");
    };
    // Test only. Hold live objects while the ZIP is verified and installed.
    private static volatile byte[] retained;
    private static final class Meter implements DataUpdate.Guard {
        long low=Long.MAX_VALUE;
        public void check(){low=Math.min(low,CameraDB.available());}
    }
    public static void main(String[] args)throws Exception{
        Path root=Path.of(args[0]);
        File[] slots={root.resolve("sda0").toFile(),root.resolve("sdb0").toFile()};
        for(File d:slots)Files.createDirectory(d.toPath());
        Path first=slots[0].toPath().resolve(SdUpdate.NAME);
        Path second=slots[1].toPath().resolve(SdUpdate.NAME);
        CameraApp a=new CameraApp(root.resolve("base").toFile(),ReleaseTest.SILENT);
        a.loadDatabase();
        DataUpdate u=a.update;
        CameraDB original=a.database();
        assert original.date==20261201;
        if(args.length>1){
            Path folder=Path.of(args[1]);
            Files.copy(folder.resolve(SdUpdate.NAME),first);
            String[] fields=Files.readString(folder.resolve(SdUpdate.MANIFEST)).trim().split(" ");
            Meter meter=new Meter();
            int budget=Integer.getInteger("headroomKiB",0);
            if(budget>0){
                System.gc();
                retained=new byte[(int)CameraDB.available()-budget*1024];
            }
            long start=CameraDB.available();
            if(budget>0)assert start>0 && start<=budget*1024;
            String result=u.updateFrom(slots,offline,meter);
            meter.check();
            assert a.database().count==Integer.parseInt(fields[3]);
            assert a.database().file().getName().equals(fields[2]);
            assert result.endsWith(fields[3]);
            System.out.println("PASS SD ZIP offline "+result+" limitKiB="+Runtime.getRuntime().maxMemory()/1024
                +" startFreeKiB="+start/1024+" sampledLowKiB="+meter.low/1024+" budgetKiB="+budget);
            return;
        }
        for(String bad:new String[]{"corrupt","truncated","missing","extra","bad-path","too-big"}){
            Files.copy(root.resolve(bad+".zip"),first);
            try{u.updateFrom(slots,offline,ReleaseTest.SAFE);throw new AssertionError(bad);}
            catch(SdUpdate.BadCard expected){}
            assert a.database()==original;
            Files.delete(first);
        }
        Files.copy(root.resolve("good.zip"),second);
        Files.copy(second,first);
        try{u.updateFrom(slots,offline,ReleaseTest.SAFE);throw new AssertionError("two SDs");}
        catch(SdUpdate.TwoCards expected){}
        Files.delete(first);
        try{
            u.updateFrom(slots,offline,()->{
                if(new File(a.updates,"pending").exists())throw new DataUpdate.Cancelled();
            });
            throw new AssertionError("P");
        }catch(DataUpdate.Cancelled expected){}
        assert a.database()==original;
        String ok=u.updateFrom(slots,offline,ReleaseTest.SAFE);
        assert a.database().date==20261202;
        assert ok.equals(u.updateFrom(slots,offline,ReleaseTest.SAFE));
        Files.delete(second);
        Files.copy(root.resolve("older.zip"),first);
        assert ok.equals(u.updateFrom(slots,offline,ReleaseTest.SAFE));
        assert a.database().date==20261202;
        Files.delete(first);
        ReleaseTest.Remote remote=new ReleaseTest.Remote(root.resolve("fresh"),"ok");
        assert ok.equals(u.updateFrom(slots,remote,ReleaseTest.SAFE));
        assert remote.gets==1;
        System.out.println("PASS both SD slots, corrupt, truncated, wrong members, conflicting SD, P, no downgrade and network fallback");
    }
}
