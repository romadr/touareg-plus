/* Only the stream 111 receive thread owns these fields. The TCP connection
 * stays open, including while the controller has no local video to render. */
#ifndef TP_MAP_POWER_H
#define TP_MAP_POWER_H
enum { MAP_LIVE, MAP_PAUSED, MAP_RESUMING };
enum { MAP_KEEP, MAP_STOP, MAP_SHOW, MAP_RETRY, MAP_FALLBACK };
typedef struct {
    int mode, reason, bypass, retried;
    long long since, action;
} MapPower;

static int map_step(MapPower *p,long long now,int reason,int started,int heartbeat_risk){
    if(reason!=p->reason){p->reason=reason;p->since=now;}
    if(p->mode==MAP_LIVE){
        /* Leave room for short view switches and a bounded diagnostic sample. */
        if(started && !p->bypass && reason && now-p->since>=4000){
            p->mode=MAP_PAUSED;p->action=now;
            return MAP_STOP;
        }
    }else if(p->mode==MAP_PAUSED){
        if(!reason || heartbeat_risk){
            if(heartbeat_risk)p->bypass=1;
            p->mode=MAP_RESUMING;p->action=now;p->retried=0;
            return MAP_SHOW;
        }
    }else if(now-p->action>=6000){
        p->mode=MAP_LIVE;p->bypass=1;
        return MAP_FALLBACK;
    }else if(!p->retried && now-p->action>=2400){
        p->retried=1;
        return MAP_RETRY;
    }
    return MAP_KEEP;
}
#endif
