#include <jni.h>
#include <mutex>
#include "kernels.h"
#include "vkbench.h"
#define F(name) Java_app_flatline_Native_##name
static lp::Digests g_known;
static std::mutex g_vkLock; static std::unique_ptr<lp::VkBench> g_vk;
static lp::VkBench& vk() { if (!g_vk || !g_vk->error().empty()) g_vk = std::make_unique<lp::VkBench>(); return *g_vk; } // recreated after a lost device
static jdoubleArray doubles(JNIEnv* e, const std::vector<double>& v) { jdoubleArray a = e->NewDoubleArray(jsize(v.size())); e->SetDoubleArrayRegion(a, 0, jsize(v.size()), v.data()); return a; }
extern "C" {
JNIEXPORT void JNICALL F(cancel)(JNIEnv*, jobject, jboolean c) { lp::g_cancel = c; }
JNIEXPORT jdouble JNICALL F(cpu)(JNIEnv*, jobject, jint k, jint t, jint ms) { return lp::cpuRate(k, t, ms); }
JNIEXPORT jdouble JNICALL F(memCopy)(JNIEnv*, jobject, jint t, jint ms) { return lp::memCopyGBs(t, ms); }
JNIEXPORT jdouble JNICALL F(memLatency)(JNIEnv*, jobject, jint ms) { return lp::memLatencyNs(ms); }
JNIEXPORT jdouble JNICALL F(aiFloat)(JNIEnv*, jobject, jint t, jint ms) { return lp::aiFloatRate(t, ms); }
JNIEXPORT jdouble JNICALL F(aiInt8)(JNIEnv*, jobject, jint t, jint ms) { return lp::aiInt8Rate(t, ms); }
JNIEXPORT jdoubleArray JNICALL F(storage)(JNIEnv* e, jobject, jstring p, jint mb, jint ms) {
    const char* c = e->GetStringUTFChars(p, nullptr); std::string path(c); e->ReleaseStringUTFChars(p, c);
    lp::StorageResult r{}; if (!lp::storageTest(path, mb, ms, r)) return nullptr;
    jdouble v[4] = {r.seqWriteMBs, r.seqReadMBs, r.randReadIops, r.randWriteIops};
    jdoubleArray a = e->NewDoubleArray(4); e->SetDoubleArrayRegion(a, 0, 4, v); return a;
}
JNIEXPORT void JNICALL F(learn)(JNIEnv*, jobject) { lp::learnDigests(g_known); }
JNIEXPORT jlongArray JNICALL F(verify)(JNIEnv* e, jobject, jint threads, jint ms) {
    auto r = lp::verify(threads, ms, g_known); jlong v[3] = {r.checks, r.errors, r.badCore}; jlongArray a = e->NewLongArray(3); e->SetLongArrayRegion(a, 0, 3, v); return a;
}
JNIEXPORT jstring JNICALL F(vkInfo)(JNIEnv* e, jobject) { std::lock_guard<std::mutex> l(g_vkLock); auto& v = vk(); return e->NewStringUTF((v.error().empty() ? v.device() + (v.hasRayTracing() ? " \xc2\xb7 ray tracing" : "") : "!" + v.error()).c_str()); }
JNIEXPORT jdoubleArray JNICALL F(vkFrames)(JNIEnv* e, jobject, jboolean rays, jint h, jint ms) {
    std::lock_guard<std::mutex> l(g_vkLock); auto& v = vk(); int w = (h * 16 / 9 + 1) & ~1; return doubles(e, rays ? v.rayScene(w, h, ms) : v.scene(w, h, ms));
}
/** checked, wrong; null when the GPU could not run the check. */
JNIEXPORT jlongArray JNICALL F(vkCheck)(JNIEnv* e, jobject, jint seed) {
    std::lock_guard<std::mutex> l(g_vkLock); int64_t n = 0, bad = vk().check(uint32_t(seed), n); if (bad < 0) return nullptr;
    jlong v[2] = {n, bad}; jlongArray a = e->NewLongArray(2); e->SetLongArrayRegion(a, 0, 2, v); return a;
}
JNIEXPORT void JNICALL F(vkClose)(JNIEnv*, jobject) { std::lock_guard<std::mutex> l(g_vkLock); g_vk.reset(); }
}
