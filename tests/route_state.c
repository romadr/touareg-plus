#include <assert.h>
#include <errno.h>
#include "state.c"

extern int rename_error;
static char state[16385];
static void read_state(void) {
    FILE *f=fopen(PPS_RG_PATH,"r");
    assert(f);
    size_t n=fread(state,1,sizeof(state)-1,f);
    assert(n>0 && n<16384);
    state[n]=0;
    fclose(f);
    char suffix[64];
    snprintf(suffix,sizeof(suffix),"snapshot_end:n:%u\n",tp_seq);
    assert(n>=strlen(suffix) && !strcmp(state+n-strlen(suffix),suffix));
}
static void consume(unsigned char *data,size_t n) {
    assert(n>=6 && read_be16(data+2)==n);
    switch(read_be16(data+4)) {
        case 0x5201: rg_on_update(data,n);break;
        case 0x5202: rg_on_maneuver(data,n);break;
        default: assert(0);
    }
    read_state();
}
static void denied(void) {
    rename_error=EACCES;
    rg_pps_init();
    assert(g_pps);
    tp_start_result_seen(0);
    read_state();
    assert(!tp_errors && strstr(state,"start_requests:n:1\n"));
    assert(strstr(state,"session_active:b:false\n"));
    char field[64];
    snprintf(field,sizeof(field),"replace_errno:n:%d\n",EACCES);
    assert(strstr(state,field));
    unsigned char turn[]={64,64,0,17,82,2, 0,6,0,1,0,8, 0,5,0,3,2};
    unsigned char start[]={64,64,0,30,82,1, 0,5,0,1,1, 0,8,0,10,0,0,0,140,
                           0,6,0,13,0,8, 0,5,0,20,1};
    consume(turn,sizeof(turn));
    consume(start,sizeof(start));
    assert(strstr(state,"slot_0_type:n:2\n") && strstr(state,"distance_known:n:1\n"));
    assert(strstr(state,"source_supports_rg:n:1\n") && strstr(state,field));
    unsigned seq=tp_seq;
    tp_start_result_seen(0);
    assert(tp_seq==seq); /* subscription status cannot renew a live turn */
}
int main(int argc,char **argv) {
    if(argc==2 && !strcmp(argv[1],"--denied")){denied();return 0;}
    rg_pps_init();
    assert(g_pps);
    if(argc>1) {
        unsigned char bytes[2048];
        char line[4098];
        while(fgets(line,sizeof(line),stdin)){
            size_t n=strcspn(line,"\n");
            assert(n%2==0 && n<=4096);
            for(int i=0;i<n/2;i++)assert(sscanf(line+2*i,"%2hhx",bytes+i)==1);
            consume(bytes,n/2);
            int head=g_rg_state.maneuver_list_count?g_rg_state.maneuver_list[0]:-1;
            printf("%d %d %u %d %d\n",g_rg_state.route_state,head,g_rg_state.dist_to_maneuver,
                !!strstr(state,"\ncurrent_slot:n:0\n"),tp_distance_known);
        }
        return 0;
    }
    unsigned char desc[]={64,64,0,17,82,2, 0,6,0,1,0,9, 0,5,0,3,2};
    unsigned char route[]={64,64,0,27,82,1, 0,5,0,1,1, 0,8,0,10,0,0,0,140, 0,8,0,13,0,8,0,9};
    consume(desc,sizeof(desc));
    consume(route,sizeof(route));
    assert(strstr(state,"current_slot:n:-1\n") && strstr(state,"head_index:n:8\n"));
    assert(!strstr(state,"slot_0_type"));
    desc[11]=8;
    consume(desc,sizeof(desc));
    assert(strstr(state,"slot_0_iap_idx:n:8\n") && strstr(state,"slot_1_iap_idx:n:9\n"));
    assert(strstr(state,"current_slot:n:0\n"));
    unsigned seq=tp_seq;
    route[19]=33; /* incomplete list after a valid distance */
    route[18]=77;
    rg_on_update(route,sizeof(route));
    assert(tp_seq==seq && tp_rejected==1 && g_rg_state.dist_to_maneuver==140);
    route[19]=0;route[18]=140;
    assert(strstr(state,"slot_0_exit_angle:n:1000\n"));
    unsigned char straight[]={64,64,0,18,82,2, 0,6,0,1,0,8, 0,6,0,11,0,0};
    consume(straight,sizeof(straight));
    assert(strstr(state,"slot_0_exit_angle:n:0\n"));
    consume(desc,sizeof(desc));
    assert(strstr(state,"slot_0_exit_angle:n:1000\n"));
    /* An open reader retains the old inode. No truncation during a batch. */
    FILE *prev=fopen(PPS_RG_PATH,"r");
    assert(prev);
    route[23]=route[24]=255;
    consume(route,sizeof(route));
    assert(!strstr(state,"slot_0_type") && slot_find(65535)<0);
    char old[16384];
    size_t got=fread(old,1,sizeof(old)-1,prev);old[got]=0;fclose(prev);
    assert(strstr(old,"slot_0_iap_idx:n:8\n"));
    unsigned char change[]={64,64,0,12,82,1,0,6,0,13,0,9};
    consume(change,sizeof(change));
    assert(strstr(state,"distance_known:n:0\n"));
    unsigned char stop[]={64,64,0,11,82,1,0,5,0,1,0};
    consume(stop,sizeof(stop));
    assert(slot_find(8)<0 && slot_find(9)<0 && strstr(state,"route_state:n:0\n"));
    route[10]=0;
    consume(route,sizeof(route));
    assert(!tp_distance_known && !g_rg_state.maneuver_list_count);
    /* One link with a description and two distinct route updates. */
    unsigned char first[]={64,64,0,25,82,1, 0,5,0,1,1, 0,8,0,10,0,0,0,10, 0,6,0,13,0,1};
    unsigned char second[]={64,64,0,25,82,2, 0,6,0,1,0,2, 0,5,0,3,1, 0,8,0,5,0,0,1,184};
    unsigned char batch[75];
    memcpy(batch,first,25);memcpy(batch+25,second,25);
    first[24]=2;
    memcpy(batch+50,first,25);
    tp_link_messages(batch,sizeof(batch));
    read_state();
    assert(tp_batches==2 && tp_repeated==3 && !tp_distance_known && slot_find(2)>=0);
    assert(strstr(state,"distance_pending:n:1") && strstr(state,"head_index:n:2"));
    consume(first,sizeof(first));consume(first,sizeof(first));
    assert(!tp_distance_known && tp_repeated==1);
    first[17]=1;first[18]=184;
    consume(first,sizeof(first));
    assert(tp_distance_known && !tp_repeated && g_rg_state.dist_to_maneuver==440);
    assert(strstr(state,"slot_0_type:n:1"));
    /* Unrelated payload bytes and truncated trailing messages cannot bind. */
    unsigned count=tp_descriptions;
    tp_link_messages(batch,49);
    assert(tp_descriptions==count && tp_rejected==2);
    batch[0]=0;tp_link_messages(batch,75);
    assert(tp_descriptions==count);
    /* A genuine short equal distance eventually becomes usable. */
    first[17]=0;first[18]=10;
    for(int i=0;i<4;i++)consume(first,sizeof(first));
    assert(tp_distance_known && g_rg_state.dist_to_maneuver==10);
    tp_new_session();
    read_state();
    assert(strstr(state,"session_active:b:false"));
    pps_begin(g_pps);
    for(int i=0;i<2000;i++)pps_write_int(g_pps,"oversize",i);
    assert(pps_end(g_pps)==HOOK_ERR_IO);
    read_state();
    assert(strstr(state,"session_active:b:false"));
    rename_error=EIO;
    pps_begin(g_pps);
    pps_write_int(g_pps,"should_not_replace",1);
    assert(pps_end(g_pps)==HOOK_ERR_IO);
    read_state();
    assert(strstr(state,"session_active:b:false"));
    pps_close(g_pps);
    denied();
    consume(stop,sizeof(stop));
    assert(strstr(state,"route_state:n:0\n") && !strstr(state,"slot_0_type"));
    puts("PASS denied snapshot replacement, complete turn and stop, no fallback on I/O error");
    puts("PASS native RG late description, slot order, sentinel, changed index, stop, atomic replacement and overflow");
    return 0;
}
