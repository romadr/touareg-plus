#ifndef TP_SPEED_LIMIT_H
#define TP_SPEED_LIMIT_H

#include <string.h>

#define TP_LIMIT_PARAM "showSpeedLimit=no"
enum { TP_SUGGEST_BYTES = 512, TP_URL_BYTES = TP_SUGGEST_BYTES + sizeof(TP_LIMIT_PARAM) };

/* suggestUI can override every preset. Keep the phone's scene and options.
 * The caller reserves room for one extra separator and the complete flag. */
static void tp_request_limit(char url[TP_URL_BYTES]) {
    char *query = url;
    while (*query && *query != '?' && *query != '#') ++query;
    char mark = *query;
    *query = 0;
    int cluster = !strcmp(url, "maps:/car/instrumentcluster") ||
                  !strcmp(url, "maps:/car/instrumentcluster/map");
    *query = mark;
    if (!cluster) return;

    /* Compact the query, removing only exact matches, including duplicates. */
    char *out = query, *p = query + (mark == '?');
    char separator = '?';
    if (mark == '?') {
        while (*p && *p != '#') {
            char *field = p;
            while (*p && *p != '=' && *p != '&' && *p != '#') ++p;
            char delimiter = *p;
            *p = 0;
            int limit = !strcmp(field, "showSpeedLimit");
            *p = delimiter;
            while (*p && *p != '&' && *p != '#') ++p;
            if (!limit && p != field) {
                *out++ = separator;
                memmove(out, field, p - field);
                out += p - field;
                separator = '&';
            }
            if (*p == '&') ++p;
        }
    }
    memmove(out + sizeof(TP_LIMIT_PARAM), p, strlen(p) + 1);
    *out = separator;
    memcpy(out + 1, TP_LIMIT_PARAM, sizeof(TP_LIMIT_PARAM) - 1);
}
#endif
