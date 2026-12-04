/**
 * AirPlay 2 video ("play queue") control link.
 *
 * Receivers without the legacy `POST /play` endpoint (AirPlay SDK TVs such
 * as Roku, LG and Samsung; feature bit 49) take video as a URL queued on a
 * remote-control stream:
 *
 *   pair → SETUP (session) → RECORD → SETUP {streams:[{type:130}]}
 *        → POST /command {params:{data:<bplist command>}}  (X-Apple-StreamID)
 *
 * The receiver reports playback over the session's event channel as
 * `POST /command` requests which must each be answered 200. This module owns
 * that channel's ChaCha20-Poly1305 framing (keys from "Events-Salt") and the
 * session bring-up. Command bodies are built and parsed in Kotlin.
 *
 * Threading: [ap2_video_next_event] reads only the event socket and its own
 * cipher state, so one thread may block in it while another issues RTSP
 * requests on the control socket. Teardown must wait for the event reader
 * to return.
 */
#ifndef AIRPLAY2_VIDEO_H
#define AIRPLAY2_VIDEO_H

#include "airplay2_session.h"
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/**
 * Bring up the video control link on a paired, encrypted session
 * (ap2_connect() already succeeded): SETUP session, open the event channel,
 * RECORD. Marks the session as video-only so disconnect never touches the
 * audio pipeline. @return 0 on success, -1 on failure.
 */
int ap2_video_open(ap2_session_t *session);

/**
 * Wait up to [timeout_ms] for the next receiver request on the event
 * channel, answer it 200 and hand back its body.
 * @return 1 with *body (caller frees, may be NULL when empty) and *len set;
 *         0 on timeout; -1 when the channel is closed or corrupt.
 */
int ap2_video_next_event(ap2_session_t *session, int timeout_ms,
                         uint8_t **body, size_t *len);

/** Release event-channel state. Safe to call more than once. */
void ap2_video_free(ap2_session_t *session);

/* Exposed for unit tests: parse one complete request held in [buf].
 * @return bytes consumed (>0), 0 when more data is needed, -1 if malformed.
 * On success copies the protocol token and CSeq (decimal, possibly "")
 * and points *body and *body_len into [buf]. */
long ap2_video_parse_request(const uint8_t *buf, size_t len,
                             char *proto, size_t proto_cap,
                             char *cseq, size_t cseq_cap,
                             const uint8_t **body, size_t *body_len);

#ifdef __cplusplus
}
#endif

#endif /* AIRPLAY2_VIDEO_H */
