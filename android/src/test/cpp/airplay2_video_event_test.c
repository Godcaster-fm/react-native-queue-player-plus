/* Host test for the AirPlay video event-request parser.
 *
 *   cc -I android/src/main/cpp -I android/src/main/cpp/prebuilt/libsodium/include \
 *      -I android/src/main/cpp/third_party/openssl/include \
 *      android/src/test/cpp/airplay2_video_event_test.c \
 *      android/src/main/cpp/airplay2_video.c -o /tmp/video_test && /tmp/video_test
 */
#include "airplay2_video.h"
#include <assert.h>
#include <pthread.h>
#include <stdio.h>
#include <string.h>

/* Link stubs: the parser under test touches none of these. */
int ap2_setup_session(ap2_session_t *s) { (void)s; return -1; }
int ap2_record(ap2_session_t *s) { (void)s; return -1; }
int ap2_hkdf_sha512(const uint8_t *a, size_t b, const char *c, const char *d, uint8_t *e, size_t f) {
    (void)a; (void)b; (void)c; (void)d; (void)e; (void)f; return -1;
}
int ap2_chacha20_encrypt(const uint8_t *a, const uint8_t b[12], const uint8_t *c, size_t d,
                         const uint8_t *e, size_t f, uint8_t *g, uint8_t h[16]) {
    (void)a; (void)b; (void)c; (void)d; (void)e; (void)f; (void)g; (void)h; return -1;
}
int ap2_chacha20_decrypt(const uint8_t *a, const uint8_t b[12], const uint8_t *c, size_t d,
                         const uint8_t *e, size_t f, const uint8_t g[16], uint8_t *h) {
    (void)a; (void)b; (void)c; (void)d; (void)e; (void)f; (void)g; (void)h; return -1;
}
FILE *g_ap2_logfile = NULL;
pthread_mutex_t g_ap2_logfile_mutex = PTHREAD_MUTEX_INITIALIZER;

static long parse(const char *msg, size_t len, char *proto, char *cseq,
                  const uint8_t **body, size_t *blen) {
    return ap2_video_parse_request((const uint8_t *)msg, len, proto, 16, cseq, 24, body, blen);
}

int main(void) {
    char proto[16], cseq[24];
    const uint8_t *body;
    size_t blen;

    const char *ok = "POST /command RTSP/1.0\r\nContent-Length: 4\r\nCSeq: 17\r\n\r\nbodyNEXT";
    long n = parse(ok, strlen(ok), proto, cseq, &body, &blen);
    assert(n == (long)strlen(ok) - 4);
    assert(strcmp(proto, "RTSP/1.0") == 0 && strcmp(cseq, "17") == 0);
    assert(blen == 4 && memcmp(body, "body", 4) == 0);

    /* Body not fully arrived yet, then headers not complete yet. */
    assert(parse(ok, strlen(ok) - 6, proto, cseq, &body, &blen) == 0);
    assert(parse(ok, 20, proto, cseq, &body, &blen) == 0);

    /* No body and no CSeq. */
    const char *bare = "GET /x HTTP/1.1\r\n\r\n";
    assert(parse(bare, strlen(bare), proto, cseq, &body, &blen) == (long)strlen(bare));
    assert(blen == 0 && cseq[0] == '\0' && strcmp(proto, "HTTP/1.1") == 0);

    /* Malformed: response line, bad protocol, bad length, oversize, CSeq injection. */
    const char *bad[] = {
        "RTSP/1.0 200 OK\r\n\r\n",
        "POST /command FOO/9\r\n\r\n",
        "POST /command RTSP/1.0\r\nContent-Length: 4x\r\n\r\n",
        "POST /command RTSP/1.0\r\nContent-Length: 999999999\r\n\r\n",
        "POST /command RTSP/1.0\r\nCSeq: 1\rX\r\n\r\n",
        "POST /command RTSP/1.0\r\nContent-Length:\r\n\r\n",
    };
    for (size_t i = 0; i < sizeof(bad) / sizeof(bad[0]); i++) {
        long r = parse(bad[i], strlen(bad[i]), proto, cseq, &body, &blen);
        if (r != -1) { fprintf(stderr, "case %zu parsed: %ld\n", i, r); return 1; }
    }
    puts("airplay2_video_event_test: ok");
    return 0;
}
