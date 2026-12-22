// Minimal SHA-256 with the OpenSSL API names pspdecrypt uses (no OpenSSL on Android).
#pragma once
#include <stddef.h>
#include <stdint.h>
#ifdef __cplusplus
extern "C" {
#endif
typedef struct { uint32_t h[8]; uint64_t len; uint8_t buf[64]; size_t n; } SHA256_CTX;
int SHA256_Init(SHA256_CTX* c);
int SHA256_Update(SHA256_CTX* c, const void* data, size_t len);
int SHA256_Final(unsigned char* md, SHA256_CTX* c);
#ifdef __cplusplus
}
#endif
