// Portable workload kernels. No Android dependencies, so native-test/ can run them on a host.
#pragma once
#include <atomic>
#include <cstdint>
#include <string>

namespace lp {
extern std::atomic<bool> g_cancel;   // set by the safety monitor to stop any kernel promptly

enum CpuKernel { SHA256, COMPRESS, NBODY, FFT, SORT, CPU_KERNEL_COUNT };

// Each returns a rate, or -1 when cancelled or failed. ms = measuring time.
double cpuRate(int kernel, int threads, int ms);      // work units per second
double memCopyGBs(int threads, int ms);               // GB/s copied
double memLatencyNs(int ms);                          // ns per dependent load
double aiFloatRate(int threads, int ms);              // small CNN-like inferences per second
double aiInt8Rate(int threads, int ms);

struct StorageResult { double seqWriteMBs, seqReadMBs, randReadIops, randWriteIops; bool direct; };
// Writes at most fileMb of sequential data, plus up to 16 MB of random writes, then deletes the file.
bool storageTest(const std::string& path, int fileMb, int msPerPart, StorageResult& out);

// ---------- Error checking ----------
// Repeats deterministic work and compares a digest of the output with a known answer.
static const int CHECKS = 7;            // sha, compress, sort, int8 net have fixed answers; n-body, FFT, float net are learned at the start
using Digests = uint64_t[CHECKS];
void learnDigests(Digests out);         // best of three, taken while the phone is cool
struct CheckResult { int64_t checks = 0, errors = 0; int badCore = -1; };
CheckResult verify(int threads, int ms, const Digests expected);
extern std::atomic<int> g_fault;        // tests only: corrupts this many upcoming results

// Exposed for correctness tests.
uint64_t knownDigest(int check); // recomputes a fixed answer; used to generate KNOWN
void sha256(const uint8_t* d, size_t n, uint8_t out[32]);
size_t lzCompress(const uint8_t* in, size_t n, uint8_t* out);
size_t lzDecompress(const uint8_t* in, size_t n, uint8_t* out);
void fft(float* re, float* im, int n, bool inverse);
}
