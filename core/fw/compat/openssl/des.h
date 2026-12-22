// Minimal single-DES CBC with the OpenSSL API names pspdecrypt uses.
#pragma once
#include <stddef.h>
#include <stdint.h>
#ifdef __cplusplus
extern "C" {
#endif
typedef unsigned char DES_cblock[8];
typedef struct { uint64_t k[16]; } DES_key_schedule;
#define DES_ENCRYPT 1
#define DES_DECRYPT 0
void DES_set_key_unchecked(DES_cblock* key, DES_key_schedule* ks);
void DES_cbc_encrypt(const unsigned char* in, unsigned char* out, long length, DES_key_schedule* ks, DES_cblock* ivec, int enc);
#ifdef __cplusplus
}
#endif
