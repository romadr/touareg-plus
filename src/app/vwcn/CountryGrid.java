package vwcn;

import java.io.DataInputStream;
import java.io.InputStream;
import java.util.zip.CRC32;

/** Fully interior cells from tools/country_grid.py. Called only on the
 * country worker. The grid contains no radio policy or user coordinates. */
final class CountryGrid {
    private static byte[] data;
    private static boolean tried;

    private static int u16(int at){return ((data[at]&255)<<8) | (data[at+1]&255);}
    private static boolean load(){
        if(tried)return data!=null;
        tried=true;
        try{
            InputStream raw=CountryGrid.class.getResourceAsStream("/vwcn/country.grid");
            if(raw==null)return false;
            DataInputStream in=new DataInputStream(raw);
            byte[] buf=new byte[113880];
            try{
                in.readFully(buf);
                if(in.read()!=-1)return false;
            }finally{in.close();}
            CRC32 crc=new CRC32();
            crc.update(buf,0,buf.length);
            if(crc.getValue()!=0xa0346b50L)return false;
            data=buf;
        }catch(Throwable unavailable){return false;}
        return true;
    }
    static String lookup(double y,double x){
        if(!(y>=-80 && y<80 && x>=-180 && x<180) || !load())return "";
        int at=4+2*(int)((y+90)*10),column=(int)((x+180)*10);
        int start=u16(at),end=u16(at+2);
        while(start<end){
            int mid=(start+end)/2,p=3606+mid*6;
            if(column<u16(p))end=mid;
            else if(column>=u16(p+2))start=mid+1;
            else {
                int iso=u16(p+4);
                return Y5Country.code(new String(new char[]{
                    (char)('A'+iso/676),(char)('A'+iso/26%26),(char)('A'+iso%26)}));
            }
        }
        return "";
    }
    static boolean unavailable(){return tried && data==null;}
}
