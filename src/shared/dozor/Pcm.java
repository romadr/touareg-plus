package dozor;

import java.io.*;
import java.util.StringTokenizer;

/** Local 48 kHz mono signed 16-bit samples. Mix only our own samples. */
public final class Pcm {
    public static final int PER_MS=96;
    // Approximate the Android player reopening the next asset within one phrase.
    public static final int CLIP_GAP_MS=95;
    private static final int GAP_BYTES=CLIP_GAP_MS*PER_MS;
    public final byte[] data;
    public final int lastMs, duration;

    // Y6 needs the same timeline without loading PCM samples from the card.
    static final class Layout {
        final File[] files;
        final int[] sizes;
        final int[] offsets,checks;
        final int total, lastMs, duration, infoMs, gapBytes;
        // TPV1 holds two 128-entry indexes. Read only the requested clips.
        Layout(File bank,int voice,int[] ids) throws IOException {
            int n=ids.length;
            if(voice<1 || voice>2 || n<1 || n>4)throw new IOException("Invalid prompt");
            files=new File[n];sizes=new int[n];offsets=new int[n];checks=new int[n];
            // Svetlana's distance prefixes were recorded with continuation intonation.
            // Their own edge silence already separates the distance and the action.
            boolean joined=voice==1 && n==2 && ids[0]>=60 && ids[0]<=74 && ids[1]>=1 && ids[1]<=53;
            gapBytes=joined?0:GAP_BYTES;
            int bytes=(n-1)*gapBytes;
            RandomAccessFile in=new RandomAccessFile(bank,"r");
            try{
                long length=in.length();
                if(in.readInt()!=0x54505631 || length!=in.readInt())throw new IOException("TPV1 header");
                for(int i=0;i<n;i++){
                    if(ids[i]<1 || ids[i]>=128)throw new IOException("TPV1 index");
                    in.seek(8+12*((voice-1)*128+ids[i]));
                    files[i]=bank;offsets[i]=in.readInt();sizes[i]=in.readInt();checks[i]=in.readInt();
                    if(offsets[i]<3080 || sizes[i]<=0 || (sizes[i]&1)!=0 || sizes[i]>960000 ||
                        offsets[i]>length-sizes[i] || (bytes+=sizes[i])>1920000)throw new IOException("TPV1 clip");
                }
            }finally{in.close();}
            total=bytes;infoMs=0;duration=bytes/PER_MS;lastMs=(bytes-sizes[n-1])/PER_MS;
        }
        Layout(File directory,String clips) throws IOException {
            offsets=checks=null;gapBytes=GAP_BYTES;
            StringTokenizer words=new StringTokenizer(clips);
            int count=words.countTokens();
            if (count==0 || count>32) throw new IOException("Invalid clip count");
            files=new File[count];
            sizes=new int[count];
            int bytes=(count-1)*GAP_BYTES;
            int info=0;
            for (int i=0;i<count;i++) {
                String name=words.nextToken();
                if (name.indexOf("..")!=-1 || name.startsWith("/") || !name.endsWith(".mp3"))
                    throw new IOException("Invalid sound name");
                files[i]=new File(directory,name.substring(0,name.length()-4)+".pcm");
                long n=files[i].length();
                if (n<=0 || n>960000 || n%2!=0 || bytes+n>1920000) throw new IOException("Bad sound "+name);
                sizes[i]=(int)n;
                bytes+=sizes[i];
                if(name.indexOf("cam-type-")>=0 || name.indexOf("na_")>=0 || name.indexOf("ogr_")>=0)
                    info=bytes-(count-1-i)*GAP_BYTES;
            }
            total=bytes;
            infoMs=(info+PER_MS-1)/PER_MS;
            lastMs=(total-sizes[count-1]+PER_MS/2)/PER_MS;
            duration=(total+PER_MS-1)/PER_MS;
        }
    }
    public Pcm(File directory,String clips,int level) throws IOException {
        if (level<0 || level>100) throw new IOException("Invalid level");
        Layout layout=new Layout(directory,clips);
        lastMs=layout.lastMs;
        duration=layout.duration;
        data=new byte[layout.total];
        int offset=0;
        for (int i=0;i<layout.files.length;i++) {
            if (i>0) offset+=GAP_BYTES; // New byte arrays already contain silence.
            DataInputStream in=new DataInputStream(new FileInputStream(layout.files[i]));
            try { in.readFully(data,offset,layout.sizes[i]); } finally { in.close(); }
            offset+=layout.sizes[i];
        }
        if (level!=100) for (int i=0;i<data.length;i+=2) {
            int sample=((data[i]&255)|(data[i+1]<<8))*level/100;
            data[i]=(byte)sample; data[i+1]=(byte)(sample>>8);
        }
    }
    private static void le(DataOutputStream out,int number) throws IOException {
        out.write(number); out.write(number>>>8); out.write(number>>>16); out.write(number>>>24);
    }
    public static void wav(File file,byte[] audio) throws IOException {
        DataOutputStream out=new DataOutputStream(new BufferedOutputStream(new FileOutputStream(file)));
        try {
            out.writeBytes("RIFF"); le(out,36+audio.length); out.writeBytes("WAVEfmt "); le(out,16);
            le(out,0x00010001); le(out,48000); le(out,96000); le(out,0x00100002);
            out.writeBytes("data"); le(out,audio.length); out.write(audio);
        } finally { out.close(); }
    }
}
