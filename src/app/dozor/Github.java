package dozor;

import java.io.*;

/** P2869's libcurl handles TLS and redirects. Only the installer supplies the
 * executable and trust roots. The updater receives bytes through a pipe. */
final class Github implements DataUpdate.Source {
    private final File home;
    Github(){this(Resident.HOME);}
    Github(File home){this.home=home;}

    // P2869 mounts /mnt/ota with noexec. As for the HUD worker, use a unique
    // private copy in RAM and remove it even when the update is cancelled.
    private void prepare(File file)throws Exception{
        FileInputStream in=new FileInputStream(new File(home,"tp-fetch"));
        try{
            FileOutputStream out=new FileOutputStream(file);
            try{
                byte[] buf=new byte[4096];
                int n,total=0;
                while((n=in.read(buf))!=-1){
                    total+=n;
                    if(total>262144)throw new IOException();
                    out.write(buf,0,n);
                }
            }finally{out.close();}
        }finally{in.close();}
        Process chmod=Runtime.getRuntime().exec(new String[]{"/bin/chmod","700",file.getAbsolutePath()});
        try{if(chmod.waitFor()!=0)throw new IOException();}
        finally{close(chmod);}
    }
    private static void close(Process p){
        p.destroy();
        try{p.getInputStream().close();}catch(IOException ignored){}
        try{p.getOutputStream().close();}catch(IOException ignored){}
        try{p.getErrorStream().close();}catch(IOException ignored){}
    }
    public void get(String path,OutputStream out,DataUpdate.Guard car,int limit)throws Exception{
        car.check();
        File helper=File.createTempFile("tp-fetch-", ".arm",new File("/tmp/"));
        Process p=null;
        try{
            prepare(helper);
            car.check();
            p=Runtime.getRuntime().exec(new String[]{helper.getAbsolutePath(),
                new File(home,"github-ca.pem").getAbsolutePath(),path,Integer.toString(limit)});
            InputStream in=p.getInputStream();
            byte[] buf=new byte[4096];
            int n;
            while((n=in.read(buf))!=-1){
                car.check();
                if(n>limit)throw new DataUpdate.Invalid();
                out.write(buf,0,n);
                limit-=n;
            }
            int result=p.waitFor();
            car.check();
            if(result==3)throw new DataUpdate.NoRelease();
            if(result==2)throw new DataUpdate.Invalid();
            if(result!=0)throw new IOException();
        }finally{
            if(p!=null)close(p);
            helper.delete();
        }
    }
}
