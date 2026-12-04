/* Host regression test: compile with function sections and --gc-sections so
 * the unused encoder/JNI path does not need Android or crypto libraries.
 * cc -std=gnu11 -ffunction-sections -fdata-sections \
 *   -Iandroid/src/main/cpp/third_party/alac/addons \
 *   android/src/test/cpp/airplay2_sync_test.c -Wl,--gc-sections -pthread \
 *   -o /tmp/airplay2_sync_test && /tmp/airplay2_sync_test
 */
#include <assert.h>
#include <sys/socket.h>
#include <string.h>

static unsigned char packet[28];
static size_t packet_size;
static ssize_t capture_sendto(int fd, const void *data, size_t size, int flags,
                             const struct sockaddr *addr, socklen_t addrlen) {
    (void)fd; (void)flags; (void)addr; (void)addrlen;
    assert(size <= sizeof(packet));
    memcpy(packet, data, size);
    packet_size = size;
    return (ssize_t)size;
}
#define sendto capture_sendto
#include "../../main/cpp/airplay2_audio.c"
#undef sendto

FILE *g_ap2_logfile;
pthread_mutex_t g_ap2_logfile_mutex = PTHREAD_MUTEX_INITIALIZER;

static uint32_t read_u32(size_t offset) {
    uint32_t value;
    memcpy(&value, packet + offset, sizeof(value));
    return ntohl(value);
}

static void check_ntp(uint32_t timestamp, int first) {
    ap2_session_t session = {0};
    session.rtp_timestamp = timestamp;
    session.control_port = 7001;
    strcpy(session.host, "127.0.0.1");
    struct timespec before, after;
    clock_gettime(CLOCK_MONOTONIC, &before);
    assert(send_sync_ntp(&session, first) == 0);
    clock_gettime(CLOCK_MONOTONIC, &after);
    assert(packet_size == 20);
    assert(packet[0] == (first ? 0x90 : 0x80));
    assert(packet[1] == 0xd4 && packet[2] == 0 && packet[3] == 7);
    assert(read_u32(4) == timestamp - 88200U);
    assert(read_u32(16) == timestamp);
    assert((uint32_t)(read_u32(16) - read_u32(4)) == 88200U);
    assert(read_u32(8) >= (uint32_t)(before.tv_sec + NTP_EPOCH_DELTA));
    assert(read_u32(8) <= (uint32_t)(after.tv_sec + NTP_EPOCH_DELTA));
}

int main(void) {
    check_ntp(1205052887U, 1); /* Timestamp from the silent receiver session. */
    check_ntp(1205097239U, 0); /* Subsequent sync. */
    check_ntp(352U, 1);        /* Latency subtraction wraps uint32_t. */
    check_ntp(UINT32_MAX - 351U, 0);

    ap2_session_t session = {0};
    session.rtp_timestamp = 1205052887U;
    assert(send_sync_ptp(&session, 1) == 0);
    assert(packet_size == 28 && packet[1] == 0xd7);
    assert(read_u32(4) == session.rtp_timestamp - 88200U);
    assert(read_u32(16) == session.rtp_timestamp - 11025U);
    puts("AirPlay 2 NTP/PTP sync packet tests passed");
    return 0;
}
