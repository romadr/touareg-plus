#define _POSIX_C_SOURCE 200809L
#include <assert.h>
#include <fcntl.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>

static long long now=10000;
static long long mono_ms(void){return now;}
static struct Shared {unsigned flags;} shm={1},*g_shm=&shm;
static int g_rx_stop,g_cfg_va=18,g_night=1,st_ui,stop,show,va,night,idr,fail;
static void show_cluster_ui(void){show++;}
static void send_cluster_night(int n){assert(n==1);night++;}

static int send_cmd(const char *cmd,void *arg){
    assert(!arg);
    if(!strcmp(cmd,"stopUI")){stop++;return fail;}
    assert(!strcmp(cmd,"forceKeyFrame"));idr++;return 0;
}
static void send_cmd_ex(const char *cmd,void *arg,const char *k,int area,const char *time,int ms,int n){
    assert(!strcmp(cmd,"updateViewArea") && !arg && !strcmp(k,"viewAreaIndex") && area==18);
    assert(!strcmp(time,"animationDurationMillis") && !ms && n==1);va++;
}
#include "map_receiver.h"
static struct { int frames_decoded,frames_displayed; } g_dec;
#include "metrics.h"
static void mark(const char *path){
    int fd=open(path,O_WRONLY|O_CREAT,0600);assert(fd>=0);close(fd);
}
static int session(void){
    int fd=open("test/tp_map_rx",O_RDONLY);
    char flag;
    assert(fd>=0 && read(fd,&flag,1)==1);close(fd);return flag-'0';
}
static void tick(int ms){now+=ms;tp_tick_rx();}
static void frame(int key){
    const unsigned char au[]={0,0,0,1,0x65};
    tp_rx_frame(sizeof au);
    assert(tp_publish(key,au,sizeof au));
}
int main(void){
    const char *vw="test/touarego_native_map", *hidden="test/tp_map_hidden";
    tp_init_rx();
    mark(vw);tick(10000);tick(10000);
    assert(!session() && !stop && !show && !idr);unlink(vw);
    mark("test/c11_yandex_diag.dozor");mark("test/tp_map_top");
    st_ui=1;frame(1);tick(500);
    assert(session()==1);
    frame(0);tick(9000);
    assert(idr==0);
    for(int i=0;i<20;i++)frame(i==0);
    assert(access("test/tp_on.done",F_OK));
    mark(hidden);tick(250);tick(1500);frame(1);frame(0);
    tick(2400);assert(!stop);
    tick(250);
    assert(stop==1 && tp_silent && !shm.flags && session()==2);
    assert(access("test/tp_off.done",F_OK));
    assert(!tp_publish(1,NULL,0));
    tick(20000);assert(!show && stop==1);
    unlink(hidden);tick(250);
    assert(show==1 && va==1 && idr==1 && night==1 && !tp_silent && !shm.flags);
    assert(!tp_publish(0,NULL,0));frame(1);tick(250);
    assert(shm.flags && session()==1);
    mark(vw);tick(250);tick(2200);unlink(vw);tick(250);
    assert(stop==1);
    mark(vw);tick(250);tick(1400);frame(1);frame(0);tick(2700);
    assert(stop==2 && session()==2 && access("test/tp_vw.done",F_OK));
    tp_wake=1;tick(250);
    assert(show==2 && rxp.power.bypass);
    tick(2500);assert(show==3);tick(3600);assert(show==4 && shm.flags);
    tick(20000);assert(stop==2 && show==4);
    tp_end_rx();assert(session()==0);
    tp_init_rx();frame(1);tick(250);fail=1;tick(4100);
    assert(tp_wake && stop==3);tick(250);assert(show==5);
    tp_end_rx();assert(!session() && !tp_silent && !tp_wake);
    tp_snapshot(1000);
    assert(access("test/tp_perf_rx",F_OK) && access("test/tp_perf_out",F_OK));
    mark("test/tp_perf_on");
    tp.ready=1025;
    tp_success(1050,1);tp_success(1070,0);tp_success(1150,1);tp_success(1410,1);
    tp_snapshot(1500);
    assert(tp.posts==3 && tp.refresh==1 && tp.max_gap==260 && tp.gap100==2 && tp.gap250==1);
    fail=0;unlink(vw);
    tp_init_rx();st_ui=1;tick(200);frame(1);tick(250);frame(0);
    mark(hidden);tick(250);tick(4100);
    assert(rxp.pauses==1);
    tp_rx_frame(77);unlink(hidden);tick(1000);
    assert(rxp.shows==1 && rxp.paused==1000);
    tick(150);frame(1);tick(250);
    assert(rxp.resume==150 && rxp.skipped==1 && rxp.published==3 && rxp.bytes==92);
    tp_end_rx();
    struct timespec expired[2]={{1,0},{1,0}};
    assert(!utimensat(AT_FDCWD,"test/tp_perf_on",expired,0) && !tp_measuring());
    puts("PASS native counters, real posts vs refresh, gaps, IDR resume, diagnostic lease expiry");
    puts("PASS cluster pause, zero-input wake, IDR gate, heartbeat fallback, no recording with legacy markers and disconnect");
}
