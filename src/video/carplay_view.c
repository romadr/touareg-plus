/* Transplant the verified Touareg+ CarPlay resource between two P2869 ZIPs. */
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define NAME "Cm_0409.jxe"
#define MAX_ZIP (32u * 1024u * 1024u)

struct zip {
    unsigned char *data;
    size_t size, directory, end;
    unsigned count;
};

struct member {
    size_t index, local, end;
};

static unsigned read16(const unsigned char *p) {
    return p[0] | (unsigned)p[1] << 8;
}

static uint32_t read32(const unsigned char *p) {
    return read16(p) | (uint32_t)read16(p + 2) << 16;
}

static void write32(unsigned char *p, uint32_t value) {
    for (unsigned i = 0; i < 4; ++i) p[i] = (unsigned char)(value >> (8 * i));
}

static int read_zip(struct zip *zip, const char *path) {
    FILE *file = fopen(path, "rb");
    if (!file) return 0;
    long length = fseek(file, 0, SEEK_END) == 0 ? ftell(file) : -1;
    if (length >= 22 && (unsigned long)length <= MAX_ZIP && fseek(file, 0, SEEK_SET) == 0) {
        zip->size = (size_t)length;
        zip->data = malloc(zip->size);
        if (!zip->data || fread(zip->data, 1, zip->size, file) != zip->size) zip->size = 0;
    }
    fclose(file);
    if (!zip->size) return 0;
    size_t pos = zip->size - 22;
    size_t first = pos > 65535 ? pos - 65535 : 0;
    for (;;) {
        const unsigned char *p = zip->data + pos;
        if (read32(p) == 0x06054b50 && read16(p + 20) == zip->size - pos - 22 && !read32(p + 4)) {
            zip->count = read16(p + 10);
            zip->directory = read32(p + 16);
            zip->end = pos;
            return zip->count && zip->count != 65535 && zip->count == read16(p + 8) &&
                   zip->directory <= pos && read32(p + 12) == pos - zip->directory;
        }
        if (pos == first) return 0;
        --pos;
    }
}

static size_t record_size(const unsigned char *p) {
    return 46u + read16(p + 28) + read16(p + 30) + read16(p + 32);
}

static int find_member(const struct zip *zip, struct member *member) {
    size_t pos = zip->directory;
    for (unsigned i = 0; i < zip->count; ++i) {
        const unsigned char *p = zip->data + pos;
        if (zip->end - pos < 46 || read32(p) != 0x02014b50 || record_size(p) > zip->end - pos) return 0;
        size_t local = read32(p + 42), packed = read32(p + 20);
        size_t name = read16(p + 28);
        if (read16(p + 34) || local > zip->directory || zip->directory - local < 30) return 0;
        const unsigned char *header = zip->data + local;
        size_t prefix = 30u + read16(header + 26) + read16(header + 28);
        if (read32(header) != 0x04034b50 || name != read16(header + 26) ||
            prefix > zip->directory - local || packed > zip->directory - local - prefix ||
            memcmp(p + 46, header + 30, name)) return 0;
        if (name == sizeof NAME - 1 && !memcmp(p + 46, NAME, name)) {
            if (member->index || (read16(p + 8) & 1)) return 0;
            size_t end = local + prefix + packed;
            if (read16(p + 8) & 8) {
                if (zip->directory - end < 12) return 0;
                if (read32(zip->data + end) == 0x08074b50) end += 4;
                if (zip->directory - end < 12 || memcmp(zip->data + end, p + 16, 12)) return 0;
                end += 12;
            } else if (memcmp(header + 14, p + 16, 12)) return 0;
            *member = (struct member){pos, local, end};
        }
        pos += record_size(p);
    }
    if (!member->index || pos != zip->end) return 0;
    for (pos = zip->directory; pos < zip->end; pos += record_size(zip->data + pos)) {
        if (pos == member->index) continue;
        const unsigned char *p = zip->data + pos;
        size_t local = read32(p + 42);
        if (local >= member->end) continue;
        const unsigned char *header = zip->data + local;
        size_t end = local + 30u + read16(header + 26) + read16(header + 28) + read32(p + 20);
        if (read16(p + 8) & 8) end += 12;
        if (end > member->local) return 0;
    }
    return 1;
}

static int write_bytes(FILE *file, const unsigned char *data, size_t size) {
    return fwrite(data, 1, size, file) == size;
}

static int transplant(FILE *out, const struct zip *zip, const struct member *old,
                      const struct zip *reference, const struct member *replacement) {
    size_t length = replacement->end - replacement->local;
    size_t removed = old->end - old->local;
    size_t directory = zip->directory - removed + length;
    if (!write_bytes(out, zip->data, old->local) ||
        !write_bytes(out, reference->data + replacement->local, length) ||
        !write_bytes(out, zip->data + old->end, zip->directory - old->end)) return 0;
    size_t written = 0;
    for (size_t pos = zip->directory; pos < zip->end; pos += record_size(zip->data + pos)) {
        const unsigned char *p = zip->data + pos;
        size_t local = read32(p + 42);
        if (pos == old->index) p = reference->data + replacement->index;
        else if (local >= old->end) local = local - removed + length;
        unsigned char header[46];
        memcpy(header, p, sizeof header);
        write32(header + 42, (uint32_t)local);
        size_t record = record_size(p);
        if (!write_bytes(out, header, sizeof header) || !write_bytes(out, p + sizeof header, record - sizeof header)) return 0;
        written += record;
    }
    unsigned char end[22];
    memcpy(end, zip->data + zip->end, sizeof end);
    write32(end + 12, (uint32_t)written);
    write32(end + 16, (uint32_t)directory);
    return write_bytes(out, end, sizeof end) &&
           write_bytes(out, zip->data + zip->end + sizeof end, zip->size - zip->end - sizeof end);
}

int main(int argc, char **argv) {
    struct zip zip = {0}, reference = {0};
    struct member old = {0}, replacement = {0};
    int ok = 0;
    if (argc == 3 && !strcmp(argv[1], "check") && read_zip(&zip, argv[2]) && find_member(&zip, &old)) {
        const unsigned char *entry = zip.data + old.index;
        uint32_t crc = read32(entry + 16);
        const char *layout = "unknown";
        if (read32(entry + 24) == 18870) {
            if (crc == 0x67ab65b2) layout = "stock";
            if (crc == 0x55adae9c) layout = "patched";
        }
        ok = puts(layout) >= 0;
    } else if (argc == 4 && read_zip(&zip, argv[1]) && read_zip(&reference, argv[2]) &&
               find_member(&zip, &old) && find_member(&reference, &replacement)) {
        const unsigned char *entry = reference.data + replacement.index;
        if (read32(entry + 16) == 0x55adae9c && read32(entry + 24) == 18870) {
            FILE *out = fopen(argv[3], "wb");
            if (out) {
                ok = transplant(out, &zip, &old, &reference, &replacement);
                if (fclose(out)) ok = 0;
            }
        }
    }
    free(zip.data);
    free(reference.data);
    if (!ok) fputs("tp-carplay-view: cannot read or replace the CarPlay resource\n", stderr);
    return ok ? 0 : 1;
}
