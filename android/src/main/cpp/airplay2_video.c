/**
 * AirPlay 2 video control link — see airplay2_video.h.
 */

#include "airplay2_video.h"
#include "airplay2_control.h"
#include "airplay2_crypto.h"

#include <errno.h>
#include <poll.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <strings.h>
#include <sys/socket.h>

#define TAG "AP2Video"
#include "airplay2_filelog.h"

/* Largest event request we accept (headers + body). Receiver messages are
 * small plists; playbackInfo replies with time ranges stay well under this. */
#define EVENT_CAPACITY (256 * 1024)
#define FRAME_MAX 1024

struct ap2_video_events {
    uint8_t read_key[32];   /* receiver → us */
    uint8_t write_key[32];  /* us → receiver */
    uint64_t read_nonce;
    uint64_t write_nonce;
    uint8_t pending[EVENT_CAPACITY];
    size_t used;
};

static struct ap2_video_events *events_of(ap2_session_t *s) {
    return (struct ap2_video_events *)s->video_events;
}

int ap2_video_open(ap2_session_t *s) {
    if (!s || !s->encrypted) {
        LOGE("video open: session not paired/encrypted");
        return -1;
    }
    s->video_mode = 1;
    if (ap2_setup_session(s) != 0) return -1;
    if (s->event_fd < 0) {
        LOGE("video open: no event channel");
        return -1;
    }

    struct ap2_video_events *e = calloc(1, sizeof(*e));
    if (!e) return -1;
    /* The receiver originates requests on this channel, so it writes with
     * the "Write" key and we decrypt with it (as pyatv's event channel). */
    if (ap2_hkdf_sha512(s->shared_secret, 32, "Events-Salt",
                        "Events-Write-Encryption-Key", e->read_key, 32) != 0 ||
        ap2_hkdf_sha512(s->shared_secret, 32, "Events-Salt",
                        "Events-Read-Encryption-Key", e->write_key, 32) != 0) {
        free(e);
        return -1;
    }
    s->video_events = e;

    if (ap2_record(s) != 0) return -1;
    LOGI("video link open: %s:%d event_fd=%d", s->host, s->rtsp_port, s->event_fd);
    return 0;
}

void ap2_video_free(ap2_session_t *s) {
    if (!s || !s->video_events) return;
    free(s->video_events);
    s->video_events = NULL;
}

/* ---- framing ---- */

static int send_all(int fd, const uint8_t *p, size_t n) {
    while (n) {
        ssize_t w = send(fd, p, n, MSG_NOSIGNAL);
        if (w <= 0) return -1;
        p += w; n -= (size_t)w;
    }
    return 0;
}

static int recv_exact(int fd, uint8_t *p, size_t n) {
    while (n) {
        ssize_t r = recv(fd, p, n, 0);
        if (r <= 0) return -1;
        p += r; n -= (size_t)r;
    }
    return 0;
}

static void nonce_of(uint64_t counter, uint8_t nonce[12]) {
    memset(nonce, 0, 12);
    for (int i = 0; i < 8; i++) nonce[4 + i] = (uint8_t)(counter >> (8 * i));
}

static int send_frames(int fd, struct ap2_video_events *e, const uint8_t *data, size_t len) {
    uint8_t cipher[FRAME_MAX], tag[16], aad[2], nonce[12];
    while (len) {
        size_t chunk = len > FRAME_MAX ? FRAME_MAX : len;
        aad[0] = (uint8_t)(chunk & 0xff);
        aad[1] = (uint8_t)(chunk >> 8);
        nonce_of(e->write_nonce++, nonce);
        if (ap2_chacha20_encrypt(e->write_key, nonce, aad, 2, data, chunk, cipher, tag) != 0 ||
            send_all(fd, aad, 2) || send_all(fd, cipher, chunk) || send_all(fd, tag, 16)) {
            return -1;
        }
        data += chunk;
        len -= chunk;
    }
    return 0;
}

/* Read and decrypt one frame, appending to the pending buffer. */
static int read_frame(int fd, struct ap2_video_events *e) {
    uint8_t aad[2], cipher[FRAME_MAX], tag[16], nonce[12];
    if (recv_exact(fd, aad, 2)) return -1;
    size_t n = aad[0] | ((size_t)aad[1] << 8);
    if (n == 0 || n > FRAME_MAX || n > sizeof(e->pending) - e->used) return -1;
    if (recv_exact(fd, cipher, n) || recv_exact(fd, tag, 16)) return -1;
    nonce_of(e->read_nonce++, nonce);
    if (ap2_chacha20_decrypt(e->read_key, nonce, aad, 2, cipher, n, tag,
                             e->pending + e->used) != 0) {
        LOGE("event frame failed to decrypt");
        return -1;
    }
    e->used += n;
    return 0;
}

/* ---- request parsing ---- */

