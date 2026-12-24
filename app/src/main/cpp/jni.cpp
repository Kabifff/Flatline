#include <jni.h>
#include "kernels.h"
#define F(name) Java_app_flatline_Native_##name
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
}
