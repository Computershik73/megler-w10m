/*
 * Compiled code of many shapes, in Thumb and in ARM (`work` is work_t and work_a), and what makes the library one that is left as its file has it: the two names
 * DroidGuard's libraries export (core/src/arm/mg_patch.c, mg_patch_lib_pristine), with PRISTINE. The same numbers from the file's code and from a translation of it.
 */
typedef unsigned u32; typedef unsigned long long u64; typedef unsigned char u8; typedef __SIZE_TYPE__ size_t;
#define F __attribute__((noinline))
static u32 g_seed; static u32 g_table[256]; static double g_d[16]; static int g_calls;
extern void *memcpy(void *, const void *, size_t); extern int sprintf(char *, const char *, ...); extern size_t strlen(const char *);
extern double sin(double), pow(double, double);
F static u32 rnd(void) { g_seed = g_seed * 1103515245u + 12345u; return g_seed >> 8 ^ g_seed << 5; }
F static u32 crc(const u8 *p, u32 n) { u32 c = ~0u, i, k; if (!g_table[1]) for (i = 0; i < 256; i++) { u32 v = i; for (k = 0; k < 8; k++) v = v & 1 ? v >> 1 ^ 0xEDB88320u : v >> 1; g_table[i] = v; } while (n--) c = g_table[(c ^ *p++) & 255] ^ c >> 8; return ~c; }
F static int sw(int k, int x) {
    switch (k) { case 0: return x + 1; case 1: return x * 3; case 2: return x - 77; case 3: return x ^ 0x55555555; case 4: return -x; case 5: return x >> 3; case 6: return x << 5; case 7: return x % 1000; case 8: return x / 7;
    case 9: return x & 0xffff; case 10: return ~x; case 11: return x + 0x12345678; case 12: return x * x; case 13: return 13; case 14: return x | 1; case 15: g_calls++; return x; default: return 0; } }
F static int bigsw(int k, char *o) {
#define C(n) case n: return sprintf(o, "case " #n " of %d and %s", k, "a string") + n * 3;
    switch (k) { C(0) C(1) C(2) C(3) C(4) C(5) C(6) C(7) C(8) C(9) C(10) C(11) C(12) C(13) C(14) C(15) C(16) C(17) C(18) C(19) C(20) C(21) C(22) C(23) C(24) C(25) C(26) C(27) C(28) C(29) C(30) C(31) C(32) C(33) C(34) C(35) } return -1; }
typedef int (*cmp_t)(const void *, const void *);
F static int by(const void *a, const void *b) { u32 x = *(const u32 *)a, y = *(const u32 *)b; return x < y ? -1 : x > y; }
F static int by_down(const void *a, const void *b) { return -by(a, b); }
F static void sort(u32 *a, int n, cmp_t c) { int i, j; if (n < 2) return; if (n < 8) { for (i = 1; i < n; i++) for (j = i; j > 0 && c(&a[j - 1], &a[j]) > 0; j--) { u32 t = a[j]; a[j] = a[j - 1]; a[j - 1] = t; } return; }
    { u32 p = a[n / 2]; i = 0; j = n - 1; while (i <= j) { while (c(&a[i], &p) < 0) i++; while (c(&a[j], &p) > 0) j--; if (i <= j) { u32 t = a[i]; a[i++] = a[j]; a[j--] = t; } } sort(a, j + 1, c); sort(a + i, n - i, c); } }
F static double fl(double x, int n) { double s = 0.12345678901234567; int i; for (i = 0; i < n; i++) { s = s * 1.0000001 + x / (i + 3.25); if (s > 1e10) s -= 1e9; if (s < -7.5e8) s = -s * 0.333333333333; } g_d[n & 15] = s; return s; }
F static float ff(float a, float b) { return a * 1.2345f + b / 6.789f - (a > b ? 0.001953125f : 3.14159274f); }
F static u64 mul(u64 a, u64 b) { return a * b + (a >> 7) - (b << 3) + a / (b | 1) + a % (b | 3); }
F static u32 sat(int a, int b) { int r = a + b; if (r > 0x7fff) r = 0x7fff; else if (r < -0x8000) r = -0x8000; return (u32)r; }
F static int ack(int m, int n) { return m == 0 ? n + 1 : n == 0 ? ack(m - 1, 1) : ack(m - 1, ack(m, n - 1)); }
F static u32 it(u32 a, u32 b) { u32 r = 0; if (a > b) { r = a - b; a ^= 5; } else { r = b - a; b += 9; } if ((int)a < 0) r++; if (b & 1) r += 0x10000; else r ^= 0xABCDEF01u; return r + a + b; }
F static u32 abi(u32 a, u32 b, u32 c, u32 d, u64 e, u32 f, double g) { return a + 2 * b + 3 * c + 4 * d + (u32)e + (u32)(e >> 32) + f + (u32)g; }
F u32 work(u32 seed, u8 *mem, u32 n)
{
    static cmp_t const cs[2] = { by, by_down };
    u32 h = 17, i, a[64]; char t[96];
    g_seed = seed;
    for (i = 0; i < n; i++) mem[i] = (u8)rnd();
    h = h * 31 + crc(mem, n);
    for (i = 0; i < 40; i++) h = h * 31 + (u32)sw((int)(rnd() % 18), (int)rnd());
    for (i = 0; i < 37; i++) { h = h * 31 + (u32)bigsw((int)i, t); h = h * 31 + crc((u8 *)t, (u32)strlen(t)); }
    for (i = 0; i < 64; i++) a[i] = rnd();
    sort(a, 64, cs[seed & 1]); h = h * 31 + crc((u8 *)a, sizeof(a));
    { double d = fl((double)(int)rnd() / 1024.0, 60 + (int)(seed & 7)); u32 w[2]; float f = ff((float)rnd(), (float)rnd()); memcpy(w, &d, 8); h = h * 31 + w[0] + w[1]; memcpy(w, &f, 4); h = h * 31 + w[0]; }
    { u64 m = mul((u64)rnd() << 32 | rnd(), (u64)rnd() << 9 | rnd()); h = h * 31 + (u32)m + (u32)(m >> 32); }
    for (i = 0; i < 20; i++) h = h * 31 + sat((int)rnd(), (int)rnd()) + it(rnd(), rnd());
    h = h * 31 + (u32)ack(2, 5);
    h = h * 31 + abi(rnd(), rnd(), rnd(), rnd(), (u64)rnd() << 20, rnd(), 1234.75);
    { double d = sin((double)(rnd() & 1023) / 7.0) + pow(1.5, (double)(rnd() & 15)); u32 w[2]; memcpy(w, &d, 8); h = h * 31 + w[0] + w[1]; }
    return h + (u32)g_calls * 0;
}
#if defined(PRISTINE)
void Java_com_google_ccc_abuse_droidguard_DroidGuard_initNative(void) { }
void Java_com_google_ccc_abuse_droidguard_DroidGuard_closeNative(void) { }
#endif
