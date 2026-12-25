package dozor;

import java.io.*;

/** Owned by the resident, independent of radar, GPS, the settings page and SD. */
final class StartStop {
    static final int STOCK=0, OFF=1;
    static final int UNKNOWN=-1, DISABLED=0, ENABLED=1;
    private static final String[] LABEL={"Не влиять","Откл. при старте"};
    private final File file;
    private int mode;
    private boolean saveError,started,done,waiting;
    private long start,changed,sent,retry;
    private int backoff=1000;
    private StartStopVW.Sample observed;
    private StartStopVW.Ignition key;
    private StartStopVW session;

    StartStop(File root){
        File dir=new File("/mnt/ota/app");
        if(!root.equals(Resident.HOME) || !dir.isDirectory())dir=root;
        file=new File(dir,"touareg-plus-startstop");
        mode=STOCK;
        try {
            if(!file.exists()){mode=OFF;return;}
            int value=read(file);
            mode=value/3==OFF?OFF:STOCK; // Legacy memory profiles become passive.
        } catch(Exception bad){saveError=true;}
    }
    private static int read(File path)throws IOException {
        DataInputStream in=new DataInputStream(new FileInputStream(path));
        try {
            int v=in.readInt();
            int data=v&255;
            if((v>>>16)!=0x5450 || data>8 || ((v>>>8)&255)!=(255-data) || in.read()!=-1)
                throw new IOException("profile");
            return data;
        } finally {in.close();}
    }
    synchronized String label(){return saveError?"Ошибка сохранения":LABEL[mode];}
    synchronized void cycle(){
        int selected=mode==OFF?STOCK:OFF;
        try {
            int data=selected*3;
            File tmp=new File(file.getPath()+".new");
            DataOutputStream out=new DataOutputStream(new FileOutputStream(tmp));
            try {out.writeInt(0x54500000 | ((255-data)<<8) | data);} finally {out.close();}
            if(read(tmp)!=data || !tmp.renameTo(file) || read(file)!=data)throw new IOException("save");
            mode=selected;saveError=false;done=true;waiting=false;
            if(dozor.Diagnostics.active())Resident.report("startstop=profile next_boot="+mode);
        } catch(Exception error){saveError=true;if(dozor.Diagnostics.active())Resident.report("startstop=save_error");}
    }
    synchronized void close(){
        if(session!=null){session.close();session=null;}
        if(key!=null){key.close();key=null;}
        observed=null;
    }
    // Unknown on older cars without the optional state event, idle, or available.
    // Never issue a command during automatic stop, restart, fault or switched-off.
    static boolean canRequest(int state){return state==-1 || state==0 || state==1;}
    synchronized int interval(){return mode==OFF && !saveError && (!done || waiting)?250:1000;}
    private void finish(String why){
        done=true;waiting=false;
        if(dozor.Diagnostics.active())Resident.report("startstop="+why);
    }
    synchronized void tick(long now){
        long tickStart=System.currentTimeMillis();
        if(mode==STOCK || saveError){close();return;}
        if(now<retry && retry-now<=15000)return;
        try{
            if(key==null){
                if(done)return;
                key=new StartStopVW.Ignition();
                key.open();
            }
            boolean falling=key.takeOff();
            if(started && (falling || !key.on())){
                finish("end_cycle");close();return;
            }
            if(!key.on())return;
            if(!started){
                started=true;start=now;
                if(dozor.Diagnostics.active())Resident.report("startstop=service_start kl15=1");
            }
            if(!done && (now<start || now-start>45000))finish("expired");
            if(session==null){
                if(done){close();return;}
                session=new StartStopVW();
                session.open();
            }
            if(session.failed())throw new IllegalStateException("CarEco");
            StartStopVW.Sample s=session.sample();
            if(s!=observed){
                observed=s;changed=now;
                if(dozor.Diagnostics.active())Resident.report("startstop=sample dsi="+s.state+" allowed="+s.allowed+
                    " state8="+s.engine+" changedEA="+s.manual+" armed="+!done);
            }
            if(waiting){
                if(s.engine==6 || (s.engine==-1 && s.state==DISABLED))
                    finish("confirmed");
                else if(now<sent || now-sent>=4000)finish("no_ack");
            }
            // Leave the listeners attached for manual Car Bar changes. No polling.
            if(done)return;
            if(s.manual){finish("driver_change");return;}
            if(s.engine==6){finish("state8_off");return;}
            if(s.engine>1){finish("state8_block");return;}
            if(s.state==DISABLED){finish("ea_off");return;}
            if(!s.allowed || s.state==UNKNOWN || now<changed || now-changed<1500)return;
            int asl=session.asl();
            if(dozor.Diagnostics.active())Resident.report("startstop=check dsi="+s.state+" asl="+asl+" state8="+s.engine);
            key.refresh();
            if(s!=session.sample() || session.failed())return;
            if(!key.currentCycle()){finish("cancelled");return;}
            if(asl==1){finish("asl_off");return;}
            done=true;
            long before=System.currentTimeMillis();
            if(session.disable(s,key)){
                // Include time spent binding and reading ASL before the call.
                sent=now+Math.max(0,System.currentTimeMillis()-tickStart);
                waiting=true;
                if(dozor.Diagnostics.active())Resident.report("startstop=request_off raw=false callMs="+(System.currentTimeMillis()-before));
            }else finish("cancelled");
        }catch(Throwable unavailable){
            if(waiting || (session!=null && session.sample().manual))done=true;
            waiting=false;
            if(dozor.Diagnostics.active())Resident.report("startstop=unavailable type="+unavailable.getClass().getName());
            close();
            // A transient service binding failure must not consume the startup window.
            if(started && (now<start || now-start>=45000))done=true;
            retry=now+backoff;backoff=Math.min(15000,backoff*2);
        }
    }
}
