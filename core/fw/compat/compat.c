#include "openssl/sha.h"
#include "openssl/des.h"
#include <string.h>

/* ---------- SHA-256 (FIPS 180-4) ---------- */
static const uint32_t K[64] = {
0x428a2f98,0x71374491,0xb5c0fbcf,0xe9b5dba5,0x3956c25b,0x59f111f1,0x923f82a4,0xab1c5ed5,
0xd807aa98,0x12835b01,0x243185be,0x550c7dc3,0x72be5d74,0x80deb1fe,0x9bdc06a7,0xc19bf174,
0xe49b69c1,0xefbe4786,0x0fc19dc6,0x240ca1cc,0x2de92c6f,0x4a7484aa,0x5cb0a9dc,0x76f988da,
0x983e5152,0xa831c66d,0xb00327c8,0xbf597fc7,0xc6e00bf3,0xd5a79147,0x06ca6351,0x14292967,
0x27b70a85,0x2e1b2138,0x4d2c6dfc,0x53380d13,0x650a7354,0x766a0abb,0x81c2c92e,0x92722c85,
0xa2bfe8a1,0xa81a664b,0xc24b8b70,0xc76c51a3,0xd192e819,0xd6990624,0xf40e3585,0x106aa070,
0x19a4c116,0x1e376c08,0x2748774c,0x34b0bcb5,0x391c0cb3,0x4ed8aa4a,0x5b9cca4f,0x682e6ff3,
0x748f82ee,0x78a5636f,0x84c87814,0x8cc70208,0x90befffa,0xa4506ceb,0xbef9a3f7,0xc67178f2};
#define ROR(x,n) (((x)>>(n))|((x)<<(32-(n))))
static void sha_block(SHA256_CTX* c, const uint8_t* p) {
    uint32_t w[64], a,b,d,e,f,g,h,cc,t1,t2; int i;
    for (i=0;i<16;i++) w[i]=(uint32_t)p[i*4]<<24|(uint32_t)p[i*4+1]<<16|(uint32_t)p[i*4+2]<<8|p[i*4+3];
    for (i=16;i<64;i++){uint32_t s0=ROR(w[i-15],7)^ROR(w[i-15],18)^(w[i-15]>>3),s1=ROR(w[i-2],17)^ROR(w[i-2],19)^(w[i-2]>>10);w[i]=w[i-16]+s0+w[i-7]+s1;}
    a=c->h[0];b=c->h[1];cc=c->h[2];d=c->h[3];e=c->h[4];f=c->h[5];g=c->h[6];h=c->h[7];
    for (i=0;i<64;i++){t1=h+(ROR(e,6)^ROR(e,11)^ROR(e,25))+((e&f)^(~e&g))+K[i]+w[i];t2=(ROR(a,2)^ROR(a,13)^ROR(a,22))+((a&b)^(a&cc)^(b&cc));h=g;g=f;f=e;e=d+t1;d=cc;cc=b;b=a;a=t1+t2;}
    c->h[0]+=a;c->h[1]+=b;c->h[2]+=cc;c->h[3]+=d;c->h[4]+=e;c->h[5]+=f;c->h[6]+=g;c->h[7]+=h;
}
int SHA256_Init(SHA256_CTX* c){static const uint32_t iv[8]={0x6a09e667,0xbb67ae85,0x3c6ef372,0xa54ff53a,0x510e527f,0x9b05688c,0x1f83d9ab,0x5be0cd19};memcpy(c->h,iv,32);c->len=0;c->n=0;return 1;}
int SHA256_Update(SHA256_CTX* c,const void* data,size_t len){const uint8_t*p=(const uint8_t*)data;c->len+=len;while(len){size_t k=64-c->n;if(k>len)k=len;memcpy(c->buf+c->n,p,k);c->n+=k;p+=k;len-=k;if(c->n==64){sha_block(c,c->buf);c->n=0;}}return 1;}
int SHA256_Final(unsigned char* md,SHA256_CTX* c){uint64_t bits=c->len*8;uint8_t pad=0x80;SHA256_Update(c,&pad,1);pad=0;while(c->n!=56)SHA256_Update(c,&pad,1);uint8_t l[8];for(int i=0;i<8;i++)l[i]=(uint8_t)(bits>>(56-8*i));SHA256_Update(c,l,8);for(int i=0;i<8;i++){md[i*4]=c->h[i]>>24;md[i*4+1]=c->h[i]>>16;md[i*4+2]=c->h[i]>>8;md[i*4+3]=c->h[i];}return 1;}

