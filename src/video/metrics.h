#include "perf.h"
/* Parser-thread totals since startup. Reposts of an old picture are never
 * counted as new frames. Keep TP1 post and gap definitions for comparison. */
static struct {
    unsigned posts,refresh,no_dst,no_slot,bad_decode,blit_fail,post_fail;
    unsigned max_gap,gap100,gap250,coalesced,ring_reset,peak_bytes;
    uint64_t start,ready,last_ms,first,next;
} tp;

static void tp_snapshot(uint64_t now){
    if(!tp.start)tp.start=now;
    if(now<tp.next)return;
    tp.next=now+5000;
    if(!tp_measuring())return;
    char b[384];
    int n=snprintf(b,sizeof b,
        "%d %llu %llu %d %d %u %u %u %u %u %u %u %u %u %u %u %u %u %lld %lld %lld %lld\n",
        (int)getpid(),(unsigned long long)tp.start,(unsigned long long)now,
        g_dec.frames_decoded,g_dec.frames_displayed,tp.posts,tp.refresh,
        tp.max_gap,tp.gap100,tp.gap250,tp.coalesced,tp.no_dst,tp.no_slot,
        tp.bad_decode,tp.blit_fail,tp.post_fail,tp.ring_reset,tp.peak_bytes,
        tp_cpu_ms(),tp.posts?(long long)(tp.first-tp.start):-1LL,
        tp.posts?(long long)(now-tp.last_ms):-1LL,
        tp.ready?(long long)tp.ready:-1LL);
    tp_sample("/tmp/tp_perf_out",b,n,sizeof b);
}
static void tp_success(uint64_t now,int real){
    if(!real){++tp.refresh;return;}
    if(tp.posts++){
        unsigned gap=(unsigned)(now-tp.last_ms);
        if(gap>tp.max_gap)tp.max_gap=gap;
        tp.gap100+=gap>=100;
        tp.gap250+=gap>=250;
    }else{
        tp.first=now;
        tp.next=0; /* report promptly on the next poll, outside the callback */
    }
    tp.last_ms=now;
}
