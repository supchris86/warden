// Time-based one-time codes (RFC 6238, HMAC-SHA1, 30 seconds) worked out on the watch.
#pragma once
#include <stdint.h>
#include <stddef.h>
uint32_t totp_code(const uint8_t *key, size_t key_len, uint64_t counter, int digits);
