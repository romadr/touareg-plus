package dozor;

import vwcn.CameraHud;

/** Finite visual previews with a shared parked-vehicle subscription. */
final class HudDemo {
    static final int RADAR=1,NAV=2,CLUSTER=3;
    private static final int STEP=4200,SAMPLE=700;
    private static final int[] RADAR_METRES={600,500,300,150,70,30};
    private static final int[] TURN_METRES={270,220,150,90,50,20};
    private static final int[] KINDS={1,726,1,710,61,1,703};
    private static final int[] LIMITS={60,0,80,0,0,40,0};
    private static final int[] TURNS={1,23,50,30,22,3,4,12};
    private static final int[] CLUSTER_SIGNS={0,4,3};
    private static final int[] CLUSTER_METRES={1240,880,390,100,70};
    private static final int[] CLUSTER_TURN_METRES={1860,1280,950,410,160};
    private final ClusterRadar cluster;
    private volatile int wanted,failed;
    private volatile String message;
    private volatile int step=-1;
    private HudWatch.Park park;
    private int mode;
    private long opened,started;
    private String geometry;

    HudDemo(ClusterRadar cluster){this.cluster=cluster;}

    void press(int which){
        if(which<RADAR || which>CLUSTER)return;
        if(which==wanted){stop();return;}
        if(!Resident.menuAllowed()){failed=which;message="Только в P";wanted=0;return;}
        failed=0;step=-1;wanted=which;
    }
    void stop(){wanted=failed=0;}
    void stopHud(){if(wanted!=CLUSTER)stop();}
    String label(int which){
        if(wanted!=which)return failed==which?message:"Запустить";
        int i=step;
        return i<0?"Отмена":"Стоп · "+(i+1)+"/"+length(which);
    }
    private static int length(int kind){
        if(kind==CLUSTER)return CLUSTER_SIGNS.length*2;
        return kind==RADAR?KINDS.length:TURNS.length;
    }
    private void release(){
        if(mode==CLUSTER)cluster.endPreview();
        if(park!=null){
            if(mode!=CLUSTER)CameraHud.stopDemo(park);
            park.close();park=null;
        }
        step=-1;mode=0;geometry=null;
    }
    void close(){stop();release();}
    private void finish(String reason){
        if(mode==wanted){
            message=reason;failed=reason==null?0:mode;wanted=0;
            if(dozor.Diagnostics.active())Resident.report("hud=demo_end mode="+mode+" status="+(reason==null?"ok":reason));
        }
        release();
    }
    void tick(long now){
        try{
            int requested=wanted;
            if(mode!=requested){
                if(requested==0){release();return;}
                if(mode==CLUSTER)cluster.endPreview();
                else if(requested==CLUSTER && park!=null)CameraHud.stopDemo(park);
                mode=requested;opened=now;started=-1;step=-1;
                // Switching demonstrations needs no second subscription or window.
                if(park==null){
                    park=new HudWatch.Park();
                    park.open();
                }
            }
            if(park==null)return;
            if(!Resident.menuAllowed() || now<opened){finish("Только в P");return;}
            park.refreshSpeed();
            if(!park.ready()){
                if(started>=0 || now-opened>=2000)finish("Только в P");
                return;
            }
            if(started<0){
                if(now-opened>=2000){finish("Повторить");return;}
                started=now;
                if(dozor.Diagnostics.active())Resident.report("hud=demo_begin mode="+mode);
            }
            long elapsed=now-started;
            if(elapsed<0 || elapsed>=length(mode)*STEP){finish(null);return;}
            int i=(int)elapsed/STEP;
            int j=(int)elapsed%STEP/SAMPLE;
            if(i!=step){
                geometry=mode==NAV?scenario(i):null;
                step=i;
            }
            if(wanted!=mode){release();return;}
            if(mode==CLUSTER){
                int sign=CLUSTER_SIGNS[i/2];
                if(j<CLUSTER_METRES.length)
                    cluster.preview((1<<17)|(TURNS[i]<<11)|511,
                        CLUSTER_TURN_METRES[j],HudSign.tile(KINDS[sign],LIMITS[sign]),CLUSTER_METRES[j],now);
                else cluster.preview(0,0,0,0,now);
                return;
            }
            boolean shown=mode==RADAR?
                CameraHud.demo(park,RADAR_METRES[j],HudSign.tile(KINDS[i],LIMITS[i]),HudSign.title(KINDS[i]),null,0):
                CameraHud.demo(park,TURN_METRES[j],0,null,geometry,(i%2==0)?RADAR_METRES[j]:0);
            if(!shown)finish("HUD занят");
        }catch(Throwable unavailable){finish("Нет данных");}
    }
    // Compact, in-memory iAP2 snapshots exercise the same parser as a phone.
    private static String scenario(int i){
        int type=TURNS[i];
        StringBuffer b=new StringBuffer(384);
        b.append("@cluster_cp\nsession_active:b:true\nroute_state:n:1\nsource_supports_rg:n:1\n")
         .append("current_slot:n:0\nslot_0_iap_idx:n:1\nslot_0_driving_side:n:0\nslot_0_type:n:").append(type)
         .append("\nslot_count:n:").append(type==3?2:1).append("\n");
        if(type==50)b.append("slot_0_exit_angle:n:52\nslot_0_junction_angles:s:-120,-58,0,52,110\n");
        if(type==30)b.append("slot_0_junction_type:n:1\nslot_0_exit_angle:n:-88\nslot_0_junction_angles:s:-88,-25,40,98,130\n");
        if(type==3)b.append("slot_1_iap_idx:n:2\nslot_1_type:n:2\nslot_1_junction_type:n:0\n");
        if(type==22){
            b.append("lane_active:b:true\nlane_count:n:8\n");
            for(int lane=0;lane<8;lane++){
                String p="lane_"+lane+"_";
                b.append(p).append("pos:n:").append(lane).append('\n');
                b.append(p).append("status:n:").append(lane<2?2:0).append('\n');
                b.append(p).append("dir:n:").append(lane<2?-45:lane==7?90:0).append('\n');
                if(lane==1)b.append(p).append("angles:s:-45,0\n");
            }
        }
        return b.append("dist_to_maneuver:n:").toString();
    }
}
