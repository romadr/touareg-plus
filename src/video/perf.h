#ifndef TP_PERF_H
#define TP_PERF_H
/* Single writer per snapshot. Only the diagnostic worker talks to removable
 * media. An expired Java heartbeat stops reporting even after a crash. */
static int tp_measuring(void){
    struct stat s;
    struct timespec t;
    return stat("/tmp/tp_perf_on",&s)==0 && clock_gettime(CLOCK_REALTIME,&t)==0 &&
        t.tv_sec>=s.st_mtime && t.tv_sec-s.st_mtime<=6;
}
static long long tp_cpu_ms(void){
    struct timespec t;
    if(clock_gettime(CLOCK_PROCESS_CPUTIME_ID,&t))return -1;
    return (long long)t.tv_sec*1000+t.tv_nsec/1000000;
}
static void tp_sample(const char *name,const char *buf,int n,int capacity){
    if(n<=0 || n>=capacity)return;
    int fd=open(name,O_CREAT|O_TRUNC|O_WRONLY,0644);
    if(fd>=0){(void)write(fd,buf,n);close(fd);}
}
#endif
