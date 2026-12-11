#include <jni.h>
#include <stdint.h>
#include <stddef.h>
#include <stdlib.h>

/* Rust FFI v1: caller-owned disjoint buffers, valid for the duration of call. */
extern int32_t motionfg_rgb_trajectory_v1(const uint8_t *, size_t, uint8_t *, size_t);
static uint32_t be32(const uint8_t *p) {
    return ((uint32_t)p[0]<<24)|((uint32_t)p[1]<<16)|((uint32_t)p[2]<<8)|p[3];
}
JNIEXPORT jint JNICALL Java_dev_lsiwo_motionfg_EngineNativeMotionReference_abiVersion(JNIEnv *env,jclass cls) {
    (void)env; (void)cls; return 1;
}
JNIEXPORT jbyteArray JNICALL Java_dev_lsiwo_motionfg_EngineNativeMotionReference_solveTrajectory(JNIEnv *env,jclass cls,jbyteArray input) {
    (void)cls;
    if (!input) return NULL;
    jsize len=(*env)->GetArrayLength(env,input);
    if (len<22 || len>10+12*4096) return NULL;
    uint8_t header[10];
    (*env)->GetByteArrayRegion(env,input,0,10,(jbyte *)header);
    if ((*env)->ExceptionCheck(env)) return NULL;
    uint32_t w=be32(header),h=be32(header+4);
    uint64_t n=(uint64_t)w*h;
    uint32_t max=((uint32_t)header[8]<<8)|header[9];
    if (!w || !h || n>4096 || (max!=255 && max!=1023) || (uint64_t)len!=10+12*n) return NULL;
    size_t bytes=(size_t)n*48;
    uint8_t *src=malloc((size_t)len),*dst=malloc(bytes);
    jbyteArray result=NULL;
    if (!src || !dst) goto cleanup;
    (*env)->GetByteArrayRegion(env,input,0,len,(jbyte *)src);
    if ((*env)->ExceptionCheck(env)) goto cleanup;
    if (motionfg_rgb_trajectory_v1(src,(size_t)len,dst,bytes)!=0) goto cleanup;
    result=(*env)->NewByteArray(env,(jsize)bytes);
    if (!result) goto cleanup;
    (*env)->SetByteArrayRegion(env,result,0,(jsize)bytes,(jbyte *)dst);
    if ((*env)->ExceptionCheck(env)) result=NULL;
cleanup:
    free(src); free(dst); return result;
}
