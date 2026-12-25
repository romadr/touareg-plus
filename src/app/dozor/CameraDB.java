package dozor;

import java.io.*;
import java.util.zip.CRC32;

/** TPR1 for the head unit. Preserve the original detector's absolute byte offsets.
 * Only the resident poller reads records. Metadata is safe for the UI to read. */
public final class CameraDB {
    static final int HEADER=24, STEP=32;
    static final int PAGE=4096, SLOTS=32;
    public final int date,build,count;
    final boolean fullExport,groupedBumps;
    private final int length;
    private final int[] lastLat,checks;
    private final boolean[] section;
    int cameras;
    boolean indexed;
    boolean pagedStart;
    private final byte[][] cache;
    private final int[] tags; // page + 1, zero means invalid
    private final CRC32 check;
    private File source;
    private RandomAccessFile input;
    int reads,hits,evictions;
    long readMs,readMaxMs;

    /** One token per continuous enabled interval. No app lock during map IO. */
    static final class Load {
        volatile boolean cancelled;
        volatile boolean verifyAll;
        private final DataUpdate.Guard guard;
        Load(){this(null);}
        Load(DataUpdate.Guard guard){this.guard=guard;}
        void check() throws IOException {
            if(guard!=null)guard.check();
            if(cancelled)throw new InterruptedIOException("Radar disabled");
        }
    }
    /** An empty detector lets settings and manual HUD run before the index opens. */
    CameraDB() {
        groupedBumps=fullExport=false;date=build=count=0;length=HEADER;
        lastLat=checks=new int[0];section=new boolean[0];cache=null;tags=null;check=null;
    }
    File file(){return source;}
    // Called only on an unpublished, fully checked staging file after rename.
    void movedTo(File target){source=target;}
    public CameraDB(File file) throws IOException {this(file,new Load(),false);}
    CameraDB(File file,Load load,boolean startup) throws IOException {
        load.check();
        cache=new byte[SLOTS][];tags=new int[SLOTS];check=new CRC32();
        fullExport=fullExportName(file.getName());
        groupedBumps=file.getName().endsWith("-r5.tpr");
        long bytes=file.length();
        if(bytes<HEADER+STEP || bytes>16*1024*1024)throw new IOException("TPR1 length");
        source=file;length=(int)bytes;
        int pages=(length-HEADER+PAGE-1)/PAGE;
        lastLat=new int[pages];checks=new int[pages];section=new boolean[pages];
        DataInputStream in=new DataInputStream(new FileInputStream(file));
        try {
            byte[] b=new byte[HEADER];
            in.readFully(b);
            date=read(b,4);build=read(b,8);count=read(b,12);
            int sum=read(b,20);
            if(read(b,0)!=0x54505231 || read(b,16)!=STEP || HEADER+(long)count*STEP!=length ||
                date<20000101 || date>20991231)throw new IOException("TPR1 header");
            load.check();
            indexed=seedIndex(b,pages);
            load.check();
            // The installer verifies both complete files. The index binds the
            // exact TPR header and its checksum to a CRC for every page.
            // Keep explicit changes of provider and recovery scans strict.
            if(startup && indexed && !load.verifyAll){pagedStart=true;return;}
            CRC32 total=new CRC32();
            total.update(b,0,20);
            b=new byte[PAGE];
            int prev=-90000000,devices=0;
            for(int i=0;i<pages;i++) {
                load.check();
                int size=Math.min(PAGE,length-HEADER-i*PAGE);
                in.readFully(b,0,size);
                total.update(b,0,size);
                check.reset();check.update(b,0,size);
                if(indexed && checks[i]!=(int)check.getValue())throw new IOException("TPR1 seed page");
                checks[i]=(int)check.getValue();
                boolean hasSection=false;
                for(int p=0;p<size;p+=STEP) {
                    int kind=alertKind(pair(b,p+16));
                    if(Kinds.group(kind)==0)throw new IOException("Unknown map object");
                    if(Kinds.device(kind) && pair(b,p+16)!=(('W'<<8)|'S'))devices++;
                    int y=read(b,p+4);
                    if(y<prev || y>90000000 || Math.abs((long)read(b,p+8))>180000000 ||
                        read(b,p)<=0 || pair(b,p+18)>359 || pair(b,p+20)==0 || pair(b,p+20)>2000 || pair(b,p+22)>2000 ||
                        (b[p+26]&255)>180 || (b[p+27]&255)>4 || (b[p+28]&255)>3)
                        throw new IOException("TPR1 record");
                    if((b[p+28]&255)>=2)hasSection=true;
                    prev=y;
                }
                if(indexed && (lastLat[i]!=prev || section[i]!=hasSection))
                    throw new IOException("TPR1 page bounds");
                lastLat[i]=prev;
                section[i]=hasSection;
            }
            if(indexed && devices!=cameras)throw new IOException("TPR1 device count");
            cameras=devices;
            if(sum!=(int)total.getValue() || in.read()!=-1)throw new IOException("TPR1 checksum");
        } finally {in.close();}
    }
    static boolean fullExportName(String name){
        return name.endsWith("-r3.tpr") || updateName(name);
    }
    static boolean updateName(String name){
        return name.endsWith("-r4.tpr") || name.endsWith("-r5.tpr");
    }
    // Only BP/BG use the unused section link as two unsigned directional
    // series IDs. Bit 16 means there is another bump ahead in this direction.
    int bumpSeries(int p,int heading){
        if(!groupedBumps || small(p+29)!=0x4231)return 0;
        int direction=u(p+27)==2 && Detector.delta(heading-small(p+18))>90?1:0;
        int id=small(p+12+2*direction);
        return id!=0 && (u(p+31)&(1<<direction))!=0?id|65536:id;
    }
    private boolean seedIndex(byte[] header,int pages)throws IOException{
        File file=new File(source.getPath()+".idx");
        int end=HEADER+4+pages*9;
        if(!file.isFile() || (file.length()!=end+4 && file.length()!=end+12))return false;
        // Stream aligned pages of 128 index entries into the final arrays.
        // On a failed seed the full TPR pass below rebuilds all three arrays.
        DataInputStream in=new DataInputStream(new FileInputStream(file));
        byte[] chunk=new byte[9*128];
        try{
            check.reset();
            in.readFully(chunk,0,HEADER+4);
            check.update(chunk,0,HEADER+4);
            for(int i=0;i<HEADER;i++)if(chunk[i]!=header[i])return false;
            int devices=read(chunk,HEADER),previous=-90000000;
            if(devices<0 || devices>count)return false;
            for(int first=0;first<pages;first+=128){
                int entries=Math.min(128,pages-first);
                in.readFully(chunk,0,entries*9);
                check.update(chunk,0,entries*9);
                for(int j=0;j<entries;j++){
                    int pos=j*9,y=read(chunk,pos);
                    if(y<previous || y>90000000 || (chunk[pos+8]&255)>1)return false;
                    previous=y;
                    lastLat[first+j]=y;
                    checks[first+j]=read(chunk,pos+4);
                    section[first+j]=chunk[pos+8]!=0;
                }
            }
            if(file.length()==end+12){
                in.readFully(chunk,0,8);
                check.update(chunk,0,8);
            }
            if(in.readInt()!=(int)check.getValue() || in.read()!=-1)return false;
            cameras=devices;
        }finally{in.close();}
        return true;
    }
    static long available() {
        Runtime rt=Runtime.getRuntime();
        long free=rt.freeMemory(),limit=rt.maxMemory(),allocated=rt.totalMemory();
        return free+Math.max(0L,limit-allocated);
    }
    // The file contains stable ASCII tags. Translate at the reader boundary
    // so changing a voice pack or provider does not change the map format.
    private static int alertKind(int tag) {
        switch(tag) {
            case ('S'<<8)|'C': return 1;
            case ('R'<<8)|'L': return 3;
            case ('B'<<8)|'L': return 11;
            case ('D'<<8)|'M': return 16;
            case ('V'<<8)|'D': return 15;
            case ('P'<<8)|'T': return 17;
            case ('D'<<8)|'P': return 2;
            case ('B'<<8)|'P': return 64;
            case ('B'<<8)|'G': return 65;
            case ('G'<<8)|'W': return 702;
            case ('S'<<8)|'T': return 703;
            case ('R'<<8)|'X': return 706;
            case ('W'<<8)|'C': return 171;
            case ('W'<<8)|'S': return 171;
            case ('P'<<8)|'C': return 107;
            case ('S'<<8)|'S': return 103;
            case ('M'<<8)|'K': return 13;
            case ('B'<<8)|'X': return 106;
            case ('L'<<8)|'C': return 726;
            case ('M'<<8)|'C': return 10;
            case ('P'<<8)|'K': return 18;
            case ('C'<<8)|'P': return 727;
            case ('O'<<8)|'C': return 728;
            case ('P'<<8)|'X': return 7;
            case ('C'<<8)|'H': return 701;
            case ('R'<<8)|'H': return 62;
            case ('R'<<8)|'S': return 721;
            case ('F'<<8)|'D': return 722;
            case ('R'<<8)|'B': return 720;
            case ('T'<<8)|'G': return 723;
            case ('T'<<8)|'B': return 724;
            case ('E'<<8)|'N': return 704;
            case ('E'<<8)|'X': return 705;
            case ('N'<<8)|'O': return 710;
            case ('O'<<8)|'E': return 711;
            // Preserve the evidence in TPR1, present one speed-limit alert.
            case ('S'<<8)|'D':
            case ('S'<<8)|'L': return 725;
            case ('W'<<8)|'K': return 61;
            case ('J'<<8)|'X': return 730;
            case ('J'<<8)|'A': return 731;
            case ('J'<<8)|'G': return 732;
            case ('J'<<8)|'S': return 733;
            case ('J'<<8)|'E': return 734;
            case ('J'<<8)|'R': return 735;
            case ('J'<<8)|'V': return 736;
            case ('R'<<8)|'T': return 737;
            case ('P'<<8)|'H': return 738;
            case ('W'<<8)|'V': return 739;
            case ('J'<<8)|'P': return 740;
            case ('E'<<8)|'A': return 741;
            case ('G'<<8)|'D': return 742;
            case ('L'<<8)|'V': return 743;
            case ('T'<<8)|'U': return 744;
            case ('A'<<8)|'N': return 745;
            case ('N'<<8)|'B': return 746;
            case ('D'<<8)|'B': return 747;
            case ('N'<<8)|'R': return 748;
            case ('N'<<8)|'L': return 749;
            case ('N'<<8)|'D': return 750;
            case ('T'<<8)|'M': return 751;
            case ('U'<<8)|'D': return 752;
            case ('D'<<8)|'D': return 753;
            case ('I'<<8)|'J': return 754;
            case ('R'<<8)|'V': return 755;
            case ('N'<<8)|'E': return 756;
            case ('B'<<8)|'I': return 757;
            case ('O'<<8)|'W': return 758;
            case ('P'<<8)|'F': return 759;
            case ('P'<<8)|'S': return 760;
            case ('R'<<8)|'Z': return 761;
            case ('J'<<8)|'Y': return 762;
            case ('J'<<8)|'L': return 763;
            case ('A'<<8)|'C': return 6;
            case ('M'<<8)|'B': return 5;
            case ('S'<<8)|'H': return 12;
            case ('T'<<8)|'N': return 14;
            case ('A'<<8)|'M': return 43;
            case ('H'<<8)|'P': return 104;
            case ('A'<<8)|'P': return 105;
            case ('A'<<8)|'R': return 108;
            case ('M'<<8)|'P': return 172;
            case ('T'<<8)|'R': return 707;
            case ('T'<<8)|'L': return 709;
            case ('A'<<8)|'S': return 41;
            case ('A'<<8)|'E': return 42;
            default: return 0;
        }
    }
    // Only read the reserved trailer of a tagged RL record. Zero is legacy.
    int junctionControls(int p){
        return small(p+29)==0x5231 && u(p+31)<64?u(p+31):0;
    }
    int kind(int p){return alertKind(small(p+16));}
    private static int pair(byte[] b,int k){return ((b[k]&255)<<8)|(b[k+1]&255);}
    private static int read(byte[] b,int k){return (pair(b,k)<<16)|pair(b,k+2);}
    void closeReads(){
        if(input!=null)try {input.close();}catch(IOException ignored){}finally{input=null;}
    }
    private byte[] page(int i){
        int slot=i&(SLOTS-1);
        byte[] b=cache[slot];
        if(tags[slot]==i+1){if(Diagnostics.active())hits++;return b;}
        long start=Diagnostics.active()?System.currentTimeMillis():-1;
        if(start>=0 && tags[slot]!=0)evictions++;
        tags[slot]=0;
        if(b==null)cache[slot]=b=new byte[PAGE];
        try {
            if(input==null)input=new RandomAccessFile(source,"r");
            int pos=HEADER+i*PAGE,size=Math.min(PAGE,length-pos);
            input.seek(pos);input.readFully(b,0,size);
            check.reset();check.update(b,0,size);
            if((int)check.getValue()!=checks[i])throw new IOException("TPR1 page changed");
            tags[slot]=i+1;
            if(start>=0){
                long ms=Math.max(0,System.currentTimeMillis()-start);
                reads++;readMs+=ms;readMaxMs=Math.max(readMaxMs,ms);
            }
            return b;
        } catch(IOException bad) {closeReads();throw new ReadFailure();}
    }
    static final class ReadFailure extends RuntimeException {}
    int u(int p){int k=p-HEADER;return page(k/PAGE)[k&(PAGE-1)]&255;}
    int small(int p){int k=p-HEADER;return pair(page(k/PAGE),k&(PAGE-1));}
    int word(int p){int k=p-HEADER;return read(page(k/PAGE),k&(PAGE-1));}
    int end(){return length;}
    int first(int lat) {
        int lo=0,hi=lastLat.length;
        while(lo<hi){
            int mid=(lo+hi)>>>1;
            if(lastLat[mid]<lat)lo=mid+1;else hi=mid;
        }
        if(lo==lastLat.length)return length;
        int a=lo*(PAGE/STEP),b=Math.min(count,a+PAGE/STEP);
        while(a<b){
            int mid=(a+b)>>>1;
            if(word(HEADER+mid*STEP+4)<lat)a=mid+1;else b=mid;
        }
        return HEADER+a*STEP;
    }
    int sectionMarker(int id) {
        for(int i=section.length-1;i>=0;i--)if(section[i]) {
            int start=HEADER+i*PAGE;
            for(int p=Math.min(length,start+PAGE)-STEP;p>=start;p-=STEP)
                if(u(p+28)>=2 && word(p)==id)return p;
        }
        return -1;
    }
}
