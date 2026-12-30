/* Exercise the Classic overlay with a padded pixmap and a controlled clock. */
#define _POSIX_C_SOURCE 200809L
#include <assert.h>
#include <errno.h>
#include <fcntl.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <time.h>
#include <unistd.h>
#include <screen/screen.h>

static uint64_t wall=1000000;
static int fake_clock(clockid_t type,struct timespec *t){
    assert(type==CLOCK_REALTIME);
    t->tv_sec=(time_t)(wall/1000);t->tv_nsec=(long)(wall%1000)*1000000;
    return 0;
}
#define clock_gettime fake_clock
#define TP_RADAR_PATH "radar.state"
#include "cluster_radar.h"

enum { STRIDE=RADAR_W*4+32 };
struct _screen_buffer { uint32_t pixels[CARD_H][STRIDE/4]; };
static struct _screen_buffer pix,arrow_pix,dest;
static int allocs,blits,last_x,last_y,arrow_x,arrow_y,reject_blend,opaque_blits;
int screen_create_pixmap(screen_pixmap_t *p,screen_context_t c){
    assert(!c && allocs<2);
    *p=(screen_pixmap_t)(allocs++?&pix:&arrow_pix);
    memset(*p,0xab,sizeof pix);
    return 0;
}
static void pixmap_check(screen_pixmap_t p){
    assert(p==(screen_pixmap_t)&pix || p==(screen_pixmap_t)&arrow_pix);
}
int screen_set_pixmap_property_iv(screen_pixmap_t p,int attr,const int *size){
    pixmap_check(p);
    if(attr==SCREEN_PROPERTY_BUFFER_SIZE)
        assert(size[0]==RADAR_W && size[1]==CARD_H);
    return 0;
}
int screen_create_pixmap_buffer(screen_pixmap_t p){pixmap_check(p);return 0;}
int screen_destroy_pixmap(screen_pixmap_t p){pixmap_check(p);return 0;}
int screen_get_pixmap_property_pv(screen_pixmap_t p,int attr,void **b){
    pixmap_check(p);assert(attr==SCREEN_PROPERTY_RENDER_BUFFERS);*b=p;return 0;
}
int screen_get_buffer_property_iv(screen_buffer_t b,int attr,int *stride){
    pixmap_check((screen_pixmap_t)b);assert(attr==SCREEN_PROPERTY_STRIDE);*stride=STRIDE;return 0;
}
int screen_get_buffer_property_pv(screen_buffer_t b,int attr,void **p){
    pixmap_check((screen_pixmap_t)b);assert(attr==SCREEN_PROPERTY_POINTER);*p=b->pixels;return 0;
}
int screen_blit(screen_context_t c,screen_buffer_t dst,screen_buffer_t src,const int *attrs){
    assert(!c && dst==&dest);
    pixmap_check((screen_pixmap_t)src);
    int params[SCREEN_BLIT_TRANSPARENCY+1]={0};
    for(;*attrs;attrs+=2){assert(*attrs>0 && *attrs<=SCREEN_BLIT_TRANSPARENCY);params[*attrs]=attrs[1];}
    if(reject_blend && params[SCREEN_BLIT_TRANSPARENCY]==SCREEN_TRANSPARENCY_SOURCE_OVER)return -1;
    if(reject_blend){
        assert(!params[SCREEN_BLIT_TRANSPARENCY]);
        opaque_blits++;
    }else assert(params[SCREEN_BLIT_TRANSPARENCY]==SCREEN_TRANSPARENCY_SOURCE_OVER);
    assert(params[SCREEN_BLIT_SOURCE_WIDTH]==RADAR_W && params[SCREEN_BLIT_DESTINATION_WIDTH]==RADAR_W);
    assert(params[SCREEN_BLIT_SOURCE_HEIGHT]==CARD_H && params[SCREEN_BLIT_DESTINATION_HEIGHT]==CARD_H);
    if(src==&pix){
        last_x=params[SCREEN_BLIT_DESTINATION_X];
        last_y=params[SCREEN_BLIT_DESTINATION_Y];
    }else{
        arrow_x=params[SCREEN_BLIT_DESTINATION_X];
        arrow_y=params[SCREEN_BLIT_DESTINATION_Y];
    }
    ++blits;
    return 0;
}

static void snapshot(const char *text){
    FILE *f=fopen(TP_RADAR_PATH,"w");assert(f);
    assert(fputs(text,f)>=0 && !fclose(f));
}
static void post(uint64_t ms){
    radar_overlay(NULL,&dest,1920,639,ms);
    radar.posted=radar.composited;
}

static int ink(const struct _screen_buffer *buffer,int first,int end){
    int total=0;
    for(int y=first;y<end;y++)
        for(int x=0;x<RADAR_W;x++)total+=(buffer->pixels[y][x]>>24)==255;
    return total;
}

