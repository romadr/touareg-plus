package dozor;

import java.io.*;
import java.util.zip.*;

/** A data-only source opened on a manual update. No extraction to the card. */
final class SdUpdate implements DataUpdate.Source {
    static final String NAME="TouaregPlus-Data.zip";
    static final String MANIFEST="ru-tpr1.manifest";
    static final class BadCard extends IOException {}
    static final class TwoCards extends IOException {}
    private final ZipFile zip;
    private final byte[] buffer=new byte[4096];
    private SdUpdate(ZipFile zip){this.zip=zip;}

    static File[] slots(){return new File[]{new File("/fs/sda0"),new File("/fs/sdb0")};}

    static File find(File[] slots)throws IOException {
        File selected=null;
        for(int i=0;i<slots.length;i++){
            File file=new File(slots[i],NAME);
            if(!file.exists())continue;
            if(selected!=null)throw new TwoCards();
            if(!file.isFile())throw new BadCard();
            selected=file;
        }
        return selected;
    }

    // Only the builder's small three-member ZIP32 directory is supported.
    // Bound the directory before letting the embedded JVM allocate its index.
    private static void checkDirectory(File file)throws IOException{
        RandomAccessFile in=new RandomAccessFile(file,"r");
        try{
            long size=in.length();
            if(size<22 || size>17*1024*1024)throw new BadCard();
            in.seek(size-22);
            // EOCD signature, disk numbers zero, three entries on this disk and total.
            if(in.readInt()!=0x504b0506 || in.readInt()!=0 ||
               in.readInt()!=0x03000300)throw new BadCard();
            long bytes=little32(in), offset=little32(in);
            if(bytes<138 || bytes>1024 || offset+bytes!=size-22 || in.readShort()!=0)
                throw new BadCard();
        }finally{in.close();}
    }
    private static long little32(RandomAccessFile in)throws IOException{
        long n=0;
        for(int i=0;i<32;i+=8)n|=(long)in.readUnsignedByte()<<i;
        return n;
    }

    static String install(CameraApp app,File file,DataUpdate.Guard guard)throws Exception{
        guard.check();
        try{
            checkDirectory(file);
            ZipFile zip=new ZipFile(file);
            try{
                if(zip.size()!=3)throw new BadCard();
                return DataUpdate.install(app,new SdUpdate(zip),guard);
            }finally{zip.close();}
        }catch(DataUpdate.Cancelled e){throw e;}
         catch(DataUpdate.Disk e){throw e;}
         catch(IOException e){throw new BadCard();}
         catch(IllegalArgumentException e){throw new BadCard();}
    }

    // Names come only from the fixed manifest or the validated TPR1 contract.
    public void get(String path,OutputStream out,DataUpdate.Guard guard,int limit)throws IOException{
        guard.check();
        String name=path.substring(path.lastIndexOf('/')+1);
        ZipEntry entry=zip.getEntry(name);
        if(entry==null || entry.isDirectory() || !entry.getName().equals(name) ||
           entry.getSize()<=0 || entry.getSize()>limit ||
           (!name.equals(MANIFEST) && entry.getSize()!=limit))throw new BadCard();
        CRC32 crc=new CRC32();
        int total=0;
        InputStream input=zip.getInputStream(entry);
        if(input==null)throw new BadCard();
        try{
            int n;
            while((n=input.read(buffer))!=-1){
                guard.check();
                if(n>limit-total)throw new BadCard();
                out.write(buffer,0,n);
                crc.update(buffer,0,n);
                total+=n;
            }
        }finally{input.close();}
        if(total!=entry.getSize() || crc.getValue()!=entry.getCrc())throw new BadCard();
    }
}
