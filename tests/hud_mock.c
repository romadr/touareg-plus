/* Host Screen and IPTE fixture. Padded stride makes overruns visible. */
#include <screen/screen.h>
#include <assert.h>
#include <errno.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include "hud_gpu_mock.h"

enum { W=480,H=240,STRIDE=W*4+32 };
struct _screen_buffer {unsigned char data[H*STRIDE];};
struct _screen_window {const char *id;};
struct _screen_display {int id,w,h;};
static struct _screen_display first={1,1920,1020},second={2,1920,722};
static struct _screen_window own;
static struct _screen_buffer frame,copy,captured;
static struct {
    int width,height,stride;
    unsigned char *pixels;
    unsigned reserved[2];
    screen_buffer_t buffer;
    void *private_data;
} descriptor;
static int pending_blit;
static int context,has_window,posts,managed,session,allocation,alpha;

static int is(const char *s){const char *v=getenv("MOCK_HUD");return v && !strcmp(s,v);}
int screen_create_context(screen_context_t *c,int type){
    assert(type==SCREEN_APPLICATION_CONTEXT && !context);
    if(is("denied")){errno=EPERM;return -1;}
    if(is("slow"))sleep(1);
    *c=(screen_context_t)&context;context=1;return 0;
}
int screen_destroy_context(screen_context_t c){assert(c==(screen_context_t)&context && !has_window);return 0;}
int screen_get_context_property_iv(screen_context_t c,int k,int *v){
    assert(c==(screen_context_t)&context && k==59);*v=is("many")?65:2;return 0;
}
int screen_get_context_property_pv(screen_context_t c,int k,void **v){
    assert(c==(screen_context_t)&context && k==60);v[0]=&first;v[1]=&second;return 0;
}
int screen_get_display_property_iv(screen_display_t d,int k,int *v){
    if(k==87)*v=d->id;
    else{assert(k==40);v[0]=d->w;v[1]=d->h;}
    return 0;
}
int screen_create_window(screen_window_t *w,screen_context_t c){
    assert(c==(screen_context_t)&context && !has_window);*w=&own;has_window=1;return 0;
}
int screen_set_window_property_cv(screen_window_t w,int k,int n,const char *s){
    assert(w==&own && k==20 && n==3 && (!strcmp(s,"154") || !strcmp(s,"155")));
    own.id=s;return 0;
}
int screen_set_window_property_iv(screen_window_t w,int k,const int *v){
    assert(w==&own);
    if(k==5 || k==40)assert(v[0]==W && v[1]==H);
    if(k==14)assert(*v==SCREEN_FORMAT_RGBA8888 || *v==SCREEN_FORMAT_RGBX8888);
    if(k==46){assert(*v==SCREEN_TRANSPARENCY_SOURCE_OVER);alpha=1;}
    return 0;
}
int screen_get_window_property_iv(screen_window_t w,int k,int *v){
    assert(w==&own && managed);
    if(k==53)*v=is("extra_buffers")?9:2;
    else{assert(k==SCREEN_PROPERTY_BUFFER_SIZE);v[0]=W;v[1]=is("wrong_size")?720:H;}
    return 0;
}
int screen_manage_window(screen_window_t w,const char *data){
    assert(w==&own && data && !*data && !managed++);
    if(is("unmanaged")){errno=EPERM;return -1;}
    return 0;
}
int screen_destroy_window(screen_window_t w){
    assert(w==&own && has_window);has_window=0;return 0;
}
int screen_create_window_buffers(screen_window_t w,int n){assert(w==&own && n==2);return 0;}
int screen_get_window_property_pv(screen_window_t w,int k,void **v){assert(w==&own && k==37);*v=&frame;return 0;}
int screen_flush_context(screen_context_t c,int flags){assert(c==(screen_context_t)&context && !flags);return 0;}
int screen_get_buffer_property_iv(screen_buffer_t b,int k,int *v){
    if(b==&captured){
        assert(allocation==1);
        if(k==5){v[0]=W;v[1]=is("capture_size")?H-1:H;return 0;}
        if(k==14){*v=is("capture_format")?9:8;return 0;}
    }else assert(b==&frame || b==&copy);
    assert(k==44);*v=is("short")?16:STRIDE;return 0;
}
int screen_get_buffer_property_pv(screen_buffer_t b,int k,void **v){assert(k==34);*v=b->data;return 0;}
int screen_create_pixmap(screen_pixmap_t *p,screen_context_t c){*p=(screen_pixmap_t)c;return 0;}
int screen_set_pixmap_property_iv(screen_pixmap_t p,int k,const int *v){
    assert(p==(screen_pixmap_t)&context);
    if(k==48)assert(*v & SCREEN_USAGE_NATIVE);
    return 0;
}
int screen_create_pixmap_buffer(screen_pixmap_t p){assert(p==(screen_pixmap_t)&context);return 0;}
int screen_get_pixmap_property_pv(screen_pixmap_t p,int k,void **v){
    assert(p==(screen_pixmap_t)&context && k==37);*v=&copy;return 0;
}
int screen_destroy_pixmap(screen_pixmap_t p){assert(p==(screen_pixmap_t)&context);return 0;}
int screen_blit(screen_context_t c,screen_buffer_t dst,screen_buffer_t src,const int *attrs){
    assert(c==(screen_context_t)&context && dst==&frame && src==&copy && !attrs && !pending_blit);
    if(is("blitfail"))return -1;
    pending_blit=1;return 0;
}
int screen_flush_blits(screen_context_t c,int flags){
    assert(c==(screen_context_t)&context && flags==SCREEN_WAIT_IDLE && pending_blit);
    pending_blit=0;
    if(is("flushfail"))return -1;
    memcpy(frame.data,copy.data,sizeof frame.data);return 0;
}
int screen_read_window(screen_window_t w,screen_buffer_t b,int n,const int *r,int f){
    assert(!is("silent") && w==&own && b==&copy && !n && !r && !f && posts>0);
    memcpy(copy.data,frame.data,sizeof frame.data);
    if(is("blank"))memset(copy.data,0,sizeof copy.data);
    if(is("lost_alpha"))for(int y=0;y<H;y++)for(int x=0;x<W;x++)copy.data[y*STRIDE+4*x+3]=0;
    return 0;
}
int screen_post_window(screen_window_t w,screen_buffer_t b,int n,const int *r,int f){
    assert(!pending_blit);
    if(is("mirror")){
        assert(b->data[180*STRIDE+38*4]==170 && b->data[4*STRIDE+4*4]==255);
        assert(b->data[40*STRIDE+80*4]==0);
    }
    assert(w==&own && b==&frame && n==1 && !f && r[2]==W && r[3]==H);
    if(is("postfail"))return -1;
    for(int y=0;y<H;y++)for(int x=W*4;x<STRIDE;x++)assert(!b->data[y*STRIDE+x]);
    if(alpha){
        int lit=0,red=0,blue=0,left=0,right=0;
        int outline=is("rededge") || is("blueedge");
        int edge=0, white=0, antialias=0, dim=0;
        int live=is("ring") || is("angled") || is("live") || is("red") || is("eight") || outline || is("alpha_turn");
        int lanes[8]={0};
        for(int y=0;y<H;y++)for(int x=0;x<W;x++)if(b->data[y*STRIDE+x*4+3]){
            if(is("both_halves") || is("left_half") || is("right_half") || is("clear_box")){
                assert(x<156 && y>=4 && y<82);
                if(x<78)left++;else right++;
            }
            if(live){
                assert(x<156 && y>=(outline || is("red") || is("live")?4:6) && y<82);
                unsigned char *pixel=b->data+y*STRIDE+x*4;
                if(pixel[3]>0 && pixel[3]<255)antialias++;
                if(pixel[3]==255 && pixel[0]==151 && pixel[1]==138 && pixel[2]==125)dim++;
                if(pixel[3]==255 && pixel[0]==255 && pixel[1]==255 && pixel[2]==255)white++;
                if(outline && (!pixel[-1] || !pixel[7] || !pixel[3-STRIDE] || !pixel[3+STRIDE])){
                    edge++;
                    if(is("rededge"))assert(pixel[0]==0 && pixel[1]==0);
                    else assert(pixel[0]>pixel[1] && pixel[1]>=pixel[2]);
                }
                if(pixel[2]>190 && pixel[0]<55)red++;
                if(pixel[0]>190 && pixel[2]<55)blue++;
                if(y==74 && x>=2 && x<154 && pixel[3]>127)lanes[(x-2)/19]++;
            }
            if(is("lower"))assert(x<156 && y>=158);
            if(is("upper"))assert(x<156 && y<82);
            if(is("both"))assert(x<156 && (y<82 || y>=158));
            lit++;
        }
        if(is("both_halves"))assert(left>30 && right>100);
        if(is("left_half"))assert(left>30 && !right);
        if(is("right_half"))assert(!left && right>100);
        if(is("sequence")){
            /* Pair, arrow alone, sign alone, neither. Reused halves must
             * match the first frame and leave no pixels across the split. */
            int phase=posts%4;
            if(!phase){assert(lit>0);memcpy(copy.data,b->data,sizeof copy.data);}
            for(int y=0;y<H;y++)for(int x=0;x<W;x++){
                int off=y*STRIDE+4*x;
                int kept=(phase==0 || (phase==1 && x<78) || (phase==2 && x>=78)) && y<82 && x<156;
                if(kept)assert(!memcmp(b->data+off,copy.data+off,4));
                else assert(!memcmp(b->data+off,"\0\0\0",4));
            }
        }else if(is("clear_box"))assert(!lit);
        /* In a live JVM session the timer can post a transparent frame. */
        else if(getenv("MOCK_HUD") || !posts)assert(lit>0);
        if(is("red")){
            assert(red>700 && blue==0 && white>1000 && antialias>130);
            assert(b->data[4*STRIDE+78*4+3] && b->data[81*STRIDE+78*4+3]);
            assert(b->data[43*STRIDE+39*4+3] && b->data[43*STRIDE+116*4+3]);
        }
        if(outline)assert(edge>=120);
        if(is("alpha_turn"))assert(antialias>40 && dim>50 && white>500);
        if(is("ring"))assert(dim>100 && white==0);
        if(is("angled"))assert(white>100);
        if(is("eight")){
            assert(dim==0 && white>100);
            for(int j=0;j<8;j++){
                assert(lanes[j]>=2 && lanes[j]<=5);
                assert((b->data[80*STRIDE+(11+j*19)*4+3]>0)==(j<2));
            }
        }
    }
    if(is("silent")){
        if(alpha)assert(b->data[3*STRIDE+3*4] && b->data[(H-4)*STRIDE+(W-4)*4]);
        else assert(b->data[6*STRIDE+6*4] && b->data[(H-7)*STRIDE+(W-7)*4] && b->data[100*STRIDE+180*4]);
    }
    if(is("full_frame")){
        assert(b->data[3*STRIDE+3*4] && b->data[(H-4)*STRIDE+(W-4)*4]);
    }
    posts++;return 0;
}
static int ipte_open(void **h){assert(!session++);*h=&session;return 0;}
static int ipte_close(void *h){assert(h==&session && session==1 && !allocation);session=0;return 0;}
static int ipte_size(void *h,int id,int *w,int *height){
    assert(h==&session && (id==60 || (id==155 && posts>0)));
    *w=W;*height=H;return is("noiptepos") || (id==60 && is("nostock"))?3:0;
}
static int ipte_enable(void *h){assert(h==&session);return 0;}
static int ipte_buffer(void *h,void **buf,int w,int height){
    assert(h==&session && !allocation++ && w==W && height==H);
    descriptor.width=w;descriptor.height=height;
    descriptor.stride=is("capture_stride")?STRIDE+4:STRIDE;
    descriptor.pixels=is("capture_ptr")?frame.data:captured.data;
    descriptor.buffer=is("capture_null")?NULL:&captured;
    *buf=&descriptor;return 0;
}
static int ipte_destroy(void *h,void *buf){
    assert(h==&session && buf==&descriptor && allocation==1);allocation=0;return 0;
}
static int ipte_capture(void *h,void *buf,int id,int x,int y,int w,int height){
    assert(h==&session && buf==&descriptor && !x && !y && w==W && height==H);
    memset(captured.data,0,sizeof captured.data);
    if(id==60){
        assert(!has_window && !posts);
        for(int row=180;row<200;row++)memset(captured.data+row*STRIDE+38*4,170,40*4);
    }else{
        assert(id==155 && posts);
        memcpy(captured.data,frame.data,sizeof frame.data);
    }
    if(is("capture_blank"))memset(captured.data,0,sizeof captured.data);
    if(is("capture_diff"))captured.data[0]^=1;
    return is("capturefail")?5:0;
}
void *fixture_library(void){assert(!is("forbid_ipte") && !is("silent"));return is("noipte")?NULL:&session;}
void *fixture_symbol(void *lib,const char *n){
    assert(lib==&session);
    if(!strcmp(n,"ipteOpen"))return (void *)ipte_open;
    if(!strcmp(n,"ipteClose"))return (void *)ipte_close;
    if(!strcmp(n,"ipteDisplayableSize"))return (void *)ipte_size;
    if(!strcmp(n,"ipteEnableCaptureMode"))return (void *)ipte_enable;
    if(!strcmp(n,"ipteCreateBuffer"))return (void *)ipte_buffer;
    if(!strcmp(n,"ipteDestroyBuffer"))return (void *)ipte_destroy;
    if(!strcmp(n,"ipteCaptureDisplayable"))return (void *)ipte_capture;
    return NULL;
}
int fixture_close(void *lib){assert(lib==&session && !session && !allocation);return 0;}

