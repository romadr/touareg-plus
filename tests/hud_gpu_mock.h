/* Types for the host build only. ARM uses the SDK headers instead. */
#pragma once
typedef void *EGLDisplay,*EGLContext,*EGLSurface,*EGLConfig;
typedef int EGLint;
enum {
    EGL_DEFAULT_DISPLAY=0,EGL_SURFACE_TYPE=0x3033,EGL_WINDOW_BIT=4,EGL_RENDERABLE_TYPE=0x3040,
    EGL_OPENGL_ES2_BIT=4,EGL_RED_SIZE=0x3024,EGL_GREEN_SIZE=0x3023,EGL_BLUE_SIZE=0x3022,
    EGL_ALPHA_SIZE=0x3021,EGL_BUFFER_SIZE=0x3020,EGL_DEPTH_SIZE=0x3025,EGL_STENCIL_SIZE=0x3026,
    EGL_SAMPLE_BUFFERS=0x3032,EGL_SAMPLES=0x3031,EGL_NONE=0x3038,EGL_CONTEXT_CLIENT_VERSION=0x3098,
    EGL_WIDTH=0x3057,EGL_HEIGHT=0x3056,GL_SCISSOR_TEST=0xc11,GL_COLOR_BUFFER_BIT=0x4000,GL_NO_ERROR=0
};
void *gpu_fixture_open(const char *);
void *gpu_fixture_symbol(void *,const char *);
void gpu_fixture_close(void *);
EGLDisplay eglGetDisplay(int);
unsigned eglInitialize(EGLDisplay,int *,int *);
unsigned eglChooseConfig(EGLDisplay,const int *,EGLConfig *,int,int *);
EGLContext eglCreateContext(EGLDisplay,EGLConfig,EGLContext,const int *);
EGLSurface eglCreateWindowSurface(EGLDisplay,EGLConfig,void *,const int *);
unsigned eglMakeCurrent(EGLDisplay,EGLSurface,EGLSurface,EGLContext);
unsigned eglQuerySurface(EGLDisplay,EGLSurface,int,int *);
unsigned eglSwapBuffers(EGLDisplay,EGLSurface);
unsigned eglDestroySurface(EGLDisplay,EGLSurface);
unsigned eglDestroyContext(EGLDisplay,EGLContext);
unsigned eglTerminate(EGLDisplay);
void glEnable(unsigned);
void glScissor(int,int,int,int);
void glClearColor(float,float,float,float);
void glClear(unsigned);
unsigned glGetError(void);
