/* cc -std=gnu11 -Iandroid/src/main/cpp \
 * android/src/test/cpp/airplay2_setup_plist_test.c \
 * android/src/main/cpp/airplay2_plist.c -o /tmp/ap2_setup_plist_test
 */
#include "airplay2_plist.h"
#include <assert.h>
#include <stdlib.h>
#include <string.h>
int main(void) {
    const char *names[] = {NULL, "Android"};
    for (int i = 0; i < 2; ++i) {
        uint8_t *body; size_t len;
        assert(ap2_plist_build_setup_session_ntp("device", "session", names[i], 1234, &body, &len) == 0);
        ap2_plist_value_t *root = ap2_plist_parse(body, len);
        assert(root);
        const char *protocol = ap2_plist_dict_get_string(root, "timingProtocol");
        assert(protocol && strcmp(protocol, "NTP") == 0);
        assert(ap2_plist_dict_get_int(root, "timingPort", -1) == 1234);
        assert(strcmp(ap2_plist_dict_get_string(root, "groupUUID"), "session") == 0);
        ap2_plist_free(root); free(body);
    }
}
