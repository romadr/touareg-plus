package dozor;

import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.zip.CRC32;

/** Shared TPR1 records for the public and the packaged application tests. */
class RoadFixture {
    static final double M=Gps.METRES;
    static final String PROFILE="1,1,0,1,0,0,65,0,0,0,255,1,0";
    static void write(Path file,int[][] rows)throws IOException {
        ByteBuffer b=ByteBuffer.allocate(24+32*rows.length);
        b.putInt(0x54505231).putInt(20261215).putInt(20261215).putInt(rows.length).putInt(32).putInt(0);
        int id=0;
        for(int[] r:rows){
            b.putInt(++id).putInt((int)Math.round((52+r[0]/M)*1e6)).putInt(50000000+(r.length>5?r[5]:0)).putInt(0);
            assert r[1]==1 || r[1]==3 || r[1]==64 || r[1]==65 || r[1]==725 || r[1]==7 || r[1]==721 || r[1]==729;
            b.putShort((short)(r[1]==1?0x5343:r[1]==3?0x524c:r[1]==725?0x5344:r[1]==7?0x5058:r[1]==721?0x5253:r[1]==729?0x534c:r[1]==65?0x4247:0x4250)).putShort((short)r[2]).putShort((short)(r.length>7?r[7]:r[1]==64 || r[1]==65?150:500)).putShort((short)250);
            b.put((byte)(r.length>4?r[4]:0)).put((byte)0).put((byte)18).put((byte)(r.length>6?r[6]:1)).put((byte)0).put((byte)r[3]).putShort((short)0);
            if(r[1]==64 && r.length>8){
                b.putShort(b.position()-20,(short)r[8]);
                b.putShort(b.position()-18,(short)r[9]);
                b.putShort(b.position()-3,(short)0x4231);
                b.put(b.position()-1,(byte)r[10]);
            }
            if(r[1]==3 && r.length>8){
                b.putShort(b.position()-3,(short)0x5231);
                b.put(b.position()-1,(byte)r[8]);
            }
        }
        CRC32 crc=new CRC32();crc.update(b.array(),0,20);crc.update(b.array(),24,b.capacity()-24);
        b.putInt(20,(int)crc.getValue());Files.write(file,b.array());
    }
    static Path folder(String name,int[][] points)throws Exception{
        Path root=Files.createDirectory(Path.of(name));
        Files.writeString(root.resolve("settings.csv"),PROFILE);
        write(root.resolve("tp-202612150100-20261215.tpr"),points);
        return root;
    }
}
