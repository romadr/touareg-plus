/* RLE assets at native output size. Index zero in the palette is transparent.
 * Entries 5..160 are exact limits. Icon keys are defined by dozor.HudSign. */
#include "signs.inc"
enum { ARROW_W=156, ARROW_H=82, RADAR_TILE=66, TILE_LINE=ARROW_W*4 };
typedef struct { unsigned char *p; int stride; } Surface;
/* Output is already at final resolution. Only the historical desktop
 * calibration fixture asks for RGBA instead of the P2869 byte order. */
static int radar_tile(Surface dst,unsigned key,int bgra){
    if(key>=sizeof(sign_offset)/sizeof(*sign_offset))return -1;
    unsigned i=sign_offset[key];
    if(i>=sizeof(sign_runs))return -1;
    int remaining=0,slot=0;
    for(int y=ARROW_H-SIGN_HEIGHT;y<ARROW_H;y++){
        unsigned char *p=dst.p+y*dst.stride;
        for(int x=0;x<ARROW_W;x++,p+=4){
            if(!remaining){
                if(i+1>=sizeof(sign_runs))return -1;
                remaining=1+sign_runs[i++];
                slot=sign_runs[i++];
            }
            if(slot){
                const unsigned char *c=sign_rgba[slot];
                p[0]=c[bgra?2:0];p[1]=c[1];p[2]=c[bgra?0:2];p[3]=c[3];
            }
            remaining--;
        }
    }
    return remaining?-1:0;
}
