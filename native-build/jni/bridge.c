/* Thin JNI ownership boundary for pinned TinyASR C ABI 10 (Apache-2.0). */
#define _POSIX_C_SOURCE 200809L
#include <jni.h>
#ifdef _WIN32
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
/* Exclusive SRW locks have the nonrecursive semantics used by this bridge.
 * No global thread library or additional DLL dependency. */
typedef SRWLOCK pthread_mutex_t;
#define PTHREAD_MUTEX_INITIALIZER SRWLOCK_INIT
static int pthread_mutex_init(pthread_mutex_t *m, void *unused) { (void)unused; InitializeSRWLock(m); return 0; }
static void pthread_mutex_lock(pthread_mutex_t *m) { AcquireSRWLockExclusive(m); }
static void pthread_mutex_unlock(pthread_mutex_t *m) { ReleaseSRWLockExclusive(m); }
static void pthread_mutex_destroy(pthread_mutex_t *m) { (void)m; }
#else
#include <pthread.h>
#endif
#include <stdbool.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <math.h>
#include <time.h>
#include <limits.h>
#include "tinyasr.h"
#include "tinylid.h"

/* Internal, provisional resource ceilings, not public API or ASR policy. */
enum { MODEL = 1, FILE_MODE = 2, LIVE_MODE = 3, LID = 4 };
enum { MAX_HANDLES = 4096, MAX_PUSH = 16000, MAX_LID_FRAMES = 480000,
       MAX_MODEL_PATH = 4096, MAX_CODE = 128, MAX_CANDIDATES = 4096,
       MAX_MODEL_BYTES = 32 * 1024 * 1024, MAX_PACKET_BYTES = 4 * 1024 * 1024,
       MAX_BEAM = 64, MAX_CONTEXT = 4096 };

typedef struct Entry {
    jlong id;
    int kind;
    void *ptr;
    struct Entry *parent;
    struct Entry *next;
    size_t active, children;
    pthread_mutex_t operation;
    bool finished, waiting, drained;
} Entry;

/* Registry admission is short; independent objects do native work without
 * a global inference lock. No JNI integer is ever interpreted as a pointer.
 * Entries cannot disappear while active, and a model outlives every child
 * including the child's destructor. IDs never reused; stale tokens fail. */
static pthread_mutex_t registry = PTHREAD_MUTEX_INITIALIZER;
static Entry *entries;
static size_t entry_count;
static uint64_t next_id = 1;

static void throw_ascii(JNIEnv *env, const char *type, const char *ascii) {
    if ((*env)->ExceptionCheck(env)) return;
    jclass cls = (*env)->FindClass(env, type);
    if (cls != NULL) { (*env)->ThrowNew(env, cls, ascii); (*env)->DeleteLocalRef(env, cls); }
}
static void invalid(JNIEnv *env, const char *message) { throw_ascii(env, "java/lang/IllegalArgumentException", message); }
static void state(JNIEnv *env, const char *message) { throw_ascii(env, "java/lang/IllegalStateException", message); }
static void backend(JNIEnv *env, const char *message) { throw_ascii(env, "java/io/IOException", message); }
static void protocol(JNIEnv *env, const char *message) { throw_ascii(env, "top/aporia/tinyasr/internal/jni/NativeProtocolException", message); }
static void limit(JNIEnv *env, const char *message) { throw_ascii(env, "top/aporia/tinyasr/internal/jni/NativeLimitException", message); }
static void resource(JNIEnv *env) { throw_ascii(env, "java/lang/OutOfMemoryError", "native bridge allocation failed"); }

