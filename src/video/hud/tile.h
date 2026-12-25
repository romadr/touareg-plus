/* P2869 Screen stores 0xAARRGGBB as B,G,R,A on little-endian ARM. */
#include <stdint.h>
#include <string.h>
enum { W=480, H=240, LINE=W*4, ARROW_W=156, ARROW_H=82, TOP=6, SIZE=ARROW_H-TOP };
typedef struct { unsigned char *p; int stride; } Surface;
#include "radar.h"
static const int g_nav_w=ARROW_W, g_nav_h=ARROW_H;
static uint32_t g_nav_px[ARROW_W*ARROW_H];
#include "navbox.h"

/* Rounded strokes on an 8 x 12 grid. 255 terminates a short path. */
static void digit(int x,int y,int n,int small){
    static const uint8_t glyph[10][32]={
        {3,0,5,0,7,1,8,3,8,9,7,11,5,12,3,12,1,11,0,9,0,3,1,1,3,0,255},
        {1,3,5,0,5,12,255},
        {0,3,1,1,3,0,5,0,7,1,8,3,7,5,0,12,8,12,255},
        {0,1,2,0,5,0,7,1,8,3,7,5,5,6,3,6,5,6,7,7,8,9,7,11,5,12,2,12,0,11,255},
        {6,12,6,0,0,8,8,8,255},
        {8,0,1,0,0,6,3,5,5,5,7,6,8,8,8,9,7,11,5,12,2,12,0,11,255},
        {7,0,4,0,2,1,0,4,0,9,1,11,3,12,5,12,7,11,8,9,7,6,5,5,3,5,0,7,255},
        {0,0,8,0,2,12,255},
        {3,6,1,4,1,2,3,0,5,0,7,2,7,4,5,6,3,6,0,8,0,10,2,12,6,12,8,10,8,8,5,6},
        {1,12,4,12,6,11,8,8,8,3,7,1,5,0,3,0,1,1,0,3,1,6,3,7,5,7,8,5,255}
    };
    nav_shape_t sh;sh.n=0;
    const uint8_t *p=glyph[n];
    float step=small?1.25f:2.f, pad=small?2.f:3.f;
    for(int i=2;i<32 && p[i]!=255;i+=2)
        nav_sh_cap(&sh,1,pad+step*p[i-2],pad+step*p[i-1],pad+step*p[i],pad+step*p[i+1],step*1.04f);
    nav_sh_render(&sh,x,y,small?14:22,small?19:30,0,0,0,0,255,255,255,255);
}

/* Geometry words: arm count, signed angles biased by 180, lane count,
 * then position, status, preferred direction, count and directions per lane. */
typedef struct {
    int arms,lanes;
    const uint16_t *angles,*lane[8];
} Geometry;

static int decode(Geometry *g,const uint16_t *p,int n){
    g->arms=g->lanes=0;
    if(!n)return 0;
    if(n<2 || p[0]>16 || n<2+p[0])return -1;
    const uint16_t *end=p+n;
    g->arms=*p++;g->angles=p;
    for(int i=0;i<g->arms;i++)if(*p++>360)return -1;
    g->lanes=*p++;
    if(g->lanes>8)return -1;
    for(int i=0;i<g->lanes;i++){
        if(end-p<4 || p[1]>2 || (p[2]>360 && p[2]!=511) || p[3]>16 || end-p<4+p[3])return -1;
        if(!p[3] && p[2]==511)return -1;
        int j=i;
        while(j>0 && g->lane[j-1][0]>p[0]){g->lane[j]=g->lane[j-1];j--;}
        g->lane[j]=p;
        for(int k=0;k<p[3];k++)if(p[k+4]>360)return -1;
        p+=4+p[3];
    }
    return p==end?0:-1;
}

