/* Minimal QNX Screen ABI used by C11 Classic. The property and format values
 * match the calls in the P2869 reference, including RGBX=9 versus RGBA=8.
 * The runtime implementation is always the car's own libscreen.so.1. */
#pragma once
typedef struct _screen_context *screen_context_t;
typedef struct _screen_display *screen_display_t;
typedef struct _screen_pixmap *screen_pixmap_t;
typedef struct _screen_window *screen_window_t;
typedef struct _screen_buffer *screen_buffer_t;
enum {
    SCREEN_APPLICATION_CONTEXT=0, SCREEN_WAIT_IDLE=1,
    SCREEN_PROPERTY_BUFFER_SIZE=5, SCREEN_PROPERTY_FORMAT=14, SCREEN_PROPERTY_ID_STRING=20,
    SCREEN_PROPERTY_POINTER=34, SCREEN_PROPERTY_RENDER_BUFFERS=37, SCREEN_PROPERTY_SIZE=40,
    SCREEN_PROPERTY_STRIDE=44, SCREEN_PROPERTY_USAGE=48, SCREEN_PROPERTY_VISIBLE=51,
    SCREEN_PROPERTY_DISPLAY_COUNT=59, SCREEN_PROPERTY_DISPLAYS=60, SCREEN_PROPERTY_ID=87,
    SCREEN_FORMAT_RGBA8888=8, SCREEN_FORMAT_RGBX8888=9, SCREEN_USAGE_READ=2,
    SCREEN_USAGE_WRITE=4, SCREEN_USAGE_NATIVE=8, SCREEN_USAGE_OPENGL_ES2=32,
    SCREEN_TRANSPARENCY_SOURCE_OVER=3, SCREEN_BLIT_END=0,
    SCREEN_BLIT_SOURCE_X=1, SCREEN_BLIT_SOURCE_Y=2, SCREEN_BLIT_SOURCE_WIDTH=3,
    SCREEN_BLIT_SOURCE_HEIGHT=4, SCREEN_BLIT_DESTINATION_X=5, SCREEN_BLIT_DESTINATION_Y=6,
    SCREEN_BLIT_DESTINATION_WIDTH=7, SCREEN_BLIT_DESTINATION_HEIGHT=8, SCREEN_BLIT_TRANSPARENCY=10
};
int screen_create_context(screen_context_t *, int);
int screen_destroy_context(screen_context_t);
int screen_flush_context(screen_context_t,int);
int screen_create_pixmap(screen_pixmap_t *,screen_context_t);
int screen_create_pixmap_buffer(screen_pixmap_t);
int screen_destroy_pixmap(screen_pixmap_t);
int screen_create_window(screen_window_t *,screen_context_t);
int screen_create_window_buffers(screen_window_t,int);
int screen_set_pixmap_property_iv(screen_pixmap_t,int,const int *);
int screen_set_window_property_iv(screen_window_t,int,const int *);
int screen_set_window_property_cv(screen_window_t,int,int,const char *);
int screen_get_window_property_cv(screen_window_t,int,int,char *);
int screen_get_window_property_iv(screen_window_t,int,int *);
int screen_get_window_property_pv(screen_window_t,int,void **);
int screen_get_pixmap_property_pv(screen_pixmap_t,int,void **);
int screen_get_context_property_iv(screen_context_t,int,int *);
int screen_get_context_property_pv(screen_context_t,int,void **);
int screen_get_display_property_iv(screen_display_t,int,int *);
int screen_get_buffer_property_iv(screen_buffer_t,int,int *);
int screen_get_buffer_property_pv(screen_buffer_t,int,void **);
int screen_read_display(screen_display_t,screen_buffer_t,int,const int *,int);
int screen_post_window(screen_window_t,screen_buffer_t,int,const int *,int);
int screen_blit(screen_context_t,screen_buffer_t,screen_buffer_t,const int *);
