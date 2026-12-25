/* Run without a network or vehicle. Never pass an unapproved redirect to curl. */
#define main fetch_main
#include "../src/net/fetch.c"
#undef main
#include <assert.h>

int main(void) {
    assert(allowed(BASE "latest/download/ru-tpr1.manifest"));
    assert(allowed("https://release-assets.githubusercontent.com/asset?x=1"));
    assert(!allowed(NULL));
    assert(!allowed("http://github.com/x"));
    assert(!allowed("https://github.com.example/x"));
    assert(!allowed("https://github.com:8000/x"));
    assert(!allowed("https://github.com@other.test/"));
    assert(!allowed("https://github.com/\n"));
    assert(!allowed("https://github.com/\\host"));
    assert(!allowed("https://other.test/https://github.com/"));
    puts("PASS HTTPS redirect host restrictions");
    return 0;
}
