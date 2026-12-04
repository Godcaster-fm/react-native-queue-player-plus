/* Host test for incremental event parsing and acknowledgments.
 * cc -std=gnu11 -Iandroid/src/main/cpp \
 *   android/src/test/cpp/airplay2_video_event_test.c -o /tmp/ap2_video_event_test
 * /tmp/ap2_video_event_test
 * Encryption itself is exercised by the receiver integration probe; this test
 * replaces framing with deterministic plaintext chunks and tests reassembly.
 */
#include <assert.h>
#include <unistd.h>
#include <stdio.h>
#include "../../main/cpp/airplay2_video.c"

static char ack[256];
static size_t next_frame_size;
int ap2_hkdf_sha512(const uint8_t *key, size_t key_len, const char *salt,
                    const char *info, uint8_t *out, size_t len) {
    (void)key; (void)key_len; (void)salt; (void)info;
    memset(out, 0, len); return 0;
}
int ap2_send_encrypted(ap2_session_t *s, const uint8_t *data, size_t len) {
    (void)s; assert(len < sizeof(ack));
    memcpy(ack, data, len); ack[len] = 0; return 0;
}
int ap2_recv_decrypt_frame(ap2_session_t *s, uint8_t *out, size_t capacity) {
    size_t len = next_frame_size < capacity ? next_frame_size : capacity;
    return (int)recv(s->rtsp_fd, out, len, 0);
}
static void send_frame(int fd, const char *data, size_t length) {
    next_frame_size = length;
    assert(write(fd, data, length) == (ssize_t)length);
}
int main(void) {
    int sockets[2]; assert(socketpair(AF_UNIX, SOCK_STREAM, 0, sockets) == 0);
    ap2_session_t s = {0}; s.event_fd = sockets[0];
    assert(ap2_video_events_init(&s) == 0);
    uint8_t *body; size_t len;
    assert(ap2_video_event(&s, &body, &len) == 0);
    const char *header = "POST /event HTTP/1.1\r\nCSeq: 43\r\nContent-Length: 4\r\n\r\n";
    send_frame(sockets[1], header, 13);
    assert(ap2_video_event(&s, &body, &len) == 0);
    send_frame(sockets[1], header + 13, strlen(header) - 13);
    assert(ap2_video_event(&s, &body, &len) == 0);
    const char *combined = "dataPOST /event RTSP/1.0\r\nCSeq: 44\r\nContent-Length: 0\r\n\r\n";
    send_frame(sockets[1], combined, strlen(combined));
    assert(ap2_video_event(&s, &body, &len) == 1);
    assert(len == 4 && memcmp(body, "data", 4) == 0); free(body);
    assert(strstr(ack, "HTTP/1.1 200 OK") && strstr(ack, "CSeq: 43"));
    assert(ap2_video_event(&s, &body, &len) == 1); assert(len == 0); free(body);
    assert(strstr(ack, "RTSP/1.0 200 OK") && strstr(ack, "CSeq: 44"));
    ap2_video_events_free(&s);
    assert(ap2_video_events_init(&s) == 0);
    const char *bad = "POST /event HTTP/1.1\r\nContent-Length: 999999999\r\n\r\n";
    send_frame(sockets[1], bad, strlen(bad));
    assert(ap2_video_event(&s, &body, &len) == -1);
    ap2_video_events_free(&s); close(sockets[0]); close(sockets[1]);
    puts("AirPlay video event tests passed");
}