static Entry *find(jlong id) { /* registry held */
    for (Entry *e = entries; e != NULL; e = e->next) if (e->id == id) return e;
    return NULL;
}
static Entry *acquire(JNIEnv *env, jlong id, int kind) {
    pthread_mutex_lock(&registry);
    Entry *e = find(id);
    if (id <= 0 || e == NULL || e->kind != kind || e->active == SIZE_MAX) {
        pthread_mutex_unlock(&registry);
        invalid(env, "invalid, stale or wrong-kind native handle");
        return NULL;
    }
    ++e->active;
    pthread_mutex_unlock(&registry);
    pthread_mutex_lock(&e->operation);
    return e;
}
static void release_entry(Entry *e) {
    pthread_mutex_unlock(&e->operation);
    pthread_mutex_lock(&registry);
    --e->active;
    pthread_mutex_unlock(&registry);
}
static void native_free(int kind, void *ptr) {
    switch (kind) {
        case MODEL: tinyasr_free(ptr); break;
        case FILE_MODE: tinyasr_file_free(ptr); break;
        case LIVE_MODE: tinyasr_session_free(ptr); break;
        case LID: tinylid_free(ptr); break;
    }
}
static jlong register_entry(JNIEnv *env, int kind, void *ptr, Entry *parent) {
    Entry *e = calloc(1, sizeof(*e));
    if (e == NULL) { resource(env); return 0; }
    if (pthread_mutex_init(&e->operation, NULL) != 0) { free(e); resource(env); return 0; }
    e->kind = kind; e->ptr = ptr; e->parent = parent; e->waiting = true;
    pthread_mutex_lock(&registry);
    if (entry_count >= MAX_HANDLES || next_id > INT64_MAX) {
        pthread_mutex_unlock(&registry);
        pthread_mutex_destroy(&e->operation); free(e);
        state(env, "native handle limit reached"); return 0;
    }
    e->id = (jlong)next_id++;
    if (parent != NULL) ++parent->children; /* parent is actively acquired */
    e->next = entries; entries = e; ++entry_count;
    jlong id = e->id;
    pthread_mutex_unlock(&registry);
    return id;
}

/* Only ASCII diagnostic literals go through ThrowNew (JNI modified UTF8).
 * Native model error strings can contain private paths; expose operation
 * category rather than raw errors. Actual data uses standard UTF8 bytes. */
static bool valid_utf8(const unsigned char *s, size_t n) {
    for (size_t i = 0; i < n;) {
        unsigned char b = s[i++];
        if (b < 0x80) continue;
        unsigned count; uint32_t cp, min;
        if (b >= 0xC2 && b <= 0xDF) { count = 1; cp = b & 0x1F; min = 0x80; }
        else if (b >= 0xE0 && b <= 0xEF) { count = 2; cp = b & 0x0F; min = 0x800; }
        else if (b >= 0xF0 && b <= 0xF4) { count = 3; cp = b & 0x07; min = 0x10000; }
        else return false;
        if (count > n - i) return false;
        while (count--) { b = s[i++]; if ((b & 0xC0) != 0x80) return false; cp = (cp << 6) | (b & 0x3F); }
        if (cp < min || cp > 0x10FFFF || (cp >= 0xD800 && cp <= 0xDFFF)) return false;
    }
    return true;
}
static unsigned char *bytes(JNIEnv *env, jbyteArray array, size_t limit, bool allow_empty, size_t *len) {
    if (array == NULL) { invalid(env, "missing byte input"); return NULL; }
    jsize n = (*env)->GetArrayLength(env, array);
    if ((!allow_empty && n == 0) || (size_t)n > limit) { invalid(env, "invalid byte input length"); return NULL; }
    unsigned char *out = malloc((size_t)n + 1);
    if (out == NULL) { resource(env); return NULL; }
    if (n != 0) (*env)->GetByteArrayRegion(env, array, 0, n, (jbyte *)out);
    if ((*env)->ExceptionCheck(env)) { free(out); return NULL; }
    out[n] = 0; *len = (size_t)n; return out;
}
static char *text(JNIEnv *env, jbyteArray array, size_t limit, bool allow_empty) {
    size_t n = 0;
    unsigned char *s = bytes(env, array, limit, allow_empty, &n);
    if (s == NULL) return NULL;
    if (memchr(s, 0, n) != NULL || !valid_utf8(s, n)) {
        free(s); invalid(env, "invalid standard UTF-8 or embedded NUL"); return NULL;
    }
    return (char *)s;
}
static bool code_char(unsigned char c) {
    return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') ||
           (c >= '0' && c <= '9') || c == '-' || c == '_';
}
static bool valid_codes(const char *s, bool list) {
    if (*s == 0) return list; /* upstream empty list = unrestricted */
    size_t part = 0;
    for (; *s; ++s) {
        if (*s == ',' && list && part != 0) part = 0;
        else if (code_char((unsigned char)*s) && part < MAX_CODE) ++part;
        else return false;
    }
    return part > 0;
}
static jbyteArray owned_text(JNIEnv *env, const char *s, size_t cap) {
    if (s == NULL) return NULL;
    size_t n = strnlen(s, cap + 1);
    if (n > cap) { limit(env, "native text exceeds bridge byte limit"); return NULL; }
    if (!valid_utf8((const unsigned char *)s, n)) { protocol(env, "native returned invalid UTF-8"); return NULL; }
    jbyteArray a = (*env)->NewByteArray(env, (jsize)n);
    if (a != NULL && n != 0) (*env)->SetByteArrayRegion(env, a, 0, (jsize)n, (const jbyte *)s);
    return a; /* JVM owns copy before pointer-invalidating next C call */
}
static float *pcm_copy(JNIEnv *env, jfloatArray a, jint offset, jint count, int limit) {
    if (a == NULL || offset < 0 || count <= 0 || count > limit) {
        invalid(env, "invalid PCM range/count"); return NULL;
    }
    jsize size = (*env)->GetArrayLength(env, a);
    if (count > size || offset > size - count) { invalid(env, "PCM range out of bounds"); return NULL; }
    float *out = malloc((size_t)count * sizeof(float));
    if (out == NULL) { resource(env); return NULL; }
    (*env)->GetFloatArrayRegion(env, a, offset, count, out);
    if ((*env)->ExceptionCheck(env)) { free(out); return NULL; }
    for (jint i = 0; i < count; ++i) {
        if (!isfinite(out[i]) || out[i] < -1.0f || out[i] > 1.0f) {
            free(out); invalid(env, "PCM must be finite and within [-1,1]"); return NULL;
        }
    }
    return out;
}

