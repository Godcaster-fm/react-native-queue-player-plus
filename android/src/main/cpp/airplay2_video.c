/* AirPlay unified media control replies arrive on the encrypted event socket.
 * Protocol reference: dart_cast/doc/AIRPLAY.md and pyatv's EventChannel.
 * All calls are serialized by AirPlayVideoSession's IO dispatcher. */
#include "airplay2_video.h"
#include "airplay2_crypto.h"
#include "airplay2_rtsp.h"
#include <stdlib.h>
#include <string.h>
#include <stdio.h>
#include <strings.h>
#include <poll.h>
#include <sys/socket.h>

#define EVENT_CAPACITY (256 * 1024)
struct ap2_video_events {
    ap2_session_t cipher;
    uint8_t pending[EVENT_CAPACITY + 1];
    size_t used;
};

int ap2_video_events_init(ap2_session_t *s) {
    if (s->video_events) return 0;
    if (s->event_fd < 0) return -1;
    struct ap2_video_events *e = calloc(1, sizeof(*e));
    if (!e) return -1;
    e->cipher.rtsp_fd = s->event_fd;
    /* The receiver originates requests, so event read/write labels reverse. */
    if (ap2_hkdf_sha512(s->shared_secret, 32, "Events-Salt",
          "Events-Write-Encryption-Key", e->cipher.read_key, 32) != 0 ||
        ap2_hkdf_sha512(s->shared_secret, 32, "Events-Salt",
          "Events-Read-Encryption-Key", e->cipher.write_key, 32) != 0) {
        free(e); return -1;
    }
    struct timeval timeout = {.tv_sec = 3};
    setsockopt(s->event_fd, SOL_SOCKET, SO_RCVTIMEO, &timeout, sizeof(timeout));
    setsockopt(s->event_fd, SOL_SOCKET, SO_SNDTIMEO, &timeout, sizeof(timeout));
    s->video_events = e;
    return 0;
}

void ap2_video_events_free(ap2_session_t *s) {
    free(s->video_events);
    s->video_events = NULL;
}

int ap2_video_event(ap2_session_t *s, uint8_t **body, size_t *length) {
    *body = NULL; *length = 0;
    struct ap2_video_events *e = s->video_events;
    if (!e) return -1;
    for (;;) {
        e->pending[e->used] = 0;
        char *end = strstr((char *)e->pending, "\r\n\r\n");
        size_t header_size = end ? (size_t)(end - (char *)e->pending) + 4 : 0;
        size_t content_length = 0;
        char cseq[32] = "0";
        char protocol[16] = "RTSP/1.0";
        if (end) {
            char *line = strstr((char *)e->pending, "\r\n");
            if (!line) return -1;
            /* Only accept request lines, and bound every echoed field. */
            char method[16], path[256];
            if (sscanf((char *)e->pending, "%15s %255s %15s", method, path, protocol) != 3 ||
                (strcmp(protocol, "RTSP/1.0") && strcmp(protocol, "HTTP/1.1"))) return -1;
            while (line < end) {
                line += 2;
                char *next = strstr(line, "\r\n");
                if (!next || next > end) break;
                if (!strncasecmp(line, "Content-Length:", 15)) {
                    char *tail;
                    unsigned long n = strtoul(line + 15, &tail, 10);
                    if (tail != next || n > EVENT_CAPACITY) return -1;
                    content_length = (size_t)n;
                } else if (!strncasecmp(line, "CSeq:", 5)) {
                    unsigned long seq = strtoul(line + 5, NULL, 10);
                    snprintf(cseq, sizeof(cseq), "%lu", seq);
                }
                line = next;
            }
            if (content_length > EVENT_CAPACITY - header_size) return -1;
            size_t total = header_size + content_length;
            if (e->used >= total) {
                uint8_t *out = malloc(content_length ? content_length : 1);
                if (!out) return -1;
                memcpy(out, e->pending + header_size, content_length);
                char reply[128];
                int n = snprintf(reply, sizeof(reply),
                    "%s 200 OK\r\nContent-Length: 0\r\nAudio-Latency: 0\r\nCSeq: %s\r\n\r\n",
                    protocol, cseq);
                if (ap2_send_encrypted(&e->cipher, (uint8_t *)reply, (size_t)n)) {
                    free(out); return -1;
                }
                memmove(e->pending, e->pending + total, e->used - total);
                e->used -= total;
                *body = out; *length = content_length;
                return 1;
            }
        }
        struct pollfd fd = {.fd = s->event_fd, .events = POLLIN};
        int ready = poll(&fd, 1, 0);
        if (ready < 0) return -1;
        if (!ready) return 0;
        if (!(fd.revents & POLLIN)) return -1;
        int n = ap2_recv_decrypt_frame(&e->cipher, e->pending + e->used,
                                      EVENT_CAPACITY - e->used);
        if (n <= 0) return -1;
        e->used += (size_t)n;
    }
}
