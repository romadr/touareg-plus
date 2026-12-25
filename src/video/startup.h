/* Touareg+ 1.0. Use monotonic time. A ready window wins even at a deadline. */
enum startup_action { TP_WAIT, TP_SHOW, TP_IDR, TP_RESTART };
static enum startup_action tp_startup(int ready, int requested, unsigned long long elapsed) {
    if (ready) return TP_SHOW;
    if (elapsed >= 8000) return TP_RESTART;
    if (!requested && elapsed >= 2000) return TP_IDR;
    return TP_WAIT;
}
static int tp_ready(const char *s, int child) {
    char expected[32];
    if (child <= 0) return 0;
    snprintf(expected, sizeof expected, "%d\n", child);
    return strcmp(s, expected) == 0;
}
