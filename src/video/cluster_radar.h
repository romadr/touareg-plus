/* CarPlay arrow on the left and radar sign on the right. */
#include "hud/radar.h"
static const int g_nav_w=ARROW_W, g_nav_h=ARROW_H;
static uint32_t g_nav_px[ARROW_W*ARROW_H];
#include "hud/navbox.h"
#include "hud/digit.h"

#ifndef TP_RADAR_PATH
#define TP_RADAR_PATH "/tmp/tp_cluster_radar"
#endif
enum { RADAR_W=ARROW_W, DIST_W=18, DIST_H=24, DIST_Y=ARROW_H+7, CARD_H=DIST_Y+DIST_H+6,
       CARD_INSET=24, CARD_DROP=(CARD_H*2+2)/5, RADAR_MAX_AGE=2200,
       CARD_RADIUS=14, CARD_OPACITY=168, DIST_TEXT=16, DIST_COMMA=10, DIST_K, DIST_M, DIST_GLYPHS };
static const uint32_t radar_background=((uint32_t)CARD_OPACITY<<24)|0x121920;

typedef struct { int arrow,tile,metres,turn_metres; } RadarReading;
typedef struct {
    uint64_t retry_at;
    screen_pixmap_t pixmap;
    screen_buffer_t buffer;
    Surface surface;
    int icon,metres;
} RadarCard;
static struct {
    RadarReading next,composited,posted;
    uint64_t poll_at,expires;
    RadarCard sign,turn;
    int no_blend,glyphs_ready;
    uint32_t glyphs[DIST_GLYPHS][DIST_H][DIST_W];
} radar;

static int sign_same(RadarReading a,RadarReading b){
    return a.metres==b.metres && (!a.metres || a.tile==b.tile);
}

static int arrow_same(RadarReading a,RadarReading b){
    return a.arrow==b.arrow && (!a.arrow || a.turn_metres==b.turn_metres);
}

static int display_metres(int metres){
    return metres>=1000?(metres+50)/100*100:metres;
}

static int radar_parse(const char *text,size_t size,RadarReading *reading,uint64_t *observed){
    static const uint64_t limits[]={0x3ffff,235,2100,9999999999999ULL,999999};
    uint64_t values[5]={0};
    int legacy=0;
    const char *end=text+size;
    for(int i=0;i<5;i++){
        if(text==end || *text<'0' || *text>'9')return 0;
        do {
            values[i]=values[i]*10+(*text++-'0');
            if(values[i]>limits[i])return 0;
        }while(text<end && *text>='0' && *text<='9');
        if(text==end)return 0;
        char delimiter=*text++;
        if(i==3 && delimiter=='\n'){legacy=1;break;}
        if(delimiter!=(i==4?'\n':' '))return 0;
    }
    if(text!=end || values[2]%10 || !values[3] || (values[1]==0)!=(values[2]==0))return 0;
    unsigned arrow=(unsigned)values[0];
    if(!arrow && values[4])return 0;
    if(!arrow && !values[1])return 0;
    unsigned type=(arrow>>11)&63,angle=arrow&511;
    if(arrow && (!(arrow&(1<<17)) || !type || type>53 || (angle>360 && angle!=511)))return 0;
    unsigned tile=0;
    if(values[1]){
        tile=(unsigned)values[1]-1;
        if(tile!=0 && tile!=5 && !(tile>=10 && tile<=160 && tile%10==0) && tile<201)return 0;
        if(sign_offset[tile]>=sizeof(sign_runs))return 0;
    }
    *reading=(RadarReading){(int)arrow,(int)tile,display_metres((int)values[2]),
        legacy?-1:display_metres((int)values[4])};
    *observed=values[3];
    return 1;
}

/* Preserve the current lease during an incomplete write. Removal, a stale
 * observation or expiry hides the card even if no more video arrives. */
