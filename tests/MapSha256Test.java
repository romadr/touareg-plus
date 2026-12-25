package dozor;

import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.Security;
import java.util.Arrays;
import java.util.Random;

/** This test runs in its own JVM so provider changes stay local to the test. */
public final class MapSha256Test {
    private static void vectors()throws Exception{
        MessageDigest jdk=MessageDigest.getInstance("SHA-256");
        assert !(DataUpdate.sha256() instanceof MapSha256);
        MessageDigest fallback=new MapSha256();
        assert fallback.getDigestLength()==32;
        assert DataUpdate.hex(fallback.digest()).equals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
        fallback.update((byte)'a');
        fallback.update(new byte[]{'b','c'});
        assert DataUpdate.hex(fallback.digest()).equals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        byte[] chunk=new byte[1000];
        Arrays.fill(chunk,(byte)'a');
        for(int i=0;i<1000;i++)fallback.update(chunk);
        assert DataUpdate.hex(fallback.digest()).equals("cdc76e5c9914fb9281a1c7e284d73e67f1809a48a497200e046d39ccc7112cd0");
        byte[] data=new byte[16387];
        new Random(2869).nextBytes(data);
        for(int len:new int[]{0,1,55,56,57,63,64,65,119,120,127,128,4095,4096,4097,data.length}){
            jdk.update(data,0,len);
            byte[] expected=jdk.digest();
            for(int step:new int[]{1,17,63,64,65,4096}){
                fallback.update((byte)1);
                fallback.reset();
                for(int pos=0;pos<len;pos+=step)fallback.update(data,pos,Math.min(step,len-pos));
                assert Arrays.equals(fallback.digest(),expected):len+"/"+step;
            }
        }
    }
    public static void main(String[] args)throws Exception{
        vectors();
        Path root=Path.of(args[0]);
        CameraApp app=new CameraApp(root.resolve("offline").toFile(),ReleaseTest.SILENT);
        app.loadDatabase();
        CameraDB original=app.database();
        for(var provider:Security.getProviders("MessageDigest.SHA-256"))
            Security.removeProvider(provider.getName());
        assert DataUpdate.sha256() instanceof MapSha256;
        try{
            SdUpdate.install(app,root.resolve("corrupt.zip").toFile(),ReleaseTest.SAFE);
            throw new AssertionError("corrupt SD accepted");
        }catch(SdUpdate.BadCard expected){assert app.database()==original;}
        SdUpdate.install(app,root.resolve("good.zip").toFile(),ReleaseTest.SAFE);
        assert app.database().date==20261202 && app.database().word(24)==1;
        app.close();
        System.out.println("PASS SHA-256 vectors, streaming parity and SD verification without a JCA SHA-256 provider");
    }
}
