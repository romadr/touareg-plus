/* Touareg+ Classic. Complete-picture framing from Touareg CN v25.3,
 * adapted to the European 2 MiB ring and r87 recovery. */
#ifndef TP_ACCESS_UNIT_H
#define TP_ACCESS_UNIT_H
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

static const uint8_t tp_end_au[] = {0,0,0,1,9,0xe0, 0,0,0,1,0x12,0xff};
#define TP_AU_LIMIT 0x1f0000u /* r87_poll_ring's largest accepted read */

#ifdef TP_RECEIVER
/* Assemble an entire access unit before publishing the producer position.
 * Leave space at the front for the parameter sets of an IDR. Short length
 * fields can expand significantly when converted to Annex B. */
static int tp_pack_au(const uint8_t *body, size_t n, unsigned lensz,
                      const uint8_t *ps, size_t psn, uint8_t **storage,
                      size_t *capacity, const uint8_t **data, size_t *size, int *idr) {
    const size_t limit = TP_AU_LIMIT - sizeof tp_end_au;
    size_t p = 0, w = psn;
    *size = 0;
    *data = NULL;
    *idr = 0;
    if (!body || !n || lensz < 1 || lensz > 4 || (psn && !ps) || psn > limit) return 0;
    while (p < n) {
        if (n - p < lensz) return 0;
        uint32_t len = 0;
        for (unsigned i = 0; i < lensz; ++i) len = (len << 8) | body[p++];
        if (!len || len > n - p || limit - w < 4 || len > limit - w - 4) return 0;
        size_t need = w + 4 + len + sizeof tp_end_au;
        if (need > *capacity) {
            size_t cap = *capacity ? *capacity : 4096;
            while (cap < need) cap *= 2;
            if (cap > TP_AU_LIMIT) cap = TP_AU_LIMIT;
            uint8_t *next = realloc(*storage, cap);
            if (!next) return 0;
            *storage = next;
            *capacity = cap;
        }
        if ((body[p] & 31) == 5) *idr = 1;
        memcpy(*storage + w, tp_end_au, 4);
        memcpy(*storage + w + 4, body + p, len);
        w += 4 + len;
        p += len;
    }
    if (*idr && psn) memcpy(*storage, ps, psn);
    memcpy(*storage + w, tp_end_au, sizeof tp_end_au);
    size_t start = *idr ? 0 : psn;
    *data = *storage + start;
    *size = w - start + sizeof tp_end_au;
    return 1;
}
#else
/* A slow reader may collect several whole pictures. Never mark a partial
 * read or a legacy C11 stream as a complete picture. */
static size_t tp_picture_size(const uint8_t *p, size_t n) {
    if (n < sizeof tp_end_au || memcmp(p + n - sizeof tp_end_au, tp_end_au, sizeof tp_end_au))
        return 0;
    for (size_t i = sizeof tp_end_au; i < n; ++i) {
        if (p[i-1] == 0xff && p[i-2] == 0x12 &&
            !memcmp(p + i - sizeof tp_end_au, tp_end_au, sizeof tp_end_au)) return i;
    }
    return n;
}
#endif
#endif
