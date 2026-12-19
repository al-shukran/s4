// nativeGenerate must return no shares when a random fill fails without a
// pending Java exception (issue #18), for example when NewGlobalRef returns
// null. A JVM cannot force that, so the JNI functions on the path are faked.

#include <jni.h>

#include <cstdio>
#include <cstring>

extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_s4_crypto_Slip39_nativeGenerate(JNIEnv*, jclass, jint, jint, jbyteArray);

namespace {

int thrown = 0;
char dummy;

template <typename T> T handle() { return reinterpret_cast<T>(&dummy); }

jboolean JNICALL exception_check(JNIEnv*) { return thrown ? JNI_TRUE : JNI_FALSE; }
jsize JNICALL array_length(JNIEnv*, jarray) { return 16; }
void JNICALL byte_region(JNIEnv*, jbyteArray, jsize, jsize len, jbyte* out) { std::memset(out, 7, len); }
jclass JNICALL find_class(JNIEnv*, const char*) { return handle<jclass>(); }
jmethodID JNICALL method_id(JNIEnv*, jclass, const char*, const char*) { return handle<jmethodID>(); }
jobject JNICALL new_object(JNIEnv*, jclass, jmethodID, va_list) { return handle<jobject>(); }
jobject JNICALL new_global_ref(JNIEnv*, jobject) { return nullptr; }
void JNICALL delete_ref(JNIEnv*, jobject) {}
jint JNICALL throw_new_fake(JNIEnv*, jclass, const char*) { ++thrown; return 0; }
jobjectArray JNICALL new_object_array(JNIEnv*, jsize, jclass, jobject) { return handle<jobjectArray>(); }
jstring JNICALL new_string(JNIEnv*, const char*) { return handle<jstring>(); }
void JNICALL set_element(JNIEnv*, jobjectArray, jsize, jobject) {}

}  // namespace

int main() {
    JNINativeInterface_ table{};
    table.ExceptionCheck = exception_check;
    table.GetArrayLength = array_length;
    table.GetByteArrayRegion = byte_region;
    table.FindClass = find_class;
    table.GetMethodID = method_id;
    table.NewObjectV = new_object;
    table.NewGlobalRef = new_global_ref;
    table.DeleteLocalRef = delete_ref;
    table.DeleteGlobalRef = delete_ref;
    table.ThrowNew = throw_new_fake;
    table.NewObjectArray = new_object_array;
    table.NewStringUTF = new_string;
    table.SetObjectArrayElement = set_element;
    JNIEnv env;
    env.functions = &table;

    jobjectArray shares = Java_com_s4_crypto_Slip39_nativeGenerate(
        &env, handle<jclass>(), 2, 3, handle<jbyteArray>());
    if (shares != nullptr || thrown != 1) {
        std::fprintf(stderr, "FAIL: shares %s, %d exception(s) after a silent random failure\n",
                     shares ? "returned" : "withheld", thrown);
        return 1;
    }
    std::printf("native random-failure test passed\n");
    return 0;
}
