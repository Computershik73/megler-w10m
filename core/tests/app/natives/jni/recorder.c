/*
 * OpenSL ES's recorder in a Java app, made and realized and no more: what Realize answers an app that may record, and one that
 * may not (Android's library makes its AudioRecord there, and answers SL_RESULT_CONTENT_UNSUPPORTED, 9, where that fails).
 */
#include <dlfcn.h>
#include <jni.h>
#include <SLES/OpenSLES.h>
#include <SLES/OpenSLES_Android.h>

typedef SLresult (*create_engine)(SLObjectItf *, SLuint32, const SLEngineOption *, SLuint32, const SLInterfaceID *, const SLboolean *);

JNIEXPORT jint JNICALL Java_megler_test_natives_Recorder_realized(JNIEnv *env, jclass cls)
{
    void *lib = dlopen("libOpenSLES.so", RTLD_NOW);
    create_engine create = lib ? (create_engine)dlsym(lib, "slCreateEngine") : 0;
    const SLInterfaceID *engine_id = lib ? (const SLInterfaceID *)dlsym(lib, "SL_IID_ENGINE") : 0;
    SLObjectItf engine = 0, recorder = 0;
    SLEngineItf make = 0;
    SLDataLocator_IODevice from = { SL_DATALOCATOR_IODEVICE, SL_IODEVICE_AUDIOINPUT, SL_DEFAULTDEVICEID_AUDIOINPUT, 0 };
    SLDataLocator_AndroidSimpleBufferQueue to = { SL_DATALOCATOR_ANDROIDSIMPLEBUFFERQUEUE, 2 };
    SLDataFormat_PCM format = { SL_DATAFORMAT_PCM, 1, SL_SAMPLINGRATE_16, SL_PCMSAMPLEFORMAT_FIXED_16, SL_PCMSAMPLEFORMAT_FIXED_16, SL_SPEAKER_FRONT_CENTER,
                                SL_BYTEORDER_LITTLEENDIAN };
    SLDataSource source = { &from, 0 };
    SLDataSink sink = { &to, &format };
    int r = -1;
    (void)env, (void)cls;
    if (create && engine_id && create(&engine, 0, 0, 0, 0, 0) == SL_RESULT_SUCCESS && (*engine)->Realize(engine, SL_BOOLEAN_FALSE) == SL_RESULT_SUCCESS &&
        (*engine)->GetInterface(engine, *engine_id, &make) == SL_RESULT_SUCCESS)
        r = (*make)->CreateAudioRecorder(make, &recorder, &source, &sink, 0, 0, 0) == SL_RESULT_SUCCESS ? (int)(*recorder)->Realize(recorder, SL_BOOLEAN_FALSE) : -2;
    if (recorder) (*recorder)->Destroy(recorder);
    if (engine) (*engine)->Destroy(engine);
    return r;
}