int main(void){
    char label[DIST_TEXT];
    distance_label(label,display_metres(999));assert(!strcmp(label,"999 m"));
    distance_label(label,display_metres(1000));assert(!strcmp(label,"1,0 km"));
    distance_label(label,display_metres(1850));assert(!strcmp(label,"1,9 km"));
    distance_label(label,display_metres(999999));assert(!strcmp(label,"1000,0 km"));
    post(0);
    assert(!blits && !allocs);
    snapshot("133631 61 1240 1000000 1860\n");
    assert(radar_tick(250));
    post(250);
    assert(allocs==2 && blits==2 && radar.posted.arrow==133631 && radar.posted.tile==60);
    assert(radar.posted.turn_metres==1900 && radar.posted.metres==1200);
    assert(arrow_x+RADAR_W/2==830 && last_x+RADAR_W/2==1089 && last_y==161 && last_y==arrow_y);
    assert(!(arrow_pix.pixels[0][0]>>24) && !(arrow_pix.pixels[CARD_H-1][RADAR_W-1]>>24));
    assert(!(pix.pixels[0][RADAR_W-1]>>24) && !(pix.pixels[CARD_H-1][0]>>24));
    assert(arrow_pix.pixels[0][RADAR_W/2]==radar_background);
    assert(pix.pixels[ARROW_H][0]==radar_background);
    int feathered=0;
    for(int x=0;x<CARD_RADIUS;x++){
        unsigned alpha=pix.pixels[0][x]>>24;
        feathered+=alpha>0 && alpha<CARD_OPACITY;
    }
    assert(feathered>0);
    assert((pix.pixels[ARROW_H-SIGN_HEIGHT/2][RADAR_W/2]>>24)==255);
    assert(ink(&arrow_pix,0,ARROW_H)>100);
    assert(ink(&arrow_pix,ARROW_H,DIST_Y)==0 && ink(&pix,ARROW_H,DIST_Y)==0);
    assert(ink(&arrow_pix,DIST_Y,CARD_H)>100 && ink(&pix,DIST_Y,CARD_H)>100);
    static struct _screen_buffer first,arrow_first;
    first=pix;
    arrow_first=arrow_pix;
    wall+=250;
    snapshot("133631 61 1240 1000250 985\n");
    assert(radar_tick(500));
    post(500);
    assert(allocs==2 && blits==4 && radar.posted.arrow==133631 && radar.posted.turn_metres==985);
    assert(!memcmp(arrow_first.pixels,arrow_pix.pixels,DIST_Y*STRIDE));
    assert(memcmp(arrow_first.pixels,arrow_pix.pixels,sizeof arrow_pix));
    assert(!memcmp(first.pixels,pix.pixels,sizeof pix));
    arrow_first=arrow_pix;
    wall+=250;
    snapshot("133631 61 310 1000500 985\n");
    assert(radar_tick(750));
    post(750);
    assert(blits==6 && radar.posted.metres==310);
    assert(!memcmp(arrow_first.pixels,arrow_pix.pixels,sizeof arrow_pix));
    assert(!memcmp(first.pixels,pix.pixels,DIST_Y*STRIDE));
    assert(memcmp(first.pixels,pix.pixels,sizeof pix));
    snapshot("135679 61 310 1000750 12");
    wall+=250;
    assert(!radar_tick(1000) && radar.next.arrow==133631 && radar.next.turn_metres==985);
    wall+=1950;
    assert(radar_tick(2950));
    post(2950);
    assert(blits==6 && !radar.posted.arrow && !radar.posted.metres);
    snapshot("0 202 120 1002700 0\n");
    post(3200);
    assert(blits==7 && !radar.posted.arrow && radar.posted.tile==201);
    snapshot("133631 0 0 1002700\n");
    post(3450);
    assert(blits==8 && radar.posted.arrow==133631 && !radar.posted.metres);
    assert(radar.posted.turn_metres==-1 && !ink(&arrow_pix,DIST_Y,CARD_H));
    assert(!unlink(TP_RADAR_PATH));
    assert(radar_tick(3700));
    post(3700);
    assert(blits==8 && !radar.posted.arrow && !radar.posted.metres);
    reject_blend=1;
    snapshot("133631 61 320 1002700 0\n");
    post(3950);
    assert(radar.no_blend && opaque_blits==2 && radar.posted.arrow && radar.posted.metres==320);
    assert(radar.posted.turn_metres==0 && ink(&arrow_pix,DIST_Y,CARD_H)>0);
    assert(!unlink(TP_RADAR_PATH));
    puts("PASS Classic card placement, independent metre and kilometre labels, torn snapshot and expiry");
    return 0;
}
