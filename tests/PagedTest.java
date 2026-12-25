package dozor;

import java.io.*;
import java.nio.file.*;
/** Uses the exact shipping dump with a constrained Java heap. */
public class PagedTest {
    public static void main(String[] args) throws Exception {
        Path path=Path.of(args[0]);
        CameraDB db=new CameraDB(path.toFile());
        int rows=0,sections=0;
        int first=0,prev=-90000001;
        try (DataInputStream in=new DataInputStream(new BufferedInputStream(Files.newInputStream(path)))) {
            in.skipBytes(24);
            for(int p=24;p<db.end();p+=32) {
                int id=in.readInt(),lat=in.readInt();
                assert id==db.word(p) && lat==db.word(p+4);
                for(int i=8;i<32;i++)assert in.readUnsignedByte()==db.u(p+i);
                if(lat!=prev)first=p;
                assert db.first(lat)==first;
                if(lat!=prev && prev>=-90000000)assert db.first(prev+1)==p;
                prev=lat;
                if(db.u(p+28)>=2 && sections++<5)assert db.sectionMarker(id)==p;
                rows++;
            }
            assert in.read()==-1 && db.first(prev+1)==db.end() && db.first(-90000000)==24;
        } finally {db.closeReads();}
        assert rows==Integer.getInteger("dbcount");
        System.out.println("PASS paged DB every row and latitude boundary rows="+rows+" sections="+sections);
        assert db.reads==0; // diagnostic counters stay idle even during a full scan
        File tmp=Path.of(args[1]).toRealPath().toFile();
        Diagnostics meter=new Diagnostics(tmp,new String[]{tmp.toString()});
        meter.toggle();
        for(int i=0;i<100 && !Diagnostics.active();i++)Thread.sleep(25);
        assert Diagnostics.active();
        CameraDB fresh=new CameraDB(path.toFile());
        Nearby near=new Nearby(fresh);
        // Select a real point from the input without hardcoding any location.
        int middle=CameraDB.HEADER+(fresh.count/2)*32;
        double lat=fresh.word(middle+4)/1000000.0,lon=fresh.word(middle+8)/1000000.0;
        int n=near.select(lat,lon);
        int before=fresh.reads;
        for(int i=0;i<100;i++) {
            assert near.select(lat,lon)==n;
            for(int j=0;j<n;j++)assert fresh.word(near.at(j))>0;
            fresh.closeReads();
        }
        assert fresh.reads==before && before>0;
        meter.toggle();
        System.out.println("PASS repeated lookups, warm cache 100 passes, page reads="+before);
    }
}
