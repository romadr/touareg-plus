/* C11 supplies both rectangles in the existing P2869 profile. Only switch
 * the phone's view area, never the decoder size or the instrument crop. */
#ifndef TP_YANDEX_POSITION_H
#define TP_YANDEX_POSITION_H

#include <string.h>

enum { TP_YANDEX_FREE = 0, TP_YANDEX_ROUTE = 18, TP_ROUTE_END_MS = 2000 };

typedef struct {
    char source[64];
    int named;
    int guiding;
    unsigned long long end_due;
} tp_map_state;

static int tp_yandex_name(const char *app) {
    return !strcmp(app, "Навигатор") || strstr(app, "Яндекс") || strstr(app, "яндекс") ||
           strstr(app, "Yandex") || strstr(app, "yandex");
}

/* An empty file is common during guidance. The phone can also publish
 * the name just once, separately from route_state. Observe both at the
 * controller's existing 500 ms poll, including while the window starts. */
static void tp_map_observe(tp_map_state *map, int stream_open, const char *snapshot,
                           unsigned long long now) {
    if (!stream_open || strstr(snapshot, "\nsession_active:b:false\n")) {
        *map = (tp_map_state){0};
        return;
    }
    map->named = 0;
    if (strstr(snapshot, "\nsession_active:b:true\n")) {
        const char *name = strstr(snapshot, "\nsource_name:s:");
        if (name) {
            name += sizeof("\nsource_name:s:") - 1;
            const char *end = strchr(name, '\n');
            if (end && end > name && (size_t)(end - name) < sizeof map->source) {
                int was_yandex = tp_yandex_name(map->source);
                int known = map->source[0] != 0;
                size_t len = end - name;
                strncpy(map->source, name, len);
                map->source[len] = 0;
                map->named = 1;
                if (known && was_yandex != tp_yandex_name(map->source)) {
                    map->guiding = 0;
                    map->end_due = 0;
                }
            }
        }
        const char *p = strstr(snapshot, "\nroute_state:n:");
        if (p) {
            p += sizeof("\nroute_state:n:") - 1;
            /* C11 considers 1 and rerouting states (e.g. 3, 6) active.
             * Never interpret a partial or invalid field as a stop. */
            if (*p >= '0' && *p <= '9' && p[1] == '\n') {
                if (*p != '0' && *p != '2') {
                    map->guiding = 1;
                    map->end_due = 0;
                } else if (map->guiding && !map->end_due) {
                    map->end_due = now + TP_ROUTE_END_MS;
                }
            }
        }
    }
    if (map->end_due && now >= map->end_due) {
        map->guiding = 0;
        map->end_due = 0;
    }
}

static int tp_yandex_area(const tp_map_state *map, const char *app, int base) {
    if (base == TP_YANDEX_ROUTE && !map->guiding && tp_yandex_name(app))
        return TP_YANDEX_FREE;
    return base;
}
#endif
