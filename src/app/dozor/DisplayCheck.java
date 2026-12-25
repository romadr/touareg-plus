package dozor;

import java.io.*;

/** Diagnostic text only. Source extent is not the final physical display rectangle. */
public final class DisplayCheck {
    private static final String PREFIX="Layout.Carplay.Canvas_Dimension.";
    static final String VERIFIED="TP1 Cm_0409 55adae9c 1664x752 8,4";
    private DisplayCheck(){}
    static String config(File info,File marker){
        int w=-1,h=-1;boolean checked=false;
        try{
            BufferedReader in=new BufferedReader(new FileReader(marker));
            try{checked=VERIFIED.equals(in.readLine());}finally{in.close();}
        }catch(Exception ignored){}
        try{
            BufferedReader in=new BufferedReader(new FileReader(info));
            try{
                String line;
                while((line=in.readLine())!=null){
                    if(line.startsWith(PREFIX+"width="))w=Integer.parseInt(line.substring(PREFIX.length()+6).trim());
                    if(line.startsWith(PREFIX+"height="))h=Integer.parseInt(line.substring(PREFIX.length()+7).trim());
                }
            }finally{in.close();}
        }catch(Exception ignored){w=h=-1;}
        boolean known=w>0&&h>0;
        String config=known?w+"x"+h:"unknown";
        String status=!known?"UNKNOWN":w!=1664||h!=752?"MISMATCH":checked?"OK":"UNVERIFIED";
        return "TP25 carplay_config expected=1664x752 info="+config+
            " install_check="+(checked?"Cm_0409:55adae9c@8,4":"unknown")+" config="+status;
    }
    static void report(){
        if(!Diagnostics.active())return;
        Diagnostics.event(config(new File("/mnt/app/eso/hmi/lsd/Resources/skin1/info.txt"),
            new File(Resident.HOME,"CarPlay.checked")));
    }
    public static String layer(int id,int active,int w,int h){
        boolean main=id==59;
        String status=(active!=1||w<1||h<1||w>8192||h>8192)?"UNKNOWN":
            (main?w==1664&&h==752:w==1920&&h==639)?"MATCH":"MISMATCH";
        return "layer="+id+" active="+active+" getExtents="+w+"x"+h+
            " expected="+(main?"1664x752":"1920x639")+" extent="+status;
    }
}