static void draw_lanes(const Geometry *g,int wide,int compact){
    int w=(compact?76:wide?152:80)/g->lanes;
    if(w>38)w=38;
    int x=(compact?39:wide?78:116)-g->lanes*w/2;
    int y=wide?48:15,h=wide?32:57;
    for(int i=0;i<g->lanes;i++,x+=w){
        const uint16_t *p=g->lane[i];
        int hi=p[2]==511?-1:nav_snap_lane_bucket(p[2]-180);
        int mask=hi<0?0:1<<hi;
        for(int k=0;k<p[3];k++)mask|=1<<nav_snap_lane_bucket(p[4+k]-180);
        nav_shape_t sh;sh.n=0;
        for(int b=0;b<=8;b++)if(mask&(1<<b)){
            int active=p[1] && (hi<0 || b==hi);
            nav_lane_symbol(&sh,active,b,mask,w,h);
        }
        int best=p[1]==2;
        nav_sh_render(&sh,x,y,w,h,106,115,124,255,best?94:255,255,best?155:255,255);
        int inset=w<16?2:4;
        if(best)for(int j=inset;j<w-inset;j++)for(int k=0;k<2;k++)
            g_nav_px[(y+h+k)*ARROW_W+x+j]=nav_px(94,255,155,255);
    }
}

static void junction(nav_shape_t *sh,const Geometry *g,int size,int type,int circle,int angle){
    float s=size/64.f;
    float cx=32*s,cy=(circle?31:32)*s;
    int left=type==1 || type==47 || type==49 || type==52 || type==8;
    int right=type==2 || type==48 || type==50 || type==53 || type==8;
    int detailed=!circle && angle!=511 &&
        ((left && angle<170 && angle>=20) || (right && angle>190 && angle<=340) ||
         (type==3 && angle>=158 && angle<=202));
    if(detailed){
        sh->n=0;
        float a=(angle-180)*0.017453293f,dx=nav_sinf(a),dy=-nav_cosf(a);
        nav_sh_cap(sh,1,cx,59*s,cx,cy,4.4f*s);
        nav_sh_cap(sh,1,cx,cy,cx+dx*17*s,cy+dy*17*s,4.4f*s);
        nav_sh_head(sh,1,cx+dx*31*s,cy+dy*31*s,dx,dy,16*s,10*s);
    }
    if(!circle && !detailed)return;
    for(int i=0;i<g->arms;i++){
        int d=g->angles[i];
        if(angle!=511 && d>angle-8 && d<angle+8)continue;
        if(circle && (d<=15 || d>=345))continue;
        float a=(d-180)*0.017453293f,dx=nav_sinf(a),dy=-nav_cosf(a);
        float r0=circle?15*s:0,r1=(circle?25:28)*s;
        nav_sh_cap(sh,0,cx+dx*r0,cy+dy*r0,cx+dx*r1,cy+dy*r1,2.5f*s);
    }
}

static void large_turn(nav_shape_t *sh,int t,int width,int h){
    /* A broad elbow and a fork use the horizontal space of the HUD. */
    int sign=t==1 || t==20 || t==13 || t==22 || t==49 || t==52?-1:1;
    float s=h/76.f;
    float cx=width*.5f;
    sh->n=0;
    if(t==1 || t==2 || t==20 || t==21){
        float x=cx-sign*42*s, y=21*s, r=21*s;
        if(t<=2)nav_sh_cap(sh,0,x,7*s,x,y+r,4.3f*s);
        nav_sh_cap(sh,1,x,69*s,x,y+r,6.2f*s);
        float a=sign>0?-3.14159265f:-1.57079633f;
        nav_sh_arc(sh,1,x+sign*r,y+r,r,a,a+1.57079633f,6.2f*s);
        nav_sh_cap(sh,1,x+sign*r,y,cx+sign*26*s,y,6.2f*s);
        nav_sh_head(sh,1,cx+sign*52*s,y,sign,0,28*s,19*s);
    }else{
        float x=cx-sign*24*s;
        nav_sh_cap(sh,0,x,20*s,x,52*s,4.4f*s);
        nav_sh_head(sh,0,x,2*s,0,-1,20*s,13*s);
        nav_sh_cap(sh,1,x,69*s,x,49*s,6.1f*s);
        nav_sh_cap(sh,1,x,49*s,x+sign*36*s,20*s,6.1f*s);
        nav_sh_head(sh,1,x+sign*57*s,3*s,sign*57,-46,27*s,17*s);
    }
}

