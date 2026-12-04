#ifndef AIRPLAY2_VIDEO_H
#define AIRPLAY2_VIDEO_H
#include "airplay2_session.h"
int ap2_video_events_init(ap2_session_t *s);
void ap2_video_events_free(ap2_session_t *s);
/* 1 = event body, 0 = none, -1 = broken/malformed channel. Caller frees body. */
int ap2_video_event(ap2_session_t *s, uint8_t **body, size_t *length);
#endif
