// Host test: g++ -O3 -std=c++17 -pthread -I app/src/main/cpp native-test/test.cpp app/src/main/cpp/kernels.cpp -o /tmp/t && /tmp/t
#include "kernels.h"
#include <cmath>
#include <cstdio>
#include <cstring>
#include <thread>
#include <unistd.h>
#include <vector>
#include <chrono>
#include <cstdlib>
static int fails = 0;
#define CHECK(c) do { if (!(c)) { printf("FAIL line %d: %s\n", __LINE__, #c); fails++; } } while (0)
int main() {
    uint8_t d[32]; char hex[65]; lp::sha256((const uint8_t*)"abc", 3, d); for (int i = 0; i < 32; i++) sprintf(hex + 2*i, "%02x", d[i]);
    CHECK(!strcmp(hex, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"));
    std::vector<uint8_t> in(50000), c(100001), o(50000); for (size_t i = 0; i < in.size(); i++) in[i] = uint8_t(i % 5000 < 3000 ? (i * i) >> 7 : 'a' + i % 13);
    size_t n = lp::lzCompress(in.data(), in.size(), c.data()); CHECK(n < in.size()); CHECK(lp::lzDecompress(c.data(), n, o.data()) == in.size()); CHECK(in == o);
    std::vector<float> re(4096), im(4096, 0.f); for (int i = 0; i < 4096; i++) re[i] = float(cos(2 * M_PI * 5 * i / 4096)); auto keep = re;
    lp::fft(re.data(), im.data(), 4096, false); CHECK(std::fabs(re[5] - 2048) < 5); CHECK(std::fabs(re[9]) < 5);
    lp::fft(re.data(), im.data(), 4096, true); float e = 0; for (int i = 0; i < 4096; i++) e = std::max(e, std::fabs(re[i] - keep[i])); CHECK(e < 1e-2);
    const char* names[] = {"sha256", "compress", "nbody", "fft", "sort"};
    // All kernels share one thread pool, so judge the average speed-up: a single short timing is too noisy on shared computers.
    double gain = 0;
    for (int k = 0; k < lp::CPU_KERNEL_COUNT; k++) { double a = lp::cpuRate(k, 1, 300), b = lp::cpuRate(k, 4, 300); printf("%-9s 1T %9.1f  4T %9.1f\n", names[k], a, b); CHECK(a > 0 && b > 0); gain += std::log(b / a) / lp::CPU_KERNEL_COUNT; }
    printf("average 4-thread speed-up %.2fx\n", std::exp(gain)); CHECK(std::exp(gain) > 1.3);
    printf("copy %.1f GB/s  latency %.0f ns  ai f32 %.0f  i8 %.0f\n", lp::memCopyGBs(4, 300), lp::memLatencyNs(300), lp::aiFloatRate(4, 300), lp::aiInt8Rate(4, 300));
    lp::StorageResult r{}; CHECK(lp::storageTest("lp-test.bin", 16, 200, r)); printf("storage w %.0f r %.0f MB/s  rr %.0f rw %.0f IOPS direct=%d\n", r.seqWriteMBs, r.seqReadMBs, r.randReadIops, r.randWriteIops, r.direct);
    CHECK(r.seqWriteMBs > 0 && r.randWriteIops > 0); CHECK(access("lp-test.bin", F_OK) != 0);
    lp::Digests dg; lp::learnDigests(dg); if (getenv("PRINT_KNOWN")) for (int i = 0; i < 4; i++) printf("known 0x%016llxull\n", (unsigned long long)lp::knownDigest(i));
    auto v = lp::verify(4, 500, dg); printf("verify: %lld checks, %lld errors\n", (long long)v.checks, (long long)v.errors); CHECK(v.checks >= 32); CHECK(v.errors == 0);
    lp::g_fault = 3; v = lp::verify(4, 200, dg); CHECK(v.errors == 3); CHECK(v.badCore >= 0 && v.badCore < 4);
    // The safety cut-off must stop a long kernel quickly.
    auto t0 = std::chrono::steady_clock::now(); std::thread k([] { std::this_thread::sleep_for(std::chrono::milliseconds(200)); lp::g_cancel = true; });
    CHECK(lp::cpuRate(0, 4, 20000) == -1); k.join(); CHECK(std::chrono::steady_clock::now() - t0 < std::chrono::seconds(1));
    puts(fails ? "FAILED" : "ALL PASS"); return fails;
}
