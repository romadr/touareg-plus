/* Optional P2869 navigation-style producer. The loader, context and window
 * are local to this short-lived test. Never register the navigator's ID. */
#ifdef TP_HUD_FIXTURE
#include "hud_gpu_mock.h"
#else
#include <EGL/egl.h>
#include <GLES2/gl2.h>
#endif

typedef struct {
    void *dint,*egl,*gl,*window;
    int (*init)(void);
    int (*create)(int,int,int,int,const int *,void **);
    int (*native)(void *,screen_window_t *);
    int (*destroy)(void *);
    void (*deinit)(void);
#define ENTRY(fn) __typeof__(&fn) fn
    ENTRY(eglGetDisplay); ENTRY(eglInitialize); ENTRY(eglChooseConfig);
    ENTRY(eglCreateContext); ENTRY(eglCreateWindowSurface); ENTRY(eglMakeCurrent);
    ENTRY(eglSwapBuffers); ENTRY(eglDestroySurface); ENTRY(eglDestroyContext);
    ENTRY(eglTerminate); ENTRY(eglQuerySurface);
    ENTRY(glEnable); ENTRY(glScissor); ENTRY(glClearColor); ENTRY(glClear); ENTRY(glGetError);
#undef ENTRY
    EGLDisplay display;
    EGLSurface surface;
    EGLContext context;
    int initialized,connected;
} Gpu;

#ifdef TP_HUD_FIXTURE
#define LOAD(name) gpu_fixture_open(name)
#define RESOLVE(lib,fn) gpu_fixture_symbol(lib,fn)
#define UNLOAD(lib) gpu_fixture_close(lib)
#else
#define LOAD(name) dlopen(name,RTLD_NOW|RTLD_LOCAL)
#define RESOLVE(lib,fn) dlsym(lib,fn)
#define UNLOAD(lib) dlclose(lib)
#endif

static int gpu_start(Gpu *g){
    g->dint=LOAD("libdisplayinit.so");
    g->egl=LOAD("libEGL.so.1");
    g->gl=LOAD("libGLESv2.so.2");
    if(!g->dint || !g->egl || !g->gl)return error("gpu_library");
#define BIND(lib,field,fn) if(!(g->field=(__typeof__(g->field))RESOLVE(g->lib,#fn)))return error("gpu_symbol")
    BIND(dint,init,dint_init);
    BIND(dint,create,dint_create_window);
    BIND(dint,native,dint_get_native_window);
    BIND(dint,destroy,dint_destroy_window);
    BIND(dint,deinit,dint_deinit);
#define API(lib,fn) BIND(lib,fn,fn)
    API(egl,eglGetDisplay); API(egl,eglInitialize); API(egl,eglChooseConfig);
    API(egl,eglCreateContext); API(egl,eglCreateWindowSurface); API(egl,eglMakeCurrent);
    API(egl,eglSwapBuffers); API(egl,eglDestroySurface); API(egl,eglDestroyContext);
    API(egl,eglTerminate); API(egl,eglQuerySurface);
    API(gl,glEnable); API(gl,glScissor); API(gl,glClearColor); API(gl,glClear); API(gl,glGetError);
#undef API
#undef BIND
    screen_window_t native=NULL;
    if(g->init())return error("gpu_init");
    g->initialized=1;
    /* navStartup 0x8dc4e4 uses type 0, {5, render_buffers, 0}. */
    static const int props[]={5,2,0};
    if(g->create(0,155,W,H,props,&g->window))return error("gpu_create");
    if(!g->window || g->native(g->window,&native) || !native)return error("gpu_window");
    g->display=g->eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if(!g->display || !g->eglInitialize(g->display,NULL,NULL))return error("gpu_display");
    g->connected=1;
    static const EGLint attrs[]={EGL_SURFACE_TYPE,EGL_WINDOW_BIT,EGL_RENDERABLE_TYPE,EGL_OPENGL_ES2_BIT,
        EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,EGL_ALPHA_SIZE,8,
        EGL_BUFFER_SIZE,32,EGL_DEPTH_SIZE,24,EGL_STENCIL_SIZE,8,
        EGL_SAMPLE_BUFFERS,1,EGL_SAMPLES,4,EGL_NONE};
    static const EGLint es2[]={EGL_CONTEXT_CLIENT_VERSION,2,EGL_NONE};
    EGLConfig config=NULL;
    EGLint count=0,w=0,h=0;
    if(!g->eglChooseConfig(g->display,attrs,&config,1,&count) || count!=1)return error("gpu_config");
    g->context=g->eglCreateContext(g->display,config,NULL,es2);
    if(!g->context)return error("gpu_context");
    g->surface=g->eglCreateWindowSurface(g->display,config,native,NULL);
    if(!g->surface || !g->eglMakeCurrent(g->display,g->surface,g->surface,g->context))
        return error("gpu_surface");
    if(!g->eglQuerySurface(g->display,g->surface,EGL_WIDTH,&w) ||
       !g->eglQuerySurface(g->display,g->surface,EGL_HEIGHT,&h) || w!=W || h!=H)
        return error("gpu_size");
    g->glEnable(GL_SCISSOR_TEST);
    puts("producer=dint_gles2 id=155 size=480x240");
    return 0;
}
static void gpu_box(void *target,int x,int y,int width,int height){
    Gpu *g=target;
    g->glScissor(x,H-y-height,width,height);
    g->glClear(GL_COLOR_BUFFER_BIT);
}
static int gpu_frame(Gpu *g,int tick,int mode){
    g->glClearColor(0,0,0,1);
    gpu_box(g,0,0,W,H);
    g->glClearColor(1,1,1,1);
    if(mode>=FIELD_FIRST)field(g,gpu_box,tick,mode);
    else chart(g,gpu_box,tick,0);
    if(g->glGetError()!=GL_NO_ERROR || !g->eglSwapBuffers(g->display,g->surface))
        return error("gpu_swap");
    return 0;
}
static int gpu_finish(Gpu *g){
    int failed=0;
    if(g->connected){
        if(!g->eglMakeCurrent(g->display,NULL,NULL,NULL))failed=1;
        if(g->surface && !g->eglDestroySurface(g->display,g->surface))failed=1;
        if(g->context && !g->eglDestroyContext(g->display,g->context))failed=1;
        if(!g->eglTerminate(g->display))failed=1;
    }
    if(g->window && g->destroy(g->window))failed=1;
    if(g->initialized)g->deinit();
    if(g->gl)UNLOAD(g->gl);
    if(g->egl)UNLOAD(g->egl);
    if(g->dint)UNLOAD(g->dint);
    return failed?error("destroy"):0;
}
#undef LOAD
#undef RESOLVE
#undef UNLOAD