/* T uses the entire box. S has a navigation key (zero for no arrow)
 * and a separate sign byte (255 for no sign, zero is the camera icon). */
enum { FULL=-1, NO_SIGN=255, HALF=ARROW_W/2 };

static uint32_t average4(uint32_t a,uint32_t b,uint32_t c,uint32_t d){
    const uint32_t mask=0x00ff00ff;
    uint32_t rb=(a&mask)+(b&mask)+(c&mask)+(d&mask);
    uint32_t ag=((a>>8)&mask)+((b>>8)&mask)+((c>>8)&mask)+((d>>8)&mask);
    return ((rb>>2)&mask)|(((ag>>2)&mask)<<8);
}

/* Preserve native pixels for camera and speed signs. Wider signs are
 * symmetric in the atlas. Fit their ink bounds, including the 2:1 panels.
 * Reuse the left side of the scratch buffer for the reduced scanlines. */
static int right_sign(int key){
    static uint32_t pixels[ARROW_W*ARROW_H];
    static int cached=-1,height;
    if(key==NO_SIGN)return 0;
    if(key!=cached){
        cached=-1;
        memset(pixels,0,sizeof pixels);
        if(radar_tile((Surface){(unsigned char *)pixels,TILE_LINE},key,1))return -1;
        int left=HALF;
        for(int y=ARROW_H-SIGN_HEIGHT;y<ARROW_H;y++)
            for(int x=0;x<left;x++)if(pixels[y*ARROW_W+x]>>24)left=x;
        if(left==HALF)return -1;
        if(left>HALF/2)left=HALF/2;
        int width=ARROW_W-2*left;
        height=(SIGN_HEIGHT*HALF+width/2)/width;
        for(int y=0;y<height;y++){
            uint32_t *dst=pixels+y*ARROW_W;
            const uint32_t *src=pixels+(ARROW_H-SIGN_HEIGHT)*ARROW_W+left;
            if(width==HALF){
                memcpy(dst,src+y*ARROW_W,HALF*4);
                continue;
            }
            const uint32_t *a=src+((4*y+1)*SIGN_HEIGHT/(4*height))*ARROW_W;
            const uint32_t *b=src+((4*y+3)*SIGN_HEIGHT/(4*height))*ARROW_W;
            for(int x=0;x<HALF;x++){
                int i=(4*x+1)*width/(4*HALF),j=(4*x+3)*width/(4*HALF);
                dst[x]=average4(a[i],a[j],b[i],b[j]);
            }
        }
        cached=key;
    }
    int top=ARROW_H-SIGN_HEIGHT+(SIGN_HEIGHT-height)/2;
    for(int y=0;y<height;y++)
        memcpy(g_nav_px+(top+y)*ARROW_W+HALF,pixels+y*ARROW_W,HALF*4);
    return 0;
}

