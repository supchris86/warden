// SHA-1 and HMAC for the sign-in code. Small and slow is fine: it runs once a second at most.
// Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3.
#include "totp.h"
#include <string.h>

typedef struct { uint32_t h[5]; uint8_t buf[64]; uint64_t len; size_t used; } Sha1;

#define ROL(x, n) (((x) << (n)) | ((x) >> (32 - (n))))

static void sha1_block(Sha1 *s, const uint8_t *p) {
  uint32_t w[80];
  for (int i = 0; i < 16; i++) w[i] = (uint32_t)p[4 * i] << 24 | (uint32_t)p[4 * i + 1] << 16 | (uint32_t)p[4 * i + 2] << 8 | p[4 * i + 3];
  for (int i = 16; i < 80; i++) w[i] = ROL(w[i - 3] ^ w[i - 8] ^ w[i - 14] ^ w[i - 16], 1);
  uint32_t a = s->h[0], b = s->h[1], c = s->h[2], d = s->h[3], e = s->h[4];
  for (int i = 0; i < 80; i++) {
    uint32_t f, k;
    if (i < 20) { f = (b & c) | (~b & d); k = 0x5A827999; }
    else if (i < 40) { f = b ^ c ^ d; k = 0x6ED9EBA1; }
    else if (i < 60) { f = (b & c) | (b & d) | (c & d); k = 0x8F1BBCDC; }
    else { f = b ^ c ^ d; k = 0xCA62C1D6; }
    uint32_t t = ROL(a, 5) + f + e + k + w[i];
    e = d; d = c; c = ROL(b, 30); b = a; a = t;
  }
  s->h[0] += a; s->h[1] += b; s->h[2] += c; s->h[3] += d; s->h[4] += e;
}

static void sha1_init(Sha1 *s) {
  static const uint32_t h0[5] = { 0x67452301, 0xEFCDAB89, 0x98BADCFE, 0x10325476, 0xC3D2E1F0 };
  memcpy(s->h, h0, sizeof h0); s->len = 0; s->used = 0;
}

static void sha1_update(Sha1 *s, const uint8_t *p, size_t n) {
  s->len += n;
  while (n--) { s->buf[s->used++] = *p++; if (s->used == 64) { sha1_block(s, s->buf); s->used = 0; } }
}

static void sha1_final(Sha1 *s, uint8_t out[20]) {
  uint64_t bits = s->len * 8;
  uint8_t one = 0x80, zero = 0;
  sha1_update(s, &one, 1);
  while (s->used != 56) sha1_update(s, &zero, 1);
  uint8_t l[8];
  for (int i = 0; i < 8; i++) l[i] = (uint8_t)(bits >> (56 - 8 * i));
  sha1_update(s, l, 8);
  for (int i = 0; i < 5; i++) { out[4 * i] = s->h[i] >> 24; out[4 * i + 1] = s->h[i] >> 16; out[4 * i + 2] = s->h[i] >> 8; out[4 * i + 3] = s->h[i]; }
}

static void hmac_sha1(const uint8_t *key, size_t key_len, const uint8_t *msg, size_t n, uint8_t out[20]) {
  uint8_t k[64] = { 0 }, pad[64], inner[20];
  Sha1 s;
  if (key_len > 64) { sha1_init(&s); sha1_update(&s, key, key_len); sha1_final(&s, k); } else memcpy(k, key, key_len);
  for (int i = 0; i < 64; i++) pad[i] = k[i] ^ 0x36;
  sha1_init(&s); sha1_update(&s, pad, 64); sha1_update(&s, msg, n); sha1_final(&s, inner);
  for (int i = 0; i < 64; i++) pad[i] = k[i] ^ 0x5c;
  sha1_init(&s); sha1_update(&s, pad, 64); sha1_update(&s, inner, 20); sha1_final(&s, out);
  memset(k, 0, sizeof k); memset(pad, 0, sizeof pad);
}

uint32_t totp_code(const uint8_t *key, size_t key_len, uint64_t counter, int digits) {
  uint8_t msg[8], mac[20];
  for (int i = 7; i >= 0; i--) { msg[i] = counter & 0xFF; counter >>= 8; }
  hmac_sha1(key, key_len, msg, 8, mac);
  int o = mac[19] & 0x0F;
  uint32_t bin = (uint32_t)(mac[o] & 0x7F) << 24 | (uint32_t)mac[o + 1] << 16 | (uint32_t)mac[o + 2] << 8 | mac[o + 3];
  uint32_t mod = 1;
  for (int i = 0; i < digits; i++) mod *= 10;
  return bin % mod;
}