/* Rasterize the actual GL scissor calls into a padded top-down window.
 * This checks the ABI and ordering only, not the car's GPU implementation. */
static int libraries[3],initialized,connected,current,rgba,x0,y0,bw,bh;
static int dint_init(void){assert(!context && !initialized++);return 0;}
static int dint_create_window(int type,int id,int w,int h,const int *a,void **out){
    assert(initialized && !has_window && !type && id==155 && w==W && h==H);
    assert(a[0]==5 && a[1]==2 && a[2]==0);
    has_window=1;*out=&own;return 0;
}
static int dint_get_native_window(void *win,screen_window_t *out){
    assert(win==&own && has_window);*out=&own;return 0;
}
static int dint_destroy_window(void *win){
    assert(!connected && win==&own && has_window);has_window=0;return is("gpu_destroy");
}
static void dint_deinit(void){assert(!has_window && initialized);initialized=0;}
EGLDisplay eglGetDisplay(int n){assert(!n);return &connected;}
unsigned eglInitialize(EGLDisplay d,int *a,int *b){
    assert(d==&connected && !a && !b && !connected);connected=1;return 1;
}
unsigned eglChooseConfig(EGLDisplay d,const int *attrs,EGLConfig *cfg,int n,int *count){
    assert(d==&connected && connected && attrs[0]==EGL_SURFACE_TYPE && n==1);
    *count=is("gpu_config")?0:1;*cfg=&context;return 1;
}
EGLContext eglCreateContext(EGLDisplay d,EGLConfig cfg,EGLContext share,const int *attrs){
    assert(d==&connected && cfg==&context && !share && attrs[1]==2);return &current;
}
EGLSurface eglCreateWindowSurface(EGLDisplay d,EGLConfig cfg,void *win,const int *attrs){
    assert(d==&connected && cfg==&context && win==&own && !attrs);return &frame;
}
unsigned eglMakeCurrent(EGLDisplay d,EGLSurface draw,EGLSurface read,EGLContext c){
    assert(d==&connected && connected && draw==read);
    if(c){assert(draw==&frame && c==&current);current=1;}
    else{assert(!draw);current=0;}
    return 1;
}
unsigned eglQuerySurface(EGLDisplay d,EGLSurface s,int attr,int *v){
    assert(d==&connected && s==&frame && current);
    *v=attr==EGL_WIDTH?W:is("gpu_size")?H+1:H;return 1;
}
unsigned eglSwapBuffers(EGLDisplay d,EGLSurface s){
    assert(d==&connected && current && s==&frame);
    if(is("gpu_swap") || (is("gpu_late") && posts==9))return 0;
    posts++;return 1;
}
unsigned eglDestroySurface(EGLDisplay d,EGLSurface s){assert(d==&connected && s==&frame && !current);return 1;}
unsigned eglDestroyContext(EGLDisplay d,EGLContext c){assert(d==&connected && c==&current && !current);return 1;}
unsigned eglTerminate(EGLDisplay d){assert(d==&connected && connected);connected=0;return 1;}
void glEnable(unsigned cap){assert(current && cap==GL_SCISSOR_TEST);}
void glScissor(int x,int y,int w,int h){x0=x;y0=H-y-h;bw=w;bh=h;}
void glClearColor(float r,float g,float b,float a){assert(r==g && r==b && a==1);rgba=r?255:0;}
void glClear(unsigned mask){
    assert(current && mask==GL_COLOR_BUFFER_BIT && x0>=0 && y0>=0 && x0+bw<=W && y0+bh<=H);
    for(int y=y0;y<y0+bh;y++)for(int x=x0;x<x0+bw;x++){
        unsigned char *p=frame.data+y*STRIDE+4*x;
        p[0]=p[1]=p[2]=rgba;p[3]=255;
    }
}
unsigned glGetError(void){return 0;}
void *gpu_fixture_open(const char *name){
    const char *names[]={"libdisplayinit.so","libEGL.so.1","libGLESv2.so.2"};
    for(int i=0;i<3;i++)if(!strcmp(name,names[i])){
        if(i==0 && is("gpu_missing"))return NULL;
        assert(!libraries[i]++);return libraries+i;
    }
    abort();
}
void *gpu_fixture_symbol(void *lib,const char *name){
    if(is("gpu_symbol") && !strcmp(name,"glClear"))return NULL;
#define EXPORT(i,fn) if(!strcmp(name,#fn)){assert(lib==libraries+i);return (void *)fn;}
    EXPORT(0,dint_init) EXPORT(0,dint_create_window) EXPORT(0,dint_get_native_window)
    EXPORT(0,dint_destroy_window) EXPORT(0,dint_deinit)
    EXPORT(1,eglGetDisplay) EXPORT(1,eglInitialize) EXPORT(1,eglChooseConfig)
    EXPORT(1,eglCreateContext) EXPORT(1,eglCreateWindowSurface) EXPORT(1,eglMakeCurrent)
    EXPORT(1,eglQuerySurface) EXPORT(1,eglSwapBuffers) EXPORT(1,eglDestroySurface)
    EXPORT(1,eglDestroyContext) EXPORT(1,eglTerminate)
    EXPORT(2,glEnable) EXPORT(2,glScissor) EXPORT(2,glClearColor) EXPORT(2,glClear) EXPORT(2,glGetError)
#undef EXPORT
    abort();
}
void gpu_fixture_close(void *lib){
    assert(!initialized && !connected && !has_window && *(int *)lib==1);
    *(int *)lib=0;
}
