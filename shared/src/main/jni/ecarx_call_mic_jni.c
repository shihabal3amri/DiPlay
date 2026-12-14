// The car's CarPlay call microphone on ECARX head units (Geely Monjaro KX11), for EcarxCallMicrophone.
//
// Factory CarPlay (libCarPlayPlatformMedia.so) records every call and Siri stream through AAudio on device 1,
// the head unit's cabin microphone input, with ECARX's own input preset for the call rate. That runs the car's
// call processing (echo cancellation and noise suppression across the cabin microphones).
// Java's AudioRecord rejects those presets, so this opens the stream natively. AAudio is looked up at run
// time: this library builds for API 24, which has no AAudio, and loads on any head unit.
#include <dlfcn.h>
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <time.h>

typedef int32_t aaudio_result_t;
typedef struct AAudioStreamBuilderStruct AAudioStreamBuilder;
typedef struct AAudioStreamStruct AAudioStream;

#define AAUDIO_OK 0
#define AAUDIO_DIRECTION_INPUT 1
#define AAUDIO_SHARING_MODE_SHARED 1
#define AAUDIO_FORMAT_PCM_I16 1
#define AAUDIO_ERROR_DISCONNECTED (-899)

static struct {
    int loaded;
    aaudio_result_t (*createBuilder)(AAudioStreamBuilder **);
    void (*setDeviceId)(AAudioStreamBuilder *, int32_t);
    void (*setDirection)(AAudioStreamBuilder *, int32_t);
    void (*setSharingMode)(AAudioStreamBuilder *, int32_t);
    void (*setSampleRate)(AAudioStreamBuilder *, int32_t);
    void (*setChannelCount)(AAudioStreamBuilder *, int32_t);
    void (*setFormat)(AAudioStreamBuilder *, int32_t);
    void (*setInputPreset)(AAudioStreamBuilder *, int32_t);
    aaudio_result_t (*openStream)(AAudioStreamBuilder *, AAudioStream **);
    aaudio_result_t (*deleteBuilder)(AAudioStreamBuilder *);
    aaudio_result_t (*requestStart)(AAudioStream *);
    aaudio_result_t (*requestStop)(AAudioStream *);
    aaudio_result_t (*close)(AAudioStream *);
    int32_t (*read)(AAudioStream *, void *, int32_t, int64_t);
    aaudio_result_t (*getTimestamp)(AAudioStream *, clockid_t, int64_t *, int64_t *);
    int32_t (*getInputPreset)(AAudioStream *);
    int32_t (*getSampleRate)(AAudioStream *);
    int32_t (*getChannelCount)(AAudioStream *);
} api;

static int load(void) {
    if (api.loaded) return api.loaded > 0;
    void *lib = dlopen("libaaudio.so", RTLD_NOW);
    api.loaded = -1;
    if (lib == NULL) return 0;
#define SYM(field, name) if ((*(void **) &api.field = dlsym(lib, name)) == NULL) return 0
    SYM(createBuilder, "AAudio_createStreamBuilder");
    SYM(setDeviceId, "AAudioStreamBuilder_setDeviceId");
    SYM(setDirection, "AAudioStreamBuilder_setDirection");
    SYM(setSharingMode, "AAudioStreamBuilder_setSharingMode");
    SYM(setSampleRate, "AAudioStreamBuilder_setSampleRate");
    SYM(setChannelCount, "AAudioStreamBuilder_setChannelCount");
    SYM(setFormat, "AAudioStreamBuilder_setFormat");
    SYM(setInputPreset, "AAudioStreamBuilder_setInputPreset");
    SYM(openStream, "AAudioStreamBuilder_openStream");
    SYM(deleteBuilder, "AAudioStreamBuilder_delete");
    SYM(requestStart, "AAudioStream_requestStart");
    SYM(requestStop, "AAudioStream_requestStop");
    SYM(close, "AAudioStream_close");
    SYM(read, "AAudioStream_read");
    SYM(getTimestamp, "AAudioStream_getTimestamp");
    SYM(getInputPreset, "AAudioStream_getInputPreset");
    SYM(getSampleRate, "AAudioStream_getSampleRate");
    SYM(getChannelCount, "AAudioStream_getChannelCount");
#undef SYM
    api.loaded = 1;
    return 1;
}

typedef struct {
    AAudioStream *stream;
    int channels;
    int gainQ8; // linear gain in 1/256 steps
    int16_t *scratch;
    int scratchFrames;
} Mic;

