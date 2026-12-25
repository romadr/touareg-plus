/* P2869 display 5. Only our own transparent window, no display capture.
 * A frame requires a live authorization from the Java owner. */
#include <stdio.h>
#include <unistd.h>
#include <errno.h>
#include <stdlib.h>
#include <sys/select.h>
#include <screen/screen.h>
#include "tile.h"

extern int screen_destroy_window(screen_window_t);
enum { WINDOW_TRANSPARENCY=46 };
typedef struct {
    screen_context_t app;
    screen_window_t window;
    int posted;
} Window;

static int error(const char *where){
    printf("error %s errno=%d\n",where,errno);
    return -1;
}

static int create(Window *p){
    int size[2]={W,H},fmt=SCREEN_FORMAT_RGBA8888,visible=1;
    int usage=SCREEN_USAGE_READ|SCREEN_USAGE_WRITE|SCREEN_USAGE_NATIVE;
    int transparency=SCREEN_TRANSPARENCY_SOURCE_OVER;
    const char *id="155";
    if(screen_create_window(&p->window,p->app) ||
       screen_set_window_property_cv(p->window,SCREEN_PROPERTY_ID_STRING,3,id) ||
       screen_set_window_property_iv(p->window,SCREEN_PROPERTY_FORMAT,&fmt) ||
       screen_set_window_property_iv(p->window,SCREEN_PROPERTY_USAGE,&usage) ||
       screen_set_window_property_iv(p->window,SCREEN_PROPERTY_SIZE,size) ||
       screen_set_window_property_iv(p->window,SCREEN_PROPERTY_BUFFER_SIZE,size) ||
       (screen_set_window_property_iv(p->window,WINDOW_TRANSPARENCY,&transparency)) ||
       screen_set_window_property_iv(p->window,SCREEN_PROPERTY_VISIBLE,&visible) ||
       screen_create_window_buffers(p->window,2) || screen_flush_context(p->app,0))
        return error("create");
    return 0;
}

static int surface(screen_buffer_t buffer,Surface *s){
    void *ptr=NULL;
    if(!buffer || screen_get_buffer_property_iv(buffer,SCREEN_PROPERTY_STRIDE,&s->stride) ||
       s->stride<LINE || s->stride>16384 ||
       screen_get_buffer_property_pv(buffer,SCREEN_PROPERTY_POINTER,&ptr) || !ptr)
        return error("buffer");
    s->p=ptr;
    return 0;
}

static int post(Window *p){
    if(!p->window && create(p))return -1;
    screen_buffer_t buffers[8]={0};
    Surface dst;
    int area[4]={0,0,W,H};
    if(screen_get_window_property_pv(p->window,SCREEN_PROPERTY_RENDER_BUFFERS,(void **)buffers) ||
       surface(buffers[0],&dst))return error("render");
    for(int y=0;y<H;y++){
        unsigned char *row=dst.p+y*dst.stride;
        if(y<ARROW_H){
            memcpy(row,g_nav_px+y*ARROW_W,TILE_LINE);
            memset(row+TILE_LINE,0,LINE-TILE_LINE);
        }else memset(row,0,LINE);
    }
    if(screen_post_window(p->window,buffers[0],1,area,0))return error("post");
    p->posted++;
    return 0;
}

static int command(void){
    fd_set fds;
    struct timeval timeout={3,0};
    unsigned char c;
    FD_ZERO(&fds);FD_SET(0,&fds);
    if(select(1,&fds,NULL,NULL,&timeout)!=1 || read(0,&c,1)!=1)return -1;
    return c;
}

int main(int argc,char **argv){
    Window w={0};
    if(argc!=2 || strcmp(argv[1],"live"))return 2;
    int rc=1,loaded=0;
    alarm(5);
    if(screen_create_context(&w.app,SCREEN_APPLICATION_CONTEXT))error("app");
    else{
        puts("ready");
        fflush(stdout);
        for(int i=0;i<1000000;i++){
            int c=command();
            if(c=='Q'){rc=0;break;}
            if(c=='T' || c=='S'){
                unsigned char key[3];
                for(int j=0;j<3;j++){
                    int b=command();
                    if(b<0)goto done;
                    key[j]=(unsigned char)b;
                }
                int right=c=='S'?command():FULL;
                if(c=='S' && right<0)break;
                int words=command();
                unsigned char wire[356];
                uint16_t values[178];
                if(words<0 || words>178)break;
                for(int off=0;off<words*2;){
                    int n=read(0,wire+off,words*2-off);
                    if(n<=0)goto done;
                    off+=n;
                }
                for(int j=0;j<words;j++)values[j]=(wire[2*j]<<8)|wire[2*j+1];
                if(render_tile((key[0]<<16)|(key[1]<<8)|key[2],values,words,right)){error("tile");break;}
                loaded=1;
            }else if(c!='F' || !loaded)break;
            if(post(&w))break;
            alarm(5);
            printf("ok %d\n",i);
            fflush(stdout);
        }
    }
done:
    if(w.window && screen_destroy_window(w.window)){error("destroy");rc=1;}
    if(w.app)screen_destroy_context(w.app);
    printf("end rc=%d posted=%d\n",rc,w.posted);
    return rc;
}
