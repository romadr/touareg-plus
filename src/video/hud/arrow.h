/* Parked calibration and live radar tiles. Nominal KOMO rectangle in top-down buffer coordinates.
 * A separate probe places controls just beyond the right and lower edges. */
enum { ARROW_BOX=57, ARROW_EDGE=58, SIGN_MAX=59, SIGN_WHITE=60,
       SIGN_GROW=61, SIGN_SINGLE=62, SIGN_NARROW=63, SIGN_WIDE=64,
       ARROW_W=156, ARROW_H=82 };
static int arrow_test(int mode){return mode>=ARROW_BOX && mode<=SIGN_WIDE;}
#include "radar.h"
static int sign_width(int mode,int tick){
    if(mode==SIGN_NARROW)return 70;
    if(mode==SIGN_WIDE)return 96;
    if(mode!=SIGN_GROW)return 82;
    return tick<20?60:tick<35?70:tick<50?76:82;
}
static void sign60(Surface s,int mode,int tick){
    int width=sign_width(mode,tick),height=mode==SIGN_GROW?width:82;
    int left=(ARROW_W-width)/2,top=(ARROW_H-height)/2;
    static unsigned char tile[TILE_LINE*ARROW_H];
    static int loaded;
    if(!loaded){radar_tile((Surface){tile,TILE_LINE},60,0);loaded=1;}
    // Recreate the historical calibration sizes on the host only.
    for(int y=0;y<height;y++)for(int x=0;x<width;x++){
        int u=((2*x+1)*SIGN_HEIGHT)/(2*width),v=((2*y+1)*SIGN_HEIGHT)/(2*height);
        unsigned char *src=tile+(v+ARROW_H-SIGN_HEIGHT)*TILE_LINE+4*((ARROW_W-SIGN_HEIGHT)/2+u);
        if(src[3]==0)continue;
        unsigned char *p=s.p+(top+y)*s.stride+4*(left+x);
        if(mode==SIGN_WHITE){
            int r=(2*x-81)*(2*x-81)+(2*y-81)*(2*y-81);
            if(r<=82*82){
                p[0]=p[1]=p[2]=r>=70*70?255:255-src[0];
                p[3]=255;
            }
        }else memcpy(p,src,4);
    }
}
static void arrow_pattern(Surface s,int tick,int mode){
    if(mode>=SIGN_MAX){sign60(s,mode,tick);return;}
    int phase=tick<25?0:tick<45?1:2;
    rect(s,68,40,20,2);rect(s,77,31,2,20);
    if(mode==ARROW_BOX){
        /* Three frames with known insets. Centre marks every ten pixels. */
        int d=phase*4;
        rect(s,d,d,156-2*d,2);rect(s,d,80-d,156-2*d,2);
        rect(s,d,d,2,82-2*d);rect(s,154-d,d,2,82-2*d);
        for(int i=-6;i<=6;i++){
            int h=i==0?10:5;
            rect(s,77+10*i,d+2,2,h);rect(s,77+10*i,80-d-h,2,h);
        }
        for(int i=-2;i<=2;i++){
            rect(s,d+2,40+10*i,6,2);rect(s,148-d,40+10*i,6,2);
        }
        for(int i=0;i<=phase;i++)rect(s,20+d+7*i,20+d,4,4);
    }else{
        /* Constant locator at the origin and a pair of stationary references.
         * The moving bars finish at 155/81, then begin at 156/82 and 164/90. */
        rect(s,0,0,22,3);rect(s,0,3,3,17);
        rect(s,136,20,3,42);rect(s,48,62,60,3);
        rect(s,phase==0?150:phase==1?156:164,20,6,42);
        rect(s,48,phase==0?76:phase==1?82:90,60,6);
        for(int i=0;i<=phase;i++)rect(s,20+7*i,20,4,4);
    }
}