static int radar_tick(uint64_t now){
    if(now>=radar.poll_at){
        radar.poll_at=now+250;
        int fd=open(TP_RADAR_PATH,O_RDONLY|O_NONBLOCK);
        if(fd<0){
            if(errno==ENOENT)radar.next=(RadarReading){0};
        }else{
            char text[48];
            ssize_t n=read(fd,text,sizeof text);
            close(fd);
            RadarReading reading;
            uint64_t observed;
            struct timespec real;
            if(n>0 && n<(ssize_t)sizeof text && radar_parse(text,(size_t)n,&reading,&observed) &&
               !clock_gettime(CLOCK_REALTIME,&real)){
                uint64_t wall=(uint64_t)real.tv_sec*1000+real.tv_nsec/1000000;
                if(wall>=observed && wall-observed<RADAR_MAX_AGE){
                    radar.next=reading;
                    radar.expires=now+RADAR_MAX_AGE-(wall-observed);
                }else radar.next=(RadarReading){0};
            }
        }
    }
    if(now>=radar.expires)radar.next=(RadarReading){0};
    return (!arrow_same(radar.next,radar.posted) && (!radar.next.arrow || now>=radar.turn.retry_at)) ||
        (!sign_same(radar.next,radar.posted) && (!radar.next.metres || now>=radar.sign.retry_at));
}

static unsigned card_opacity(int x,int y){
    if(x>=RADAR_W/2)x=RADAR_W-1-x;
    if(y>=CARD_H/2)y=CARD_H-1-y;
    if(x>=CARD_RADIUS || y>=CARD_RADIUS)return CARD_OPACITY;
    int coverage=0,r=CARD_RADIUS*8;
    for(int sy=1;sy<8;sy+=2)
        for(int sx=1;sx<8;sx+=2){
            int dx=r-x*8-sx,dy=r-y*8-sy;
            coverage+=dx*dx+dy*dy<=r*r;
        }
    return (CARD_OPACITY*coverage+8)/16;
}

/* The atlas is straight alpha. The vector renderer draws onto a clear
 * scratch buffer, producing premultiplied colors at the glyph edges. */
static uint32_t radar_pixel(uint32_t src,unsigned background,int premultiplied){
    unsigned alpha=src>>24;
    if(alpha==255)return src;
    if(!alpha)return (background<<24)|(radar_background&0xffffff);
    unsigned back=(background*(255-alpha)+127)/255;
    unsigned out=alpha+back,ink=premultiplied?255:alpha;
    return nav_px((ink*((src>>16)&255)+back*0x12+out/2)/out,
                  (ink*((src>>8)&255)+back*0x19+out/2)/out,
                  (ink*(src&255)+back*0x20+out/2)/out,out);
}

static uint32_t *card_row(RadarCard *card,int y){
    return (uint32_t *)(card->surface.p+y*card->surface.stride);
}

static int card_create(screen_context_t ctx,RadarCard *card){
    int fmt=SCREEN_FORMAT_RGBA8888,usage=SCREEN_USAGE_WRITE|SCREEN_USAGE_NATIVE;
    int size[]={RADAR_W,CARD_H};
    if(screen_create_pixmap(&card->pixmap,ctx))return 0;
    void *ptr=NULL;
    if(screen_set_pixmap_property_iv(card->pixmap,SCREEN_PROPERTY_FORMAT,&fmt) ||
       screen_set_pixmap_property_iv(card->pixmap,SCREEN_PROPERTY_USAGE,&usage) ||
       screen_set_pixmap_property_iv(card->pixmap,SCREEN_PROPERTY_BUFFER_SIZE,size) ||
       screen_create_pixmap_buffer(card->pixmap) ||
       screen_get_pixmap_property_pv(card->pixmap,SCREEN_PROPERTY_RENDER_BUFFERS,(void **)&card->buffer) ||
       !card->buffer || screen_get_buffer_property_iv(card->buffer,SCREEN_PROPERTY_STRIDE,&card->surface.stride) ||
       screen_get_buffer_property_pv(card->buffer,SCREEN_PROPERTY_POINTER,&ptr) ||
       !ptr || card->surface.stride<RADAR_W*4 || (card->surface.stride&3)){
        screen_destroy_pixmap(card->pixmap);
        card->pixmap=NULL;
        return 0;
    }
    card->surface.p=ptr;
    card->icon=-1;
    card->metres=-2;
    return 1;
}

