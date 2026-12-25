#include "map_power.h"
#include "perf.h"
/* Only these two flags cross threads. A keepalive timeout can request a
 * return to normal video, but it can never simulate a phone heartbeat. */
static volatile int tp_silent, tp_wake;
typedef struct {
    MapPower power;
    long long next, heartbeat, last;
    long long start,report,first,idr,resume,paused;
    unsigned long long bytes;
    unsigned frames,published,keys,skipped,waited,pauses,shows,retries,fallbacks,slow,gap;
    int live;
} TPReceiver;
static TPReceiver rxp;

/* All timestamps use the renderer's monotonic clock. No per-frame writes.
 * The stream may still receive data while local publication is paused. */
static void tp_rx_report(long long now,int force){
    if(!force && now<rxp.report)return;
    rxp.report=now+5000;
    if(!tp_measuring())return;
    MapPower *p=&rxp.power;
    char b[384];
    int n=snprintf(b,sizeof b,
        "%d %lld %lld %d %d %d %u %llu %u %u %u %u %u %u %u %u %u %u %lld %lld %lld %lld %lld\n",
        (int)getpid(),rxp.start,now,p->mode,p->reason,p->bypass,rxp.frames,rxp.bytes,
        rxp.published,rxp.keys,rxp.skipped,rxp.waited,rxp.pauses,rxp.shows,rxp.retries,
        rxp.fallbacks,rxp.slow,rxp.gap,tp_cpu_ms(),rxp.first,rxp.idr,rxp.resume,
        rxp.paused+(p->mode==MAP_PAUSED?now-p->action:0));
    tp_sample("/tmp/tp_perf_rx",b,n,sizeof b);
}

static int tp_recent(const char *name, long seconds){
    struct stat st;
    struct timespec t;
    if(stat(name,&st)!=0 || clock_gettime(CLOCK_REALTIME,&t)!=0)return 0;
    return t.tv_sec>=st.st_mtime && t.tv_sec-st.st_mtime<=seconds;
}
/* Presence of clusterd, a PPS file or a layer in the display cache is not
 * evidence of a live phone. Only this socket's reader renews the lease.
 * 1 = publishing, 2 = intentionally paused, 0 = disconnected. */
static void tp_session(int mode){
    int fd=open("/tmp/tp_map_rx",O_CREAT|O_WRONLY,0644);
    if(fd>=0){write(fd,&"012"[mode],1);close(fd);}
}
static void tp_end_rx(void){
    tp_session(0);
    tp_rx_report(mono_ms(),1);
    tp_silent=tp_wake=0;
}
static void tp_init_rx(void){
    tp_session(0);
    memset(&rxp,0,sizeof rxp);
    rxp.start=mono_ms();
    rxp.first=rxp.idr=rxp.resume=-1;
    tp_wake=tp_silent=0;
}
static void tp_show_map(void){
    show_cluster_ui();
    send_cluster_night(g_night<0?0:g_night);
    send_cmd_ex("updateViewArea",NULL,"viewAreaIndex",g_cfg_va,"animationDurationMillis",0,1);
    send_cmd("forceKeyFrame",NULL);
    st_ui=1;
}
static void tp_tick_rx(void){
    long long now=mono_ms();
    if(now<rxp.next || g_rx_stop)return;
    rxp.next=now+200;
    int vw=tp_recent("/tmp/touarego_native_map",3);
    int hidden=tp_recent("/tmp/tp_map_hidden",4);
    int reason=vw?1:hidden?2:0;
    MapPower *p=&rxp.power;
    long long prior=p->action;
    int action=map_step(p,now,reason,st_ui,tp_wake);
    if(action==MAP_STOP){
        rxp.pauses++;
        tp_wake=0;tp_silent=1;
        if(g_shm)g_shm->flags=0;
        int rc=send_cmd("stopUI",NULL);
        st_ui=0;
        if(rc!=0){tp_wake=1;}
    }else if(action!=MAP_KEEP){
        if(action==MAP_SHOW){rxp.shows++;rxp.paused+=now-prior;rxp.resume=-1;}
        if(action==MAP_RETRY)rxp.retries++;
        if(action==MAP_FALLBACK)rxp.fallbacks++;
        tp_silent=0;tp_wake=0;
        tp_show_map();
        if(action==MAP_FALLBACK && g_shm)g_shm->flags=1;
    }
    if(action!=MAP_KEEP || now>=rxp.heartbeat){
        rxp.heartbeat=now+1000;
        tp_session(p->mode!=MAP_LIVE?2:st_ui && rxp.last && now-rxp.last<4000?1:0);
        tp_rx_report(now,action!=MAP_KEEP);
    }

}
static int tp_publish(int key,const uint8_t *data,unsigned size){
    MapPower *p=&rxp.power;
    if(p->mode==MAP_PAUSED){return 0;}
    if(p->mode==MAP_RESUMING){
        if(!key){rxp.waited++;return 0;}
        rxp.resume=rxp.last-p->action;
        rxp.report=0;
        p->mode=MAP_LIVE;rxp.heartbeat=0;
        if(g_shm)g_shm->flags=1;
    }
    if(key && !rxp.keys++){rxp.idr=rxp.last-rxp.start;rxp.report=0;}
    rxp.published++;
    return 1;
}
static void tp_rx_frame(unsigned bytes){
    long long now=mono_ms();
    if(!rxp.frames++)rxp.first=now-rxp.start;
    else if(rxp.power.mode==MAP_LIVE){
        unsigned gap=(unsigned)(now-rxp.last);
        rxp.slow+=gap>=100;
        if(gap>rxp.gap)rxp.gap=gap;
    }
    if(rxp.power.mode==MAP_PAUSED)rxp.skipped++;
    rxp.bytes+=bytes;
    if(!rxp.live || now-rxp.last>=4000)rxp.heartbeat=0;
    rxp.live=1;rxp.last=now;
}
