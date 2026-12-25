package dozor;

import java.security.MessageDigest;

/** Streaming SHA-256 for J9 profiles without a SHA-256 provider.
 * NIST FIPS 180-4, sections 4.2.2, 5 and 6.2.
 * https://doi.org/10.6028/NIST.FIPS.180-4 */
final class MapSha256 extends MessageDigest {
    private static final int[] INITIAL={
        0x6a09e667,0xbb67ae85,0x3c6ef372,0xa54ff53a,0x510e527f,0x9b05688c,0x1f83d9ab,0x5be0cd19
    };
    private static final int[] K={
        0x428a2f98,0x71374491,0xb5c0fbcf,0xe9b5dba5,0x3956c25b,0x59f111f1,0x923f82a4,0xab1c5ed5,
        0xd807aa98,0x12835b01,0x243185be,0x550c7dc3,0x72be5d74,0x80deb1fe,0x9bdc06a7,0xc19bf174,
        0xe49b69c1,0xefbe4786,0x0fc19dc6,0x240ca1cc,0x2de92c6f,0x4a7484aa,0x5cb0a9dc,0x76f988da,
        0x983e5152,0xa831c66d,0xb00327c8,0xbf597fc7,0xc6e00bf3,0xd5a79147,0x06ca6351,0x14292967,
        0x27b70a85,0x2e1b2138,0x4d2c6dfc,0x53380d13,0x650a7354,0x766a0abb,0x81c2c92e,0x92722c85,
        0xa2bfe8a1,0xa81a664b,0xc24b8b70,0xc76c51a3,0xd192e819,0xd6990624,0xf40e3585,0x106aa070,
        0x19a4c116,0x1e376c08,0x2748774c,0x34b0bcb5,0x391c0cb3,0x4ed8aa4a,0x5b9cca4f,0x682e6ff3,
        0x748f82ee,0x78a5636f,0x84c87814,0x8cc70208,0x90befffa,0xa4506ceb,0xbef9a3f7,0xc67178f2
    };
    private final int[] state=new int[8],w=new int[64];
    private final byte[] tail=new byte[64];
    private long bytes;

    MapSha256(){super("SHA-256");engineReset();}
    protected int engineGetDigestLength(){return 32;}
    protected void engineReset(){
        System.arraycopy(INITIAL,0,state,0,8);
        bytes=0;
    }
    protected void engineUpdate(byte value){
        tail[(int)bytes&63]=value;
        if((++bytes&63)==0)block(tail,0);
    }
    protected void engineUpdate(byte[] data,int off,int len){
        int used=(int)bytes&63;
        bytes+=len;
        if(used!=0){
            int n=Math.min(64-used,len);
            System.arraycopy(data,off,tail,used,n);
            if(used+n<64)return;
            block(tail,0);
            off+=n;len-=n;
        }
        // Consume full blocks directly from the SD or network read buffer.
        while(len>=64){block(data,off);off+=64;len-=64;}
        if(len!=0)System.arraycopy(data,off,tail,0,len);
    }
    protected byte[] engineDigest(){
        long bits=bytes<<3;
        engineUpdate((byte)0x80);
        while((bytes&63)!=56)engineUpdate((byte)0);
        for(int shift=56;shift>=0;shift-=8)engineUpdate((byte)(bits>>>shift));
        byte[] result=new byte[32];
        for(int i=0;i<32;i++)result[i]=(byte)(state[i/4]>>>(24-8*(i%4)));
        engineReset();
        return result;
    }
    private static int rotate(int x,int n){return (x>>>n)|(x<<(32-n));}
    private void block(byte[] data,int off){
        for(int i=0;i<16;i++,off+=4){
            w[i]=(data[off]<<24)|((data[off+1]&255)<<16)|((data[off+2]&255)<<8)|(data[off+3]&255);
        }
        for(int i=16;i<64;i++){
            int x=w[i-15],y=w[i-2];
            int s0=rotate(x,7)^rotate(x,18)^(x>>>3);
            int s1=rotate(y,17)^rotate(y,19)^(y>>>10);
            w[i]=w[i-16]+s0+w[i-7]+s1;
        }
        int a=state[0],b=state[1],c=state[2],d=state[3];
        int e=state[4],f=state[5],g=state[6],h=state[7];
        for(int i=0;i<64;i++){
            int sum1=rotate(e,6)^rotate(e,11)^rotate(e,25);
            int choose=(e&f)^(~e&g);
            int t1=h+sum1+choose+K[i]+w[i];
            int sum0=rotate(a,2)^rotate(a,13)^rotate(a,22);
            int majority=(a&b)^(a&c)^(b&c);
            int t2=sum0+majority;
            h=g;g=f;f=e;e=d+t1;d=c;c=b;b=a;a=t1+t2;
        }
        state[0]+=a;state[1]+=b;state[2]+=c;state[3]+=d;
        state[4]+=e;state[5]+=f;state[6]+=g;state[7]+=h;
    }
}