/* Sample the HUD digit's 22 x 30 raster at the smaller cluster size. */
static uint32_t distance_digit_pixel(int x,int y){
    int left=(4*x+1)*22/(4*DIST_W),right=(4*x+3)*22/(4*DIST_W);
    const uint32_t *top=g_nav_px+((4*y+1)*30/(4*DIST_H))*ARROW_W;
    const uint32_t *bottom=g_nav_px+((4*y+3)*30/(4*DIST_H))*ARROW_W;
    uint32_t a=top[left],b=top[right],c=bottom[left],d=bottom[right];
    const uint32_t mask=0x00ff00ff;
    uint32_t rb=(a&mask)+(b&mask)+(c&mask)+(d&mask);
    uint32_t ag=((a>>8)&mask)+((b>>8)&mask)+((c>>8)&mask)+((d>>8)&mask);
    return ((rb>>2)&mask)|(((ag>>2)&mask)<<8);
}

static void distance_glyph(int glyph){
    memset(g_nav_px,0,sizeof g_nav_px);
    if(glyph<10){
        digit(0,0,glyph,0);
    }else{
        nav_shape_t mark={0};
        const float stroke=1.5f;
        if(glyph==DIST_COMMA){
            nav_sh_cap(&mark,1,4,20,2,23,stroke);
        }else if(glyph==DIST_K){
            nav_sh_cap(&mark,1,3,10,3,21,stroke);
            nav_sh_cap(&mark,1,3,16,12,10,stroke);
            nav_sh_cap(&mark,1,4,15,13,21,stroke);
        }else{
            nav_sh_cap(&mark,1,3,10,3,21,stroke);
            nav_sh_cap(&mark,1,3,10,8,17,stroke);
            nav_sh_cap(&mark,1,8,17,13,10,stroke);
            nav_sh_cap(&mark,1,13,10,13,21,stroke);
        }
        nav_sh_render(&mark,0,0,DIST_W,DIST_H,0,0,0,0,255,255,255,255);
    }
    for(int y=0;y<DIST_H;y++)
        for(int x=0;x<DIST_W;x++){
            uint32_t pixel=glyph<10?distance_digit_pixel(x,y):g_nav_px[y*ARROW_W+x];
            radar.glyphs[glyph][y][x]=radar_pixel(pixel,CARD_OPACITY,1);
        }
}

/* ASCII keys select the Cyrillic glyphs in the distance atlas. */
static void distance_label(char text[DIST_TEXT],int metres){
    if(metres<0)text[0]='\0';
    else if(metres<1000)snprintf(text,DIST_TEXT,"%d m",metres);
    else snprintf(text,DIST_TEXT,"%d,%d km",metres/1000,metres/100%10);
}

static int glyph_width(char c){
    if(c==' ')return 5;
    if(c==',')return 8;
    if(c=='k' || c=='m')return 17;
    return DIST_W;
}

static void card_distance(RadarCard *card,int metres){
    for(int y=ARROW_H;y<CARD_H;y++){
        uint32_t *row=card_row(card,y);
        for(int x=0;x<RADAR_W;x++)row[x]=radar_pixel(0,card_opacity(x,y),0);
    }
    if(!radar.glyphs_ready){
        for(int i=0;i<DIST_GLYPHS;i++)distance_glyph(i);
        radar.glyphs_ready=1;
    }
    char text[DIST_TEXT];
    distance_label(text,metres);
    int width=0;
    for(const char *c=text;*c;c++)width+=glyph_width(*c);
    int x=(RADAR_W-width)/2;
    for(const char *c=text;*c;c++){
        int advance=glyph_width(*c);
        if(*c!=' '){
            int glyph=*c==','?DIST_COMMA:*c=='k'?DIST_K:*c=='m'?DIST_M:*c-'0';
            for(int y=0;y<DIST_H;y++)
                memcpy(card_row(card,DIST_Y+y)+x,radar.glyphs[glyph][y],advance*sizeof(uint32_t));
        }
        x+=advance;
    }
    card->metres=metres;
}