#define JNI_METHOD(name) Java_top_aporia_tinyasr_internal_jni_JniBindings_##name
JNIEXPORT jint JNICALL JNI_METHOD(version)(JNIEnv *env, jobject self) {
    (void)env; (void)self; return (jint)tinyasr_version();
}
JNIEXPORT jlong JNICALL JNI_METHOD(openModel)(JNIEnv *env, jobject self, jbyteArray asr, jbyteArray vad, jbyteArray para) {
    (void)self;
    char *a = text(env, asr, MAX_MODEL_PATH, false); if (a == NULL) return 0;
    char *v = text(env, vad, MAX_MODEL_PATH, false); if (v == NULL) { free(a); return 0; }
    char *p = para != NULL ? text(env, para, MAX_MODEL_PATH, false) : NULL;
    if (para != NULL && p == NULL) { free(a); free(v); return 0; }
    char err[512] = {0};
    tinyasr_models *model = tinyasr_load_file(a, v, err, sizeof(err));
    free(a); free(v);
    if (model == NULL) { free(p); backend(env, "native model load failed"); return 0; }
    if (p != NULL && tinyasr_set_para_file(model, p, err, sizeof(err)) != 1) {
        free(p); tinyasr_free(model); backend(env, "native paragraph model load failed"); return 0;
    }
    free(p);
    jlong id = register_entry(env, MODEL, model, NULL);
    if (id == 0) tinyasr_free(model);
    return id;
}
JNIEXPORT jint JNICALL JNI_METHOD(modelLangCount)(JNIEnv *env, jobject self, jlong id) {
    (void)self; Entry *e = acquire(env, id, MODEL); if (e == NULL) return 0;
    uint32_t n = tinyasr_lang_count(e->ptr);
    release_entry(e);
    if (n == 0 || n > MAX_HANDLES) { backend(env, "invalid native language count"); return 0; }
    return (jint)n;
}
JNIEXPORT jbyteArray JNICALL JNI_METHOD(modelLang)(JNIEnv *env, jobject self, jlong id, jint index) {
    (void)self; Entry *e = acquire(env, id, MODEL); if (e == NULL) return NULL;
    jbyteArray result = NULL;
    if (index < 0 || (uint32_t)index >= tinyasr_lang_count(e->ptr)) invalid(env, "invalid model language index");
    else { const char *s = tinyasr_lang(e->ptr, (uint32_t)index); if (s == NULL) backend(env, "missing native language code"); else result = owned_text(env, s, MAX_CODE); }
    release_entry(e); return result;
}
JNIEXPORT jint JNICALL JNI_METHOD(modelChunkMs)(JNIEnv *env, jobject self, jlong id) {
    (void)self; Entry *e = acquire(env, id, MODEL); if (e == NULL) return 0;
    uint32_t ms = tinyasr_chunk_ms(e->ptr); release_entry(e);
    if (ms == 0 || ms > INT_MAX / 16) { backend(env, "invalid native chunk hint"); return 0; }
    return (jint)ms;
}
JNIEXPORT jlong JNICALL JNI_METHOD(openLid)(JNIEnv *env, jobject self, jbyteArray model, jbyteArray vad) {
    (void)self; size_t mlen = 0, vlen = 0;
    unsigned char *m = bytes(env, model, MAX_MODEL_BYTES, false, &mlen); if (m == NULL) return 0;
    unsigned char *v = bytes(env, vad, MAX_MODEL_BYTES, false, &vlen); if (v == NULL) { free(m); return 0; }
    TinylidModel *lid = tinylid_load(m, mlen); free(m);
    if (lid == NULL) { free(v); backend(env, "native LID model load failed"); return 0; }
    int rc = tinylid_set_vad(lid, v, vlen); free(v);
    if (rc != 0) { tinylid_free(lid); backend(env, "native LID VAD load failed"); return 0; }
    jlong id = register_entry(env, LID, lid, NULL); if (id == 0) tinylid_free(lid); return id;
}
static double monotonic(void) {
#ifdef _WIN32
    LARGE_INTEGER count, frequency;
    if (!QueryPerformanceFrequency(&frequency) || frequency.QuadPart <= 0 ||
        !QueryPerformanceCounter(&count)) return 0.0;
    return (double)count.QuadPart / (double)frequency.QuadPart;
#else
    struct timespec t;
    if (clock_gettime(CLOCK_MONOTONIC, &t) != 0) return 0.0;
    return (double)t.tv_sec + 1e-9 * (double)t.tv_nsec;
#endif
}
JNIEXPORT jlong JNICALL JNI_METHOD(createSessionWithContext)(JNIEnv *env, jobject self, jlong model, jint mode, jbyteArray lang, jint beam,
        jbyteArray title, jbyteArray description, jbyteArray caption, jfloat score) {
    (void)self;
    if ((mode != FILE_MODE && mode != LIVE_MODE) || beam < 0 || beam > MAX_BEAM || !isfinite(score)) {
        invalid(env, "invalid recognition mode/beam/context score"); return 0;
    }
    char *code = text(env, lang, MAX_CODE, false); if (code == NULL) return 0;
    char *fields[3] = {NULL, NULL, NULL};
    jbyteArray inputs[3] = {title, description, caption};
    jlong id = 0;
    Entry *m = NULL;
    if (!valid_codes(code, false)) { invalid(env, "expected one exact language code"); goto cleanup; }
    for (size_t i = 0; i < 3; ++i) {
        if (inputs[i] != NULL) {
            fields[i] = text(env, inputs[i], MAX_CONTEXT, true);
            if (fields[i] == NULL) goto cleanup;
        }
    }
    m = acquire(env, model, MODEL); if (m == NULL) goto cleanup;
    bool available = false;
    for (uint32_t i = 0, n = tinyasr_lang_count(m->ptr); i < n; ++i) {
        const char *candidate = tinyasr_lang(m->ptr, i);
        if (candidate != NULL && strcmp(candidate, code) == 0) { available = true; break; }
    }
    if (!available) { invalid(env, "language not available in model"); goto cleanup; }
    char err[512] = {0};
    void *child = mode == FILE_MODE ? (void *)tinyasr_file_new(m->ptr, code, (uint32_t)beam, err, sizeof(err)) :
        (void *)tinyasr_session_new(m->ptr, code, monotonic, (uint32_t)beam, 0, err, sizeof(err));
    if (child == NULL) backend(env, "native recognition create failed");
    else {
        if (mode == FILE_MODE) tinyasr_file_set_context(child, fields[0], fields[1], fields[2], score);
        else tinyasr_session_set_context(child, fields[0], fields[1], fields[2], score);
        id = register_entry(env, mode, child, m);
        if (id == 0) native_free(mode, child);
    }
cleanup:
    if (m != NULL) release_entry(m);
    free(code);
    for (size_t i = 0; i < 3; ++i) free(fields[i]);
    return id;
}
JNIEXPORT jbyteArray JNICALL JNI_METHOD(push)(JNIEnv *env, jobject self, jlong id, jint mode, jfloatArray pcm, jint offset, jint count) {
    (void)self;
    if (mode != FILE_MODE && mode != LIVE_MODE) { invalid(env, "invalid recognition mode"); return NULL; }
    float *data = pcm_copy(env, pcm, offset, count, MAX_PUSH); if (data == NULL) return NULL;
    Entry *e = acquire(env, id, mode); if (e == NULL) { free(data); return NULL; }
    jbyteArray result = NULL;
    if (e->finished || !e->waiting) state(env, "recognition finished or previous file push not drained");
    else if (mode == FILE_MODE) { tinyasr_file_push(e->ptr, data, (size_t)count); e->waiting = false; }
    else { const char *s = tinyasr_session_push(e->ptr, data, (size_t)count); if (s == NULL) backend(env, "native live push returned NULL"); else result = owned_text(env, s, MAX_PACKET_BYTES); }
    free(data); release_entry(e); return result;
}
JNIEXPORT jbyteArray JNICALL JNI_METHOD(fileNext)(JNIEnv *env, jobject self, jlong id) {
    (void)self; Entry *e = acquire(env, id, FILE_MODE); if (e == NULL) return NULL;
    jbyteArray result = NULL;
    if (!e->drained) {
        const char *s = tinyasr_file_next(e->ptr);
        if (s == NULL) { if (e->finished) e->drained = true; else e->waiting = true; }
        else result = owned_text(env, s, MAX_PACKET_BYTES);
    }
    release_entry(e); return result;
}
JNIEXPORT jbyteArray JNICALL JNI_METHOD(finish)(JNIEnv *env, jobject self, jlong id, jint mode) {
    (void)self; if (mode != FILE_MODE && mode != LIVE_MODE) { invalid(env, "invalid recognition mode"); return NULL; }
    Entry *e = acquire(env, id, mode); if (e == NULL) return NULL;
    jbyteArray result = NULL;
    if (e->finished || !e->waiting) state(env, "duplicate finish or previous file push not drained");
    else {
        e->finished = true;
        if (mode == FILE_MODE) tinyasr_file_finish(e->ptr);
        else { const char *s = tinyasr_session_finish(e->ptr); if (s == NULL) backend(env, "native live finish returned NULL"); else result = owned_text(env, s, MAX_PACKET_BYTES); }
    }
    release_entry(e); return result;
}
JNIEXPORT jbyteArray JNICALL JNI_METHOD(detect)(JNIEnv *env, jobject self, jlong id, jfloatArray pcm, jint offset, jint count, jbyteArray candidates, jfloatArray probability) {
    (void)self;
    if (probability == NULL || (*env)->GetArrayLength(env, probability) != 1) { invalid(env, "expected one LID probability output"); return NULL; }
    char *codes = text(env, candidates, MAX_CANDIDATES, true); if (codes == NULL) return NULL;
    if (!valid_codes(codes, true)) { free(codes); invalid(env, "invalid ordered candidate codes"); return NULL; }
    float *data = pcm_copy(env, pcm, offset, count, MAX_LID_FRAMES); if (data == NULL) { free(codes); return NULL; }
    Entry *e = acquire(env, id, LID); if (e == NULL) { free(codes); free(data); return NULL; }
    char code[MAX_CODE + 1] = {0}; float p = 0.0f;
    int rc = tinylid_detect(e->ptr, data, (size_t)count, codes, code, sizeof(code), &p);
    free(data); free(codes);
    jbyteArray result = NULL;
    if (rc == 1) {
        if (!isfinite(p) || p < 0 || p > 1 || code[0] == 0) protocol(env, "invalid native LID result");
        else { result = owned_text(env, code, MAX_CODE); if (result != NULL) (*env)->SetFloatArrayRegion(env, probability, 0, 1, &p); }
    } else if (rc != 0 || code[0] != 0) backend(env, "native LID failed");
    else { float none = NAN; (*env)->SetFloatArrayRegion(env, probability, 0, 1, &none); }
    release_entry(e); return result; /* rc=0 alone returns NULL without exception */
}
JNIEXPORT void JNICALL JNI_METHOD(closeHandle)(JNIEnv *env, jobject self, jlong id, jint kind) {
    (void)self;
    pthread_mutex_lock(&registry);
    Entry **link = &entries;
    while (*link != NULL && (*link)->id != id) link = &(*link)->next;
    Entry *e = *link;
    if (id <= 0 || e == NULL || e->kind != kind) {
        pthread_mutex_unlock(&registry); invalid(env, "invalid, stale or wrong-kind native handle"); return;
    }
    if (e->active != 0 || e->children != 0) {
        pthread_mutex_unlock(&registry); state(env, "native handle busy or model has active children"); return;
    }
    *link = e->next; --entry_count;
    pthread_mutex_unlock(&registry);
    native_free(e->kind, e->ptr);
    if (e->parent != NULL) {
        pthread_mutex_lock(&registry); --e->parent->children; pthread_mutex_unlock(&registry);
    }
    pthread_mutex_destroy(&e->operation); free(e);
}