static int render_nav(unsigned key,const uint16_t *words,int n,int compact){
    Geometry g;
    if(decode(&g,words,n))return -1;
    /* vwcn.PhoneTurn encodes the type, circle, side and signed exit angle. */
    int next=key>>18;
    if(!(key&(1<<17)) || next>53)return -1;
    if(next && !(next<=3 || next==13 || next==14 || (next>=20 && next<=23) ||
                 (next>=47 && next<=50) || next==52 || next==53))return -1;
    int type=(key>>11)&63, circle=(key>>10)&1, side=(key>>9)&1, angle=key&511;
    if(type<1 || type>53 ||
       (angle>360 && angle!=511))return -1;
    nav_shape_t sh;
    int exit=0;
    circle=circle || type==6 || type==7 || type==19 || (type>=28 && type<=46);
    if(g.lanes || circle || compact)next=0;
    int numbered=type>=28 && type<=46;
    int wide=g.lanes && (compact || g.lanes>4 || numbered);
    int size=wide?44:SIZE;
    int x=wide?(numbered?29:56):g.lanes?0:next?1:numbered?11:40;
    if(compact){
        if(numbered)size=44;
        x=numbered?0:(HALF-size)/2;
    }
    nav_build_turn_icon(&sh,size,type,circle,angle==511?1000:angle-180,side,&exit);
    int ring_only=circle && angle==511 && type!=19;
    if(!ring_only)junction(&sh,&g,size,type,circle,angle);
    int width=size;
    if(!compact && !circle && !g.arms && !next && (!g.lanes || wide) &&
        (type==1 || type==2 || type==13 || type==14 || (type>=20 && type<=23) ||
        (angle==511 && (type==49 || type==50 || type==52 || type==53))) &&
        (angle==511 || angle==180 || (angle==90 && type==1) || (angle==270 && type==2))){
        x=0;width=ARROW_W;
        large_turn(&sh,type,width,size);
    }
    /* With lane guidance the lower/side strip already shows alternatives.
     * Keep the highlighted maneuver alone, except for a directionless ring. */
    int background=g.lanes && !ring_only?0:255;
    int top=compact && numbered && !g.lanes?22:TOP;
    nav_sh_render(&sh,x,top,width,size,125,138,151,background,255,255,255,255);
    if(g.lanes)draw_lanes(&g,wide,compact);
    if(next){
        nav_shape_t divider;divider.n=0;
        nav_sh_cap(&divider,1,3,3,10,10,1.6f);
        nav_sh_cap(&divider,1,10,10,3,17,1.6f);
        nav_sh_render(&divider,78,34,14,21,0,0,0,0,155,155,155,255);
        nav_build_turn_icon(&sh,58,next,0,1000,side,&exit);
        nav_sh_render(&sh,96,15,58,58,90,96,105,255,203,210,218,255);
    }
    if(exit){
        int small=compact && exit>=10;
        int x0=compact?(small?46:50):wide?80:96;
        int y0=compact?top+(size-(small?19:30))/2:wide?12:28;
        if(exit>=10)digit(x0,y0,exit/10,small);
        digit(x0+(exit>=10?(small?16:24):compact?0:12),y0,exit%10,small);
    }
    printf("guidance type=%d exit=%d lanes=%d arms=%d next=%d\n",type,exit,g.lanes,g.arms,next);
    return 0;
}

/* A repeated F command posts g_nav_px directly. Across S commands the
 * unchanged half stays in place, even when the other source changes. */
static int render_tile(unsigned key,const uint16_t *words,int n,int right){
    static int prior=FULL,count;
    static unsigned turn;
    static uint16_t geometry[178];
    if(right==FULL){
        prior=FULL;
        memset(g_nav_px,0,sizeof g_nav_px);
        if(key>=235)return render_nav(key,words,n,0);
        if(radar_tile((Surface){(unsigned char *)g_nav_px,TILE_LINE},key,1))return -1;
        printf("radar tile=%u size=156x82\n",key);
        return 0;
    }
    if((!key && n) || n<0 || n>178 || (right!=NO_SIGN && right!=0 && right!=5 &&
        !(right>=10 && right<=160 && right%10==0) && !(right>=201 && right<=234)))return -1;
    if(prior==FULL || turn!=key || count!=n || (n && memcmp(geometry,words,n*2))){
        for(int y=0;y<ARROW_H;y++)memset(g_nav_px+y*ARROW_W,0,HALF*4);
        if(key && render_nav(key,words,n,1))return -1;
        turn=key;count=n;
        if(n)memcpy(geometry,words,n*2);
    }
    if(prior!=right){
        for(int y=0;y<ARROW_H;y++)memset(g_nav_px+y*ARROW_W+HALF,0,HALF*4);
        if(right_sign(right))return -1;
        prior=right;
    }
    printf("split turn=%u sign=%d\n",key,right);
    return 0;
}
