#include "kernels.h"
#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdlib>
#include <cstring>
#include <fcntl.h>
#include <sched.h>
#include <functional>
#include <memory>
#include <thread>
#include <unistd.h>
#include <vector>

namespace lp {
std::atomic<bool> g_cancel{false};
static std::atomic<uint64_t> g_sink{0};  // keeps results observable so work isn't optimised away
using Clock = std::chrono::steady_clock;
static double since(Clock::time_point t) { return std::chrono::duration<double>(Clock::now() - t).count(); }

struct Rng {
    uint64_t s;
    explicit Rng(uint64_t seed) : s(seed * 0x9E3779B97F4A7C15ull + 1) {}
    uint32_t next() { s ^= s << 13; s ^= s >> 7; s ^= s << 17; return uint32_t(s >> 32); }
    float unit() { return float(next() >> 8) / 16777216.f; }
};

// ---------- kernels ----------
static const uint32_t K[64] = {
0x428a2f98,0x71374491,0xb5c0fbcf,0xe9b5dba5,0x3956c25b,0x59f111f1,0x923f82a4,0xab1c5ed5,0xd807aa98,0x12835b01,0x243185be,0x550c7dc3,0x72be5d74,0x80deb1fe,0x9bdc06a7,0xc19bf174,
0xe49b69c1,0xefbe4786,0x0fc19dc6,0x240ca1cc,0x2de92c6f,0x4a7484aa,0x5cb0a9dc,0x76f988da,0x983e5152,0xa831c66d,0xb00327c8,0xbf597fc7,0xc6e00bf3,0xd5a79147,0x06ca6351,0x14292967,
0x27b70a85,0x2e1b2138,0x4d2c6dfc,0x53380d13,0x650a7354,0x766a0abb,0x81c2c92e,0x92722c85,0xa2bfe8a1,0xa81a664b,0xc24b8b70,0xc76c51a3,0xd192e819,0xd6990624,0xf40e3585,0x106aa070,
0x19a4c116,0x1e376c08,0x2748774c,0x34b0bcb5,0x391c0cb3,0x4ed8aa4a,0x5b9cca4f,0x682e6ff3,0x748f82ee,0x78a5636f,0x84c87814,0x8cc70208,0x90befffa,0xa4506ceb,0xbef9a3f7,0xc67178f2};
static inline uint32_t ror(uint32_t x, int n) { return (x >> n) | (x << (32 - n)); }
static void shaBlock(uint32_t* h, const uint8_t* p) {
    uint32_t w[64];
    for (int i = 0; i < 16; i++) w[i] = uint32_t(p[i*4]) << 24 | uint32_t(p[i*4+1]) << 16 | uint32_t(p[i*4+2]) << 8 | p[i*4+3];
    for (int i = 16; i < 64; i++) {
        uint32_t a = ror(w[i-15],7) ^ ror(w[i-15],18) ^ (w[i-15] >> 3), b = ror(w[i-2],17) ^ ror(w[i-2],19) ^ (w[i-2] >> 10);
        w[i] = w[i-16] + a + w[i-7] + b;
    }
    uint32_t v[8]; memcpy(v, h, 32);
    for (int i = 0; i < 64; i++) {
        uint32_t t1 = v[7] + (ror(v[4],6) ^ ror(v[4],11) ^ ror(v[4],25)) + ((v[4] & v[5]) ^ (~v[4] & v[6])) + K[i] + w[i];
        uint32_t t2 = (ror(v[0],2) ^ ror(v[0],13) ^ ror(v[0],22)) + ((v[0] & v[1]) ^ (v[0] & v[2]) ^ (v[1] & v[2]));
        v[7]=v[6]; v[6]=v[5]; v[5]=v[4]; v[4]=v[3]+t1; v[3]=v[2]; v[2]=v[1]; v[1]=v[0]; v[0]=t1+t2;
    }
    for (int i = 0; i < 8; i++) h[i] += v[i];
}
void sha256(const uint8_t* d, size_t n, uint8_t out[32]) {
    uint32_t h[8] = {0x6a09e667,0xbb67ae85,0x3c6ef372,0xa54ff53a,0x510e527f,0x9b05688c,0x1f83d9ab,0x5be0cd19};
    size_t i = 0;
    for (; i + 64 <= n; i += 64) shaBlock(h, d + i);
    uint8_t tail[128] = {0}; size_t r = n - i; memcpy(tail, d + i, r); tail[r] = 0x80;
    size_t len = r < 56 ? 64 : 128; uint64_t bits = uint64_t(n) * 8;
    for (int k = 0; k < 8; k++) tail[len - 1 - k] = uint8_t(bits >> (8 * k));
    for (size_t k = 0; k < len; k += 64) shaBlock(h, tail + k);
    for (int k = 0; k < 32; k++) out[k] = uint8_t(h[k/4] >> (24 - 8 * (k % 4)));
}

// Byte-oriented LZ: control <0x80 = literal run of c+1; otherwise match of (c&0x7f)+4 at a 16-bit distance.
size_t lzCompress(const uint8_t* in, size_t n, uint8_t* out) {
    static thread_local int32_t table[8192];
    std::fill(table, table + 8192, -1);
    size_t i = 0, o = 0, lit = 0;
    auto flush = [&](size_t end) {
        while (lit < end) { size_t k = std::min<size_t>(128, end - lit); out[o++] = uint8_t(k - 1); memcpy(out + o, in + lit, k); o += k; lit += k; }
    };
    while (i + 4 <= n) {
        uint32_t v; memcpy(&v, in + i, 4);
        uint32_t h = (v * 2654435761u) >> 19; int32_t c = table[h]; table[h] = int32_t(i);
        if (c >= 0 && i - size_t(c) < 65536 && memcmp(in + c, in + i, 4) == 0) {
            size_t m = 4; while (m < 131 && i + m < n && in[c + m] == in[i + m]) m++;
            flush(i); size_t d = i - size_t(c);
            out[o++] = uint8_t(0x80 | (m - 4)); out[o++] = uint8_t(d); out[o++] = uint8_t(d >> 8);
            i += m; lit = i;
        } else i++;
    }
    flush(n); return o;
}
size_t lzDecompress(const uint8_t* in, size_t n, uint8_t* out) {
    size_t i = 0, o = 0;
    while (i < n) {
        uint8_t c = in[i++];
        if (c < 0x80) { memcpy(out + o, in + i, c + 1u); i += c + 1u; o += c + 1u; }
        else { size_t m = (c & 0x7f) + 4, d = in[i] | in[i+1] << 8; i += 2; for (size_t k = 0; k < m; k++, o++) out[o] = out[o - d]; }
    }
    return o;
}
void fft(float* re, float* im, int n, bool inv) {
    for (int i = 1, j = 0; i < n; i++) { int b = n >> 1; for (; j & b; b >>= 1) j ^= b; j ^= b; if (i < j) { std::swap(re[i], re[j]); std::swap(im[i], im[j]); } }
    for (int len = 2; len <= n; len <<= 1) {
        double a = 2 * M_PI / len * (inv ? 1 : -1); float wr = float(cos(a)), wi = float(sin(a));
        for (int i = 0; i < n; i += len) {
            float cr = 1, ci = 0;
            for (int k = 0; k < len / 2; k++) {
                int p = i + k, q = p + len / 2;
                float xr = re[q]*cr - im[q]*ci, xi = re[q]*ci + im[q]*cr;
                re[q] = re[p]-xr; im[q] = im[p]-xi; re[p] += xr; im[p] += xi;
                float t = cr*wr - ci*wi; ci = cr*wi + ci*wr; cr = t;
            }
        }
    }
    if (inv) for (int i = 0; i < n; i++) { re[i] /= n; im[i] /= n; }
}

struct CpuState {
    std::vector<uint8_t> buf, out; std::vector<float> f; std::vector<uint32_t> src, u; Rng rng;
    CpuState(int kernel, int seed) : rng(uint64_t(seed) + 1) {
        if (kernel == SHA256 || kernel == COMPRESS) {
            buf.resize(65536); out.resize(65536 * 2);
            static const char* words[] = {"battery ","thermal ","galaxy ","score ","{\"value\":","frame ","sustained ","the "};
            size_t i = 0; while (i < buf.size()) { const char* w = words[rng.next() % 8]; while (*w && i < buf.size()) buf[i++] = uint8_t(*w++); if (i < buf.size() && rng.next() % 3 == 0) buf[i++] = uint8_t(rng.next()); }
        } else if (kernel == NBODY) { f.resize(256 * 7); for (auto& x : f) x = rng.unit(); }
        else if (kernel == FFT) { f.resize(8192); for (auto& x : f) x = rng.unit(); }
        else { src.resize(16384); for (auto& x : src) x = rng.next(); }
    }
    void unit(int kernel) {
        switch (kernel) {
        case SHA256: { uint8_t d[32]; sha256(buf.data(), buf.size(), d); buf[0] ^= d[0]; g_sink += d[1]; break; }
        case COMPRESS: g_sink += lzCompress(buf.data(), buf.size(), out.data()); break;
        case NBODY: {
            const int n = 256; float *x=&f[0], *y=x+n, *z=y+n, *vx=z+n, *vy=vx+n, *vz=vy+n, *m=vz+n;
            for (int i = 0; i < n; i++) {
                float ax=0, ay=0, az=0;
                for (int j = 0; j < n; j++) { float dx=x[j]-x[i], dy=y[j]-y[i], dz=z[j]-z[i]; float r=dx*dx+dy*dy+dz*dz+.01f; float s=m[j]/(r*sqrtf(r)); ax+=dx*s; ay+=dy*s; az+=dz*s; }
                vx[i]=(vx[i]+ax*1e-5f)*.999f; vy[i]=(vy[i]+ay*1e-5f)*.999f; vz[i]=(vz[i]+az*1e-5f)*.999f;
            }
            for (int i = 0; i < n; i++) { x[i]+=vx[i]*1e-4f; y[i]+=vy[i]*1e-4f; z[i]+=vz[i]*1e-4f; }
            g_sink += uint64_t(std::fabs(x[0]) * 1000); break; }
        case FFT: fft(&f[0], &f[4096], 4096, false); fft(&f[0], &f[4096], 4096, true); g_sink += uint64_t(std::fabs(f[1]) * 1000); break;
        case SORT: u = src; std::sort(u.begin(), u.end()); g_sink += u[7]; src[rng.next() % src.size()] = rng.next(); break;
        }
    }
};

// Runs unit(threadIndex) on every thread until the deadline; returns total units per second.
template <class Make> static double parallelRate(int threads, int ms, Make make) {
    threads = std::max(1, std::min(threads, 64));
    std::vector<double> rates(threads, 0); std::vector<std::thread> ts; std::atomic<int> ready{0}; std::atomic<bool> go{false};
    for (int t = 0; t < threads; t++) ts.emplace_back([&, t] {
        auto unit = make(t);
        unit();  // warm up caches and page in buffers before timing
        ready++; while (!go) std::this_thread::yield();
        auto t0 = Clock::now(); uint64_t n = 0; double el = 0;
        do { unit(); n++; el = since(t0); } while (el * 1000 < ms && !g_cancel);
        rates[t] = double(n) / el;
    });
    while (ready < threads) std::this_thread::yield();
    go = true; for (auto& t : ts) t.join();
    if (g_cancel) return -1;
    double s = 0; for (double r : rates) s += r; return s;
}

double cpuRate(int kernel, int threads, int ms) {
    if (kernel < 0 || kernel >= CPU_KERNEL_COUNT) return -1;
    return parallelRate(threads, ms, [&](int t) { auto st = std::make_shared<CpuState>(kernel, t); return [st, kernel] { st->unit(kernel); }; });
}
double memCopyGBs(int threads, int ms) {
    const size_t n = 32u << 20;  // per thread; larger than any phone's system cache
    double r = parallelRate(threads, ms, [&](int t) {
        auto a = std::make_shared<std::vector<uint8_t>>(n, uint8_t(t + 1)); auto b = std::make_shared<std::vector<uint8_t>>(n, 0);
        return [a, b] { memcpy(b->data(), a->data(), a->size()); g_sink += (*b)[a->size() / 2]; std::swap(*a, *b); };
    });
    return r < 0 ? r : r * double(n) / 1e9;
}
double memLatencyNs(int ms) {
    const size_t n = (64u << 20) / 64; struct alignas(64) Line { uint32_t next; };
    std::vector<Line> a(n); std::vector<uint32_t> p(n); for (size_t i = 0; i < n; i++) p[i] = uint32_t(i);
    Rng r(7); for (size_t i = n - 1; i > 0; i--) std::swap(p[i], p[r.next() % (i + 1)]);
    for (size_t i = 0; i < n; i++) a[p[i]].next = p[(i + 1) % n];
    auto t0 = Clock::now(); uint64_t c = 0; uint32_t x = 0; double el;
    do { for (int i = 0; i < 100000; i++) x = a[x].next; c += 100000; el = since(t0); } while (el * 1000 < ms && !g_cancel);
    g_sink += x; return g_cancel ? -1 : el * 1e9 / double(c);
}

static uint64_t fnv(const void* d, size_t n) {
    uint64_t h = 1469598103934665603ull; auto* p = static_cast<const uint8_t*>(d);
    for (; n >= 8; n -= 8, p += 8) { uint64_t v; memcpy(&v, p, 8); h = (h ^ v) * 1099511628211ull; h ^= h >> 29; }
    while (n--) h = (h ^ *p++) * 1099511628211ull;
    return h;
}

// CNN-like inference: 3x3 conv (3->16), 3x3 conv (16->32) on 64x64, then a dense layer to 64 classes.
template <class T, class Acc> struct TinyNet {
    static const int S = 64; std::vector<T> in, w1, w2, w3; std::vector<Acc> a1, a2; std::vector<T> f1, f2;
    explicit TinyNet(int seed) : in(S*S*3), w1(9*3*16), w2(9*16*32), w3(32*64), a1(S*S*16), a2(S*S*32), f1(S*S*16), f2(S*S*32) {
        Rng r(seed + 11); auto v = [&] { return std::is_same<T, float>::value ? T(r.unit() - .5f) : T(int(r.next() % 255) - 127); };
        for (auto* p : {&in, &w1, &w2, &w3}) for (auto& x : *p) x = v();
    }
    static T act(Acc a) { if (std::is_same<T, float>::value) return T(a > 0 ? a * Acc(1) : Acc(0)); long q = long(a) >> 9; return T(q < 0 ? 0 : q > 127 ? 127 : q); }
    static void conv(const std::vector<T>& x, int ci, const std::vector<T>& w, int co, std::vector<Acc>& acc, std::vector<T>& y) {
        std::fill(acc.begin(), acc.end(), Acc(0));
        for (int r = 1; r < S - 1; r++) for (int c = 1; c < S - 1; c++) {
            Acc* o = &acc[size_t(r*S + c) * co]; int k = 0;
            for (int dr = -1; dr <= 1; dr++) for (int dc = -1; dc <= 1; dc++) for (int i = 0; i < ci; i++, k++) {
                Acc v = Acc(x[size_t((r+dr)*S + c+dc) * ci + i]); const T* q = &w[size_t(k) * co];
                for (int j = 0; j < co; j++) o[j] += v * Acc(q[j]);
            }
        }
        for (size_t i = 0; i < y.size(); i++) y[i] = act(acc[i]);
    }
    uint64_t digest() { conv(in, 3, w1, 16, a1, f1); conv(f1, 16, w2, 32, a2, f2); return fnv(a2.data(), a2.size() * sizeof(Acc)); }
    void run() {
        conv(in, 3, w1, 16, a1, f1); conv(f1, 16, w2, 32, a2, f2);
        Acc pool[32] = {}, out[64] = {};
        for (int i = 0; i < S*S; i++) for (int c = 0; c < 32; c++) pool[c] += Acc(f2[size_t(i)*32 + c]);
        for (int c = 0; c < 32; c++) for (int k = 0; k < 64; k++) out[k] += pool[c] / Acc(S*S) * Acc(w3[c*64 + k]);
        g_sink += uint64_t(std::max_element(out, out + 64) - out); in[size_t(g_sink % in.size())] = T(1);
    }
};
double aiFloatRate(int th, int ms) { return parallelRate(th, ms, [](int t) { auto n = std::make_shared<TinyNet<float, float>>(t); return [n] { n->run(); }; }); }
double aiInt8Rate(int th, int ms) { return parallelRate(th, ms, [](int t) { auto n = std::make_shared<TinyNet<int8_t, int32_t>>(t); return [n] { n->run(); }; }); }

std::atomic<int> g_fault{0};
static uint64_t digest(int c) {
    if (c == 3) return TinyNet<int8_t, int32_t>(42).digest();
    if (c == 6) return TinyNet<float, float>(42).digest();
    static const int kernel[] = {SHA256, COMPRESS, SORT, 0, NBODY, FFT}; int k = kernel[c]; CpuState s(k, 42);
    if (k == COMPRESS) { // round trip, so both directions are checked
        size_t n = lzCompress(s.buf.data(), s.buf.size(), s.out.data()); std::vector<uint8_t> back(s.buf.size() + 256); size_t m = lzDecompress(s.out.data(), n, back.data());
        return fnv(s.out.data(), n) ^ (m == s.buf.size() && !memcmp(back.data(), s.buf.data(), m) ? 0 : 1);
    }
    for (int i = 0; i < 4; i++) s.unit(k);
    return k == SHA256 ? fnv(s.buf.data(), s.buf.size()) : k == SORT ? fnv(s.u.data(), s.u.size() * 4) : fnv(s.f.data(), s.f.size() * 4);
}
uint64_t knownDigest(int c) { return digest(c); }
static const uint64_t KNOWN[4] = {0x967b464e5525a26cull, 0xfb0c630d96c6433eull, 0x81e0d174b035aaaeull, 0x6e48100ebbfbf801ull};
void learnDigests(Digests out) {
    for (int c = 0; c < CHECKS; c++) { uint64_t a = digest(c), b = digest(c); out[c] = c < 4 ? KNOWN[c] : a == b ? a : digest(c); }
}
CheckResult verify(int threads, int ms, const Digests expected) {
    threads = std::max(1, std::min(threads, 64)); std::vector<CheckResult> res(threads); std::vector<std::thread> ts; auto t0 = Clock::now();
    for (int t = 0; t < threads; t++) ts.emplace_back([&, t] {
        cpu_set_t one; CPU_ZERO(&one); CPU_SET(t, &one); bool pinned = sched_setaffinity(0, sizeof one, &one) == 0; // so a bad core can be named
        auto& r = res[t]; std::vector<uint64_t> mem((16u << 20) / 8); uint64_t seed = uint64_t(t) << 32;
        auto note = [&](bool good) { r.checks++; int f = g_fault; if (f > 0 && g_fault.compare_exchange_strong(f, f - 1)) good = false; if (!good) { r.errors++; if (pinned) r.badCore = t; } };
        do {
            for (int c = 0; c < CHECKS && !g_cancel; c++) note(digest(c) == expected[c]);
            seed++; for (size_t i = 0; i < mem.size(); i++) mem[i] = (i + seed) * 0x9E3779B97F4A7C15ull;
            std::atomic_signal_fence(std::memory_order_seq_cst); uint64_t bad = 0; for (size_t i = 0; i < mem.size(); i++) bad |= mem[i] ^ ((i + seed) * 0x9E3779B97F4A7C15ull);
            note(bad == 0);
        } while (since(t0) * 1000 < ms && !g_cancel);
    });
    CheckResult sum; for (int t = 0; t < threads; t++) { ts[t].join(); sum.checks += res[t].checks; sum.errors += res[t].errors; if (res[t].badCore >= 0) sum.badCore = res[t].badCore; }
    return sum;
}

bool storageTest(const std::string& path, int fileMb, int ms, StorageResult& out) {
    const size_t MB = 1u << 20, BLK = 4096; void* raw = nullptr;
    if (posix_memalign(&raw, 16384, MB)) return false;
    std::unique_ptr<void, void(*)(void*)> hold(raw, free); auto* b = static_cast<uint8_t*>(raw);
    Rng r(99); for (size_t i = 0; i < MB; i += 4) { uint32_t v = r.next(); memcpy(b + i, &v, 4); }
    struct File { int fd = -1; std::string p; ~File() { if (fd >= 0) close(fd); unlink(p.c_str()); } } f; f.p = path;
    out.direct = true; f.fd = open(path.c_str(), O_CREAT | O_TRUNC | O_RDWR | O_DIRECT, 0600);
    if (f.fd >= 0 && pwrite(f.fd, b, MB, 0) != ssize_t(MB)) { close(f.fd); f.fd = -1; }
    if (f.fd < 0) { out.direct = false; f.fd = open(path.c_str(), O_CREAT | O_TRUNC | O_RDWR, 0600); }
    if (f.fd < 0) return false;
    auto t0 = Clock::now();
    for (int i = 0; i < fileMb; i++) { if (g_cancel || pwrite(f.fd, b, MB, off_t(i) * off_t(MB)) != ssize_t(MB)) return false; }
    fsync(f.fd); out.seqWriteMBs = fileMb * 1.048576 / since(t0);
    auto drop = [&] { if (!out.direct) posix_fadvise(f.fd, 0, 0, POSIX_FADV_DONTNEED); };
    drop(); t0 = Clock::now(); uint64_t n = 0; double el;
    do { if (g_cancel || pread(f.fd, b, MB, off_t(n % uint64_t(fileMb)) * off_t(MB)) != ssize_t(MB)) return false; if (++n % uint64_t(fileMb) == 0) drop(); el = since(t0); } while (el * 1000 < ms);
    out.seqReadMBs = double(n) * 1.048576 / el;
    uint64_t blocks = uint64_t(fileMb) * MB / BLK; drop(); n = 0; t0 = Clock::now();
    do { if (g_cancel || pread(f.fd, b, BLK, off_t(r.next() % blocks) * off_t(BLK)) != ssize_t(BLK)) return false; n++; el = since(t0); } while (el * 1000 < ms);
    out.randReadIops = double(n) / el; n = 0; t0 = Clock::now();
    do { if (g_cancel || pwrite(f.fd, b, BLK, off_t(r.next() % blocks) * off_t(BLK)) != ssize_t(BLK)) return false; n++; if (n % 32 == 0) fdatasync(f.fd); el = since(t0); } while (el * 1000 < ms && n < 4096);
    fdatasync(f.fd); out.randWriteIops = double(n) / since(t0);
    return true;
}
}
