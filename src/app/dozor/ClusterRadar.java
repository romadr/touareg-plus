package dozor;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

/** Publishes the arrow and radar sign together for the Classic map overlay. */
final class ClusterRadar {
    private static final int MAX_AGE=2200, WRITE_INTERVAL=250, LEASE_INTERVAL=800;
    private static final class Reading {
        final int tile,metres;
        final long observed;
        Reading(int tile,int metres,long observed){
            this.tile=tile;this.metres=metres;this.observed=observed;
        }
    }

    private final File path;
    private volatile Reading latest;
    // The resident worker owns the preview and performs all I/O.
    private Reading preview;
    private int previewArrow,previewTurnMetres,sentArrow,sentTurnMetres,sentTile,sentMetres;
    private boolean previewActive;
    private long writtenAt=-1,retryAt=-1;
    private boolean ownsFile;

    ClusterRadar(File path){this.path=path;}
    void offer(int tile,int metres,long observed){
        latest=reading(tile,metres,observed);
    }

    void preview(int arrow,int turnMetres,int tile,int metres,long observed){
        preview=reading(tile,metres,observed);
        previewArrow=arrow;
        previewTurnMetres=turnMetres;
        previewActive=true;
    }

    void endPreview(){previewActive=false;preview=null;}

    private static Reading reading(int tile,int metres,long observed){
        return metres<=0?null:new Reading(tile,Math.max(10,((metres+5)/10)*10),observed);
    }

    void flush(long now,int arrow,int turnMetres){
        if(retryAt>=0 && now<retryAt && retryAt-now<=1000)return;
        Reading reading=previewActive?preview:latest;
        boolean sign=reading!=null && LiveFeed.fresh(now,reading.observed,MAX_AGE);
        if(previewActive){
            arrow=sign?previewArrow:0;
            turnMetres=sign?previewTurnMetres:0;
        }
        int tile=sign?reading.tile+1:0,metres=sign?reading.metres:0;
        if(arrow==0 && !sign){
            if(ownsFile && !clear())retryAt=now+1000;
            return;
        }
        long age=now-writtenAt;
        if(writtenAt>=0 && age>=0 && (age<WRITE_INTERVAL ||
            arrow==sentArrow && turnMetres==sentTurnMetres && tile==sentTile &&
            metres==sentMetres && age<LEASE_INTERVAL))return;
        // QNX /tmp need not support rename. Write one bounded record with a
        // terminator. Classic ignores incomplete reads and expires old data.
        ownsFile=true;
        try {
            byte[] data=(arrow+" "+tile+" "+metres+" "+now+" "+turnMetres+"\n").getBytes("US-ASCII");
            FileOutputStream out=new FileOutputStream(path);
            try{out.write(data);}finally{out.close();}
            sentArrow=arrow;sentTurnMetres=turnMetres;sentTile=tile;sentMetres=metres;
            writtenAt=now;retryAt=-1;
        }catch(IOException unavailable){retryAt=now+1000;}
        catch(SecurityException unavailable){retryAt=now+1000;}
    }

    private boolean clear(){
        try{
            if(!path.delete() && path.exists())return false;
        }catch(SecurityException unavailable){return false;}
        ownsFile=false;writtenAt=retryAt=-1;
        return true;
    }

    void close(){if(ownsFile)clear();}
}