#ifdef TINYASR_JNI_TEST_HOOKS
/* Built ONLY into the isolated test bridge, never the production link. */
JNIEXPORT jbyteArray JNICALL Java_top_aporia_tinyasr_internal_jni_JniTestBindings_ownedFixture(JNIEnv *env, jobject self, jint variant) {
    (void)self;
    if (variant == 0) return owned_text(env, NULL, MAX_PACKET_BYTES);
    if (variant == 1) return owned_text(env, "[]", MAX_PACKET_BYTES);
    if (variant == 3) return owned_text(env, "\xc0\x80", MAX_PACKET_BYTES);
    if (variant == 4) return owned_text(env, "abcd", 3);
    char payload[] = "[{\"text\":\"\xe7\xb2\xa4\xe8\xaa\x9e\xf0\x9f\x99\x82\",\"start\":0,\"end\":1}]";
    jbyteArray result = owned_text(env, payload, MAX_PACKET_BYTES);
    memset(payload, 0, sizeof(payload)); /* prove owning copy */
    return result;
}
JNIEXPORT jint JNICALL Java_top_aporia_tinyasr_internal_jni_JniTestBindings_handleCount(JNIEnv *env, jobject self) {
    (void)env; (void)self;
    pthread_mutex_lock(&registry); jint n = (jint)entry_count; pthread_mutex_unlock(&registry); return n;
}
JNIEXPORT void JNICALL Java_top_aporia_tinyasr_internal_jni_JniTestBindings_holdHandle(JNIEnv *env, jobject self, jlong id, jint kind, jobject entered, jobject proceed) {
    (void)self;
    if (entered == NULL || proceed == NULL) { invalid(env, "missing test barrier"); return; }
    Entry *e = acquire(env, id, kind); if (e == NULL) return;
    jclass cls = (*env)->GetObjectClass(env, entered);
    if (cls != NULL) {
        jmethodID count_down = (*env)->GetMethodID(env, cls, "countDown", "()V");
        jmethodID await = (*env)->GetMethodID(env, cls, "await", "()V");
        if (count_down != NULL && await != NULL && !(*env)->ExceptionCheck(env)) {
            (*env)->CallVoidMethod(env, entered, count_down);
            if (!(*env)->ExceptionCheck(env)) (*env)->CallVoidMethod(env, proceed, await);
        }
        (*env)->DeleteLocalRef(env, cls);
    }
    release_entry(e);
}
#endif
