package dozor;

import java.io.*;
import java.util.Arrays;

/** Stream the same mono, 48 kHz, signed little-endian samples as Pcm.wav. */
final class WaveWriter {
    static final int BLOCK=8192;

    private static void le(DataOutputStream out,int value) throws IOException {
        out.write(value); out.write(value>>>8); out.write(value>>>16); out.write(value>>>24);
    }
    static void write(Pcm.Layout layout,int level,File wav) throws IOException {
        write(layout,level,wav,null);
    }
    static void write(Pcm.Layout layout,int level,File wav,NavAudio nav) throws IOException {
        if(level<0 || level>100)throw new IOException("Invalid level");
        byte[] chunk=new byte[BLOCK];
        // Only the header is built byte by byte. PCM already arrives in blocks.
        DataOutputStream out=new DataOutputStream(new BufferedOutputStream(new FileOutputStream(wav),44));
        RandomAccessFile bank=null;
        try {
            out.writeBytes("RIFF"); le(out,36+layout.total); out.writeBytes("WAVEfmt "); le(out,16);
            le(out,0x00010001); le(out,48000); le(out,96000); le(out,0x00100002);
            out.writeBytes("data"); le(out,layout.total);
            // TPV1 clips share a single file. Keep its descriptor local to
            // this phrase and verify each clip separately, before scaling.
            if(layout.checks!=null)bank=new RandomAccessFile(layout.files[0],"r");
            java.util.zip.CRC32 crc=bank==null?null:new java.util.zip.CRC32();
            for(int i=0;i<layout.files.length;i++) {
                if(i>0 && layout.gapBytes!=0) {
                    Arrays.fill(chunk,(byte)0);
                    for(int left=layout.gapBytes;left>0;left-=BLOCK)
                        out.write(chunk,0,Math.min(left,BLOCK));
                }
                RandomAccessFile in=bank!=null?bank:new RandomAccessFile(layout.files[i],"r");
                try {
                    if(crc!=null){crc.reset();in.seek(layout.offsets[i]);}
                    for(int left=layout.sizes[i];left>0;left-=BLOCK) {
                        if(nav!=null && !nav.preparing())throw new InterruptedIOException("NAV");
                        int n=Math.min(left,BLOCK);
                        in.readFully(chunk,0,n);
                        if(crc!=null)crc.update(chunk,0,n);
                        if(level!=100)for(int j=0;j<n;j+=2) {
                            int sample=((chunk[j]&255)|(chunk[j+1]<<8))*level/100;
                            chunk[j]=(byte)sample; chunk[j+1]=(byte)(sample>>8);
                        }
                        out.write(chunk,0,n);
                    }
                    if(crc!=null && (int)crc.getValue()!=layout.checks[i])throw new IOException("TPV1 CRC");
                } finally {if(bank==null)in.close();}
            }
        } finally {
            try{if(bank!=null)bank.close();}finally{out.close();}
        }
    }
}