// Opens a stream on [deviceId] (0: the platform's choice); returns a handle, or 0. [result] gets the AAudio result or -1 when AAudio is missing.
JNIEXPORT jlong JNICALL
Java_com_shilapi_xcertplay_media_EcarxCallMicrophone_nativeOpen(
        JNIEnv *env, jclass clazz, jint deviceId, jint preset, jint rate, jint channels, jint gainQ8,
        jintArray result) {
    (void) clazz;
    jint code = -1;
    Mic *mic = NULL;
    if (load()) {
        AAudioStreamBuilder *builder = NULL;
        code = api.createBuilder(&builder);
        if (code == AAUDIO_OK) {
            if (deviceId > 0) api.setDeviceId(builder, deviceId);
            api.setDirection(builder, AAUDIO_DIRECTION_INPUT);
            api.setSharingMode(builder, AAUDIO_SHARING_MODE_SHARED);
            api.setSampleRate(builder, rate);
            api.setChannelCount(builder, channels);
            api.setFormat(builder, AAUDIO_FORMAT_PCM_I16);
            api.setInputPreset(builder, preset);
            AAudioStream *stream = NULL;
            code = api.openStream(builder, &stream);
            api.deleteBuilder(builder);
            if (code == AAUDIO_OK) {
                // The rest of DiPlay reads exactly this shape; anything else is refused.
                if (api.getInputPreset(stream) != preset || api.getSampleRate(stream) != rate ||
                    api.getChannelCount(stream) != channels) {
                    api.close(stream);
                    code = -2;
                } else {
                    mic = calloc(1, sizeof(Mic));
                    if (mic == NULL) {
                        api.close(stream);
                        code = -3;
                    } else {
                        mic->stream = stream;
                        mic->channels = channels;
                        mic->gainQ8 = gainQ8 > 0 ? gainQ8 : 256;
                    }
                }
            }
        }
    }
    if (result != NULL && (*env)->GetArrayLength(env, result) > 0) (*env)->SetIntArrayRegion(env, result, 0, 1, &code);
    return (jlong) (intptr_t) mic;
}

JNIEXPORT jint JNICALL
Java_com_shilapi_xcertplay_media_EcarxCallMicrophone_nativeStart(JNIEnv *env, jclass clazz, jlong handle) {
    (void) env;
    (void) clazz;
    Mic *mic = (Mic *) (intptr_t) handle;
    return mic == NULL ? -1 : api.requestStart(mic->stream);
}

JNIEXPORT jint JNICALL
Java_com_shilapi_xcertplay_media_EcarxCallMicrophone_nativeStop(JNIEnv *env, jclass clazz, jlong handle) {
    (void) env;
    (void) clazz;
    Mic *mic = (Mic *) (intptr_t) handle;
    return mic == NULL ? -1 : api.requestStop(mic->stream);
}

// Reads whole frames into [buffer] at [offset], blocking up to [timeoutMillis]; returns bytes or a negative
// AAudio result. Applies the gain with saturation.
JNIEXPORT jint JNICALL
Java_com_shilapi_xcertplay_media_EcarxCallMicrophone_nativeRead(
        JNIEnv *env, jclass clazz, jlong handle, jbyteArray buffer, jint offset, jint size, jint timeoutMillis) {
    (void) clazz;
    Mic *mic = (Mic *) (intptr_t) handle;
    if (mic == NULL) return -1;
    int frameBytes = 2 * mic->channels;
    int frames = size / frameBytes;
    if (frames <= 0) return 0;
    if (frames > mic->scratchFrames) {
        int16_t *grown = realloc(mic->scratch, (size_t) frames * frameBytes);
        if (grown == NULL) return -1;
        mic->scratch = grown;
        mic->scratchFrames = frames;
    }
    int32_t got = api.read(mic->stream, mic->scratch, frames, (int64_t) timeoutMillis * 1000000LL);
    if (got <= 0) return got;
    int samples = got * mic->channels;
    if (mic->gainQ8 != 256) {
        for (int i = 0; i < samples; i++) {
            int32_t v = ((int32_t) mic->scratch[i] * mic->gainQ8) >> 8;
            mic->scratch[i] = (int16_t) (v > 32767 ? 32767 : (v < -32768 ? -32768 : v));
        }
    }
    (*env)->SetByteArrayRegion(env, buffer, offset, samples * 2, (const jbyte *) mic->scratch);
    return samples * 2;
}

// Fills [out] with {framePosition, monotonic nanoseconds}; returns the AAudio result.
JNIEXPORT jint JNICALL
Java_com_shilapi_xcertplay_media_EcarxCallMicrophone_nativeTimestamp(
        JNIEnv *env, jclass clazz, jlong handle, jlongArray out) {
    (void) clazz;
    Mic *mic = (Mic *) (intptr_t) handle;
    if (mic == NULL) return -1;
    int64_t values[2] = {0, 0};
    aaudio_result_t r = api.getTimestamp(mic->stream, CLOCK_MONOTONIC, &values[0], &values[1]);
    if (r == AAUDIO_OK) (*env)->SetLongArrayRegion(env, out, 0, 2, (const jlong *) values);
    return r;
}

JNIEXPORT void JNICALL
Java_com_shilapi_xcertplay_media_EcarxCallMicrophone_nativeClose(JNIEnv *env, jclass clazz, jlong handle) {
    (void) env;
    (void) clazz;
    Mic *mic = (Mic *) (intptr_t) handle;
    if (mic == NULL) return;
    api.close(mic->stream);
    free(mic->scratch);
    free(mic);
}