static const uint8_t *find_crlfcrlf(const uint8_t *buf, size_t len) {
    for (size_t i = 0; i + 3 < len; i++) {
        if (buf[i] == '\r' && buf[i + 1] == '\n' && buf[i + 2] == '\r' && buf[i + 3] == '\n')
            return buf + i;
    }
    return NULL;
}

long ap2_video_parse_request(const uint8_t *buf, size_t len,
                             char *proto, size_t proto_cap,
                             char *cseq, size_t cseq_cap,
                             const uint8_t **body, size_t *body_len) {
    const uint8_t *end = find_crlfcrlf(buf, len);
    if (!end) return len >= EVENT_CAPACITY ? -1 : 0;
    size_t header_len = (size_t)(end - buf) + 4;

    /* Request line: METHOD SP PATH SP PROTO CRLF */
    const char *line = (const char *)buf;
    const char *line_end = memchr(line, '\r', header_len);
    if (!line_end) return -1;
    const char *sp2 = NULL;
    int spaces = 0;
    for (const char *p = line; p < line_end; p++) {
        if (*p == ' ') { spaces++; sp2 = p; }
    }
    if (spaces != 2 || !sp2) return -1;
    size_t plen = (size_t)(line_end - sp2 - 1);
    if (plen == 0 || plen >= proto_cap) return -1;
    memcpy(proto, sp2 + 1, plen);
    proto[plen] = '\0';
    if (strcmp(proto, "RTSP/1.0") != 0 && strcmp(proto, "HTTP/1.1") != 0) return -1;

    size_t content_length = 0;
    if (cseq_cap) cseq[0] = '\0';
    const char *p = line_end + 2;
    const char *hend = (const char *)end;
    while (p < hend) {
        const char *eol = memchr(p, '\r', (size_t)(hend - p) + 1);
        if (!eol || eol[1] != '\n') return -1;
        size_t n = (size_t)(eol - p);
        if (n >= 15 && strncasecmp(p, "Content-Length:", 15) == 0) {
            unsigned long v = 0;
            const char *q = p + 15;
            while (q < eol && *q == ' ') q++;
            if (q == eol) return -1;
            for (; q < eol; q++) {
                if (*q < '0' || *q > '9') return -1;
                v = v * 10 + (unsigned long)(*q - '0');
                if (v > EVENT_CAPACITY) return -1;
            }
            content_length = (size_t)v;
        } else if (n >= 5 && strncasecmp(p, "CSeq:", 5) == 0) {
            const char *q = p + 5;
            while (q < eol && *q == ' ') q++;
            size_t k = 0;
            for (; q < eol && k + 1 < cseq_cap; q++) {
                if (*q < '0' || *q > '9') return -1;
                cseq[k++] = *q;
            }
            if (cseq_cap) cseq[k] = '\0';
        }
        p = eol + 2;
    }

    if (content_length > EVENT_CAPACITY - header_len) return -1;
    size_t total = header_len + content_length;
    if (len < total) return 0;
    *body = buf + header_len;
    *body_len = content_length;
    return (long)total;
}

int ap2_video_next_event(ap2_session_t *s, int timeout_ms, uint8_t **body, size_t *len) {
    *body = NULL;
    *len = 0;
    struct ap2_video_events *e = events_of(s);
    if (!e || s->event_fd < 0) return -1;

    for (;;) {
        char proto[16], cseq[24];
        const uint8_t *b = NULL;
        size_t blen = 0;
        long used = ap2_video_parse_request(e->pending, e->used, proto, sizeof(proto),
                                            cseq, sizeof(cseq), &b, &blen);
        if (used < 0) {
            LOGE("malformed event request");
            return -1;
        }
        if (used > 0) {
            uint8_t *copy = NULL;
            if (blen) {
                copy = malloc(blen);
                if (!copy) return -1;
                memcpy(copy, b, blen);
            }
            char reply[128];
            int n = snprintf(reply, sizeof(reply),
                             "%s 200 OK\r\nContent-Length: 0\r\nAudio-Latency: 0\r\n%s%s%s\r\n",
                             proto, cseq[0] ? "CSeq: " : "", cseq, cseq[0] ? "\r\n" : "");
            memmove(e->pending, e->pending + used, e->used - (size_t)used);
            e->used -= (size_t)used;
            if (n <= 0 || send_frames(s->event_fd, e, (const uint8_t *)reply, (size_t)n) != 0) {
                free(copy);
                return -1;
            }
            *body = copy;
            *len = blen;
            return 1;
        }

        struct pollfd pfd = {.fd = s->event_fd, .events = POLLIN};
        int ready = poll(&pfd, 1, timeout_ms);
        if (ready < 0) return errno == EINTR ? 0 : -1;
        if (ready == 0) return 0;
        if (pfd.revents & (POLLERR | POLLNVAL)) return -1;
        if (read_frame(s->event_fd, e) != 0) return -1;
        /* After the first frame, only wait briefly for the rest of a
         * message that spans frames. */
        timeout_ms = 2000;
    }
}