static void arrow_icon(int key){
    int type=(key>>11)&63,circle=(key>>10)&1,side=(key>>9)&1,angle=key&511,exit=0;
    nav_shape_t shape;
    nav_build_turn_icon(&shape,76,type,circle,angle==511?1000:angle-180,side,&exit);
    nav_sh_render(&shape,40,3,76,76,125,138,151,255,255,255,255,255);
    if(exit){
        if(exit>=10)digit(64,29,exit/10,1);
        digit(exit>=10?78:71,29,exit%10,1);
    }
}

static int blit_card(screen_context_t ctx,screen_buffer_t dst,screen_buffer_t src,
                     int w,int h,int is_turn){
    int x=w*(is_turn?42:58)/100-RADAR_W/2+(is_turn?CARD_INSET:-CARD_INSET);
    int y=h*27/100-CARD_H/2+CARD_DROP;
    if(x<0)x=0;
    if(y<0)y=0;
    if(x>w-RADAR_W)x=w-RADAR_W;
    if(y>h-CARD_H)y=h-CARD_H;
    int attrs[]={SCREEN_BLIT_SOURCE_WIDTH,RADAR_W,SCREEN_BLIT_SOURCE_HEIGHT,CARD_H,
        SCREEN_BLIT_DESTINATION_X,x,SCREEN_BLIT_DESTINATION_Y,y,
        SCREEN_BLIT_DESTINATION_WIDTH,RADAR_W,SCREEN_BLIT_DESTINATION_HEIGHT,CARD_H,
        SCREEN_BLIT_TRANSPARENCY,SCREEN_TRANSPARENCY_SOURCE_OVER,SCREEN_BLIT_END};
    int transparency=sizeof attrs/sizeof *attrs-3;
    if(radar.no_blend)attrs[transparency]=SCREEN_BLIT_END;
    if(!screen_blit(ctx,dst,src,attrs))return 1;
    if(radar.no_blend)return 0;
    attrs[transparency]=SCREEN_BLIT_END;
    if(screen_blit(ctx,dst,src,attrs))return 0;
    radar.no_blend=1;
    return 1;
}

static int card_render(screen_context_t ctx,screen_buffer_t dst,RadarCard *card,
                       int w,int h,int icon,int metres,int is_turn){
    if(!card->pixmap && !card_create(ctx,card))return 0;
    if(card->icon!=icon){
        memset(g_nav_px,0,sizeof g_nav_px);
        if(is_turn)arrow_icon(icon);
        else if(radar_tile((Surface){(unsigned char *)g_nav_px,TILE_LINE},icon,1))return 0;
        for(int y=0;y<ARROW_H;y++){
            uint32_t *row=card_row(card,y);
            for(int x=0;x<RADAR_W;x++)
                row[x]=radar_pixel(g_nav_px[y*RADAR_W+x],card_opacity(x,y),is_turn);
        }
        card->icon=icon;
    }
    if(card->metres!=metres)card_distance(card,metres);
    return blit_card(ctx,dst,card->buffer,w,h,is_turn);
}

static void radar_overlay(screen_context_t ctx,screen_buffer_t dst,int w,int h,uint64_t now){
    radar.composited=(RadarReading){0};
    radar_tick(now);
    if(w<RADAR_W || h<CARD_H)return;
    RadarReading next=radar.next;
    if(next.arrow && now>=radar.turn.retry_at){
        if(card_render(ctx,dst,&radar.turn,w,h,next.arrow,next.turn_metres,1)){
            radar.composited.arrow=next.arrow;
            radar.composited.turn_metres=next.turn_metres;
        }else radar.turn.retry_at=now+1000;
    }
    if(next.metres && now>=radar.sign.retry_at){
        if(card_render(ctx,dst,&radar.sign,w,h,next.tile,next.metres,0)){
            radar.composited.tile=next.tile;
            radar.composited.metres=next.metres;
        }else radar.sign.retry_at=now+1000;
    }
}
