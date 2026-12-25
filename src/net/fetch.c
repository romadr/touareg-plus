/* One GitHub release file per process. P2869 provides libcurl and TLS in
 * QNX, but the built-in J9 URLConnection lacks the timeout methods. */
#include <curl/curl.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#define BASE "https://github.com/romadr/touareg-plus-data/releases/"
enum { FAILED=1, INVALID=2, MISSING=3 };

static int allowed(const char *url) {
    static const char *const origins[] = {
        "https://github.com/", "https://release-assets.githubusercontent.com/",
        "https://github-releases.githubusercontent.com/", "https://objects.githubusercontent.com/"
    };
    size_t i;
    if (!url || strpbrk(url, " \t\r\n\\")) return 0;
    for (i=0; i<sizeof(origins)/sizeof(origins[0]); ++i)
        if (!strncmp(url,origins[i],strlen(origins[i]))) return 1;
    return 0;
}

struct response {
    CURL *curl;
    size_t remaining, other;
};

static size_t receive(char *bytes, size_t size, size_t count, void *ctx) {
    struct response *r=ctx;
    long status=0;
    if (size!=1 || curl_easy_getinfo(r->curl,CURLINFO_RESPONSE_CODE,&status)!=CURLE_OK) return 0;
    /* Discard redirect and error pages, never mix them with the data. */
    if (status!=200) {
        if (count>r->other) return 0;
        r->other-=count;
        return count;
    }
    if (count>r->remaining) return 0;
    r->remaining-=count;
    return fwrite(bytes,1,count,stdout);
}

static int fetch(CURL *curl, const char *ca, const char *path, size_t limit) {
    char first[256], *url=first;
    int hop;
    struct response r={curl,limit,65536};
    if (strlen(path)>=sizeof(first)-sizeof(BASE) || strchr(path,'.')==NULL ||
        (strcmp(path,"latest/download/ru-tpr1.manifest") && strncmp(path,"download/ru-",12)))
        return INVALID;
    strcpy(first,BASE);
    strcat(first,path);
#define SET(key,value) if (curl_easy_setopt(curl,key,value)!=CURLE_OK) return FAILED
    SET(CURLOPT_CAINFO,ca);
    SET(CURLOPT_SSL_VERIFYPEER,1L);
    SET(CURLOPT_SSL_VERIFYHOST,2L);
    SET(CURLOPT_FOLLOWLOCATION,0L);
    SET(CURLOPT_PROXY,"");
    SET(CURLOPT_CONNECTTIMEOUT,12L);
    SET(CURLOPT_TIMEOUT,90L);
    SET(CURLOPT_LOW_SPEED_LIMIT,1L);
    SET(CURLOPT_LOW_SPEED_TIME,15L);
    SET(CURLOPT_USERAGENT,"TouaregPlus/1.0");
    SET(CURLOPT_WRITEFUNCTION,receive);
    SET(CURLOPT_WRITEDATA,&r);
    for (hop=0;hop<=5;++hop) {
        long status=0;
        if (!allowed(url)) return INVALID;
        /* CURLOPT_URL copies the string before the next perform. */
        SET(CURLOPT_URL,url);
        if (curl_easy_perform(curl)!=CURLE_OK ||
            curl_easy_getinfo(curl,CURLINFO_RESPONSE_CODE,&status)!=CURLE_OK) return FAILED;
        if (status==200) return fflush(stdout)==0 ? 0 : FAILED;
        if (status==404) return MISSING;
        if (status!=301 && status!=302 && status!=303 && status!=307 && status!=308) return FAILED;
        if (curl_easy_getinfo(curl,CURLINFO_REDIRECT_URL,&url)!=CURLE_OK) return INVALID;
    }
    return INVALID;
#undef SET
}

int main(int argc, char **argv) {
    long limit;
    int result=FAILED;
    CURL *curl;
    if (argc!=4) return INVALID;
    limit=strtol(argv[3],NULL,10);
    if (limit<=0 || limit>16777216) return INVALID;
    alarm(120);
    if (curl_global_init(CURL_GLOBAL_DEFAULT)!=CURLE_OK) return FAILED;
    curl=curl_easy_init();
    if (curl) {
        result=fetch(curl,argv[1],argv[2],(size_t)limit);
        curl_easy_cleanup(curl);
    }
    curl_global_cleanup();
    return result;
}