/* ---------- DES (FIPS 46-3) ---------- */
static const uint8_t IP[64]={58,50,42,34,26,18,10,2,60,52,44,36,28,20,12,4,62,54,46,38,30,22,14,6,64,56,48,40,32,24,16,8,57,49,41,33,25,17,9,1,59,51,43,35,27,19,11,3,61,53,45,37,29,21,13,5,63,55,47,39,31,23,15,7};
static const uint8_t FP[64]={40,8,48,16,56,24,64,32,39,7,47,15,55,23,63,31,38,6,46,14,54,22,62,30,37,5,45,13,53,21,61,29,36,4,44,12,52,20,60,28,35,3,43,11,51,19,59,27,34,2,42,10,50,18,58,26,33,1,41,9,49,17,57,25};
static const uint8_t E[48]={32,1,2,3,4,5,4,5,6,7,8,9,8,9,10,11,12,13,12,13,14,15,16,17,16,17,18,19,20,21,20,21,22,23,24,25,24,25,26,27,28,29,28,29,30,31,32,1};
static const uint8_t P[32]={16,7,20,21,29,12,28,17,1,15,23,26,5,18,31,10,2,8,24,14,32,27,3,9,19,13,30,6,22,11,4,25};
static const uint8_t PC1[56]={57,49,41,33,25,17,9,1,58,50,42,34,26,18,10,2,59,51,43,35,27,19,11,3,60,52,44,36,63,55,47,39,31,23,15,7,62,54,46,38,30,22,14,6,61,53,45,37,29,21,13,5,28,20,12,4};
static const uint8_t PC2[48]={14,17,11,24,1,5,3,28,15,6,21,10,23,19,12,4,26,8,16,7,27,20,13,2,41,52,31,37,47,55,30,40,51,45,33,48,44,49,39,56,34,53,46,42,50,36,29,32};
static const uint8_t SH[16]={1,1,2,2,2,2,2,2,1,2,2,2,2,2,2,1};
static const uint8_t S[8][64]={
{14,4,13,1,2,15,11,8,3,10,6,12,5,9,0,7,0,15,7,4,14,2,13,1,10,6,12,11,9,5,3,8,4,1,14,8,13,6,2,11,15,12,9,7,3,10,5,0,15,12,8,2,4,9,1,7,5,11,3,14,10,0,6,13},
{15,1,8,14,6,11,3,4,9,7,2,13,12,0,5,10,3,13,4,7,15,2,8,14,12,0,1,10,6,9,11,5,0,14,7,11,10,4,13,1,5,8,12,6,9,3,2,15,13,8,10,1,3,15,4,2,11,6,7,12,0,5,14,9},
{10,0,9,14,6,3,15,5,1,13,12,7,11,4,2,8,13,7,0,9,3,4,6,10,2,8,5,14,12,11,15,1,13,6,4,9,8,15,3,0,11,1,2,12,5,10,14,7,1,10,13,0,6,9,8,7,4,15,14,3,11,5,2,12},
{7,13,14,3,0,6,9,10,1,2,8,5,11,12,4,15,13,8,11,5,6,15,0,3,4,7,2,12,1,10,14,9,10,6,9,0,12,11,7,13,15,1,3,14,5,2,8,4,3,15,0,6,10,1,13,8,9,4,5,11,12,7,2,14},
{2,12,4,1,7,10,11,6,8,5,3,15,13,0,14,9,14,11,2,12,4,7,13,1,5,0,15,10,3,9,8,6,4,2,1,11,10,13,7,8,15,9,12,5,6,3,0,14,11,8,12,7,1,14,2,13,6,15,0,9,10,4,5,3},
{12,1,10,15,9,2,6,8,0,13,3,4,14,7,5,11,10,15,4,2,7,12,9,5,6,1,13,14,0,11,3,8,9,14,15,5,2,8,12,3,7,0,4,10,1,13,11,6,4,3,2,12,9,5,15,10,11,14,1,7,6,0,8,13},
{4,11,2,14,15,0,8,13,3,12,9,7,5,10,6,1,13,0,11,7,4,9,1,10,14,3,5,12,2,15,8,6,1,4,11,13,12,3,7,14,10,15,6,8,0,5,9,2,6,11,13,8,1,4,10,7,9,5,0,15,14,2,3,12},
{13,2,8,4,6,15,11,1,10,9,3,14,5,0,12,7,1,15,13,8,10,3,7,4,12,5,6,11,0,14,9,2,7,11,4,1,9,12,14,2,0,6,10,13,15,3,5,8,2,1,14,7,4,10,8,13,15,12,9,0,3,5,6,11}};
static uint64_t perm(uint64_t in,const uint8_t* t,int n,int inbits){uint64_t o=0;for(int i=0;i<n;i++)o=(o<<1)|((in>>(inbits-t[i]))&1);return o;}
void DES_set_key_unchecked(DES_cblock* key, DES_key_schedule* ks){
    uint64_t k=0;for(int i=0;i<8;i++)k=(k<<8)|(*key)[i];
    uint64_t cd=perm(k,PC1,56,64);uint32_t c=(uint32_t)(cd>>28)&0xFFFFFFF,d=(uint32_t)cd&0xFFFFFFF;
    for(int i=0;i<16;i++){for(int j=0;j<SH[i];j++){c=((c<<1)|(c>>27))&0xFFFFFFF;d=((d<<1)|(d>>27))&0xFFFFFFF;}ks->k[i]=perm(((uint64_t)c<<28)|d,PC2,48,56);}
}
static uint64_t des_block(uint64_t b,const DES_key_schedule* ks,int enc){
    b=perm(b,IP,64,64);uint32_t l=(uint32_t)(b>>32),r=(uint32_t)b;
    for(int i=0;i<16;i++){uint64_t x=perm(r,E,48,32)^ks->k[enc?i:15-i];uint32_t s=0;for(int j=0;j<8;j++){int six=(int)((x>>(42-6*j))&63);int row=((six&32)>>4)|(six&1),col=(six>>1)&15;s=(s<<4)|S[j][row*16+col];}
        uint32_t f=(uint32_t)perm(s,P,32,32);uint32_t t=l^f;l=r;r=t;}
    return perm(((uint64_t)r<<32)|l,FP,64,64);
}
static uint64_t ld(const unsigned char* p){uint64_t v=0;for(int i=0;i<8;i++)v=(v<<8)|p[i];return v;}
static void st(unsigned char* p,uint64_t v){for(int i=7;i>=0;i--){p[i]=(unsigned char)v;v>>=8;}}
void DES_cbc_encrypt(const unsigned char* in, unsigned char* out, long length, DES_key_schedule* ks, DES_cblock* ivec, int enc){
    uint64_t iv=ld(*ivec);
    for(long o=0;o<length;o+=8){unsigned char blk[8]={0};long n=length-o<8?length-o:8;memcpy(blk,in+o,n);uint64_t v=ld(blk);
        if(enc){v=des_block(v^iv,ks,1);iv=v;st(out+o,v);}else{uint64_t p=des_block(v,ks,0)^iv;iv=v;unsigned char ob[8];st(ob,p);memcpy(out+o,ob,n);}}
}
