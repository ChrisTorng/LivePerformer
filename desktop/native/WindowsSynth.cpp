#include <jni.h>
#include <fluidsynth.h>
#include <memory>
#include <string>
#include <cstdint>
#include <array>
#include <algorithm>
#include <cmath>

namespace {
struct Engine {
    fluid_settings_t* settings = nullptr;
    fluid_synth_t* synth = nullptr;
    fluid_audio_driver_t* driver = nullptr;
    int font = -1;
    ~Engine() {
        if (driver) delete_fluid_audio_driver(driver);
        if (synth) delete_fluid_synth(synth);
        if (settings) delete_fluid_settings(settings);
    }
};
Engine* from(jlong h) { return reinterpret_cast<Engine*>(static_cast<intptr_t>(h)); }
}
extern "C" JNIEXPORT jlong JNICALL Java_tw_idv_christorng_liveperformer_desktop_WindowsSynth_create(
    JNIEnv* env, jobject, jbyteArray path, jint rate, jint period, jboolean audio) {
    try {
        if (!path || rate < 8000 || rate > 192000 || period < 64 || period > 2048) return 0;
        std::string filename(static_cast<size_t>(env->GetArrayLength(path)), '\0');
        env->GetByteArrayRegion(path, 0, static_cast<jsize>(filename.size()), reinterpret_cast<jbyte*>(filename.data()));
        if (env->ExceptionCheck() || filename.find('\0') != std::string::npos) return 0;
        auto e = std::make_unique<Engine>();
        e->settings = new_fluid_settings();
        if (!e->settings) return 0;
        if (fluid_settings_setstr(e->settings, "audio.driver", "wasapi") != FLUID_OK) return 0;
        fluid_settings_setnum(e->settings, "synth.sample-rate", rate);
        fluid_settings_setint(e->settings, "audio.period-size", period);
        fluid_settings_setint(e->settings, "audio.periods", 3);
        fluid_settings_setint(e->settings, "synth.midi-channels", 32);
        fluid_settings_setint(e->settings, "synth.threadsafe-api", 1);
        fluid_settings_setnum(e->settings, "synth.gain", 0.5);
        fluid_settings_setint(e->settings, "synth.reverb.active", 0);
        fluid_settings_setint(e->settings, "synth.chorus.active", 0);
        e->synth = new_fluid_synth(e->settings);
        if (!e->synth) return 0;
        e->font = fluid_synth_sfload(e->synth, filename.c_str(), 1);
        if (e->font == FLUID_FAILED) return 0;
        fluid_synth_set_channel_type(e->synth, 9, CHANNEL_TYPE_DRUM);
        fluid_synth_set_channel_type(e->synth, 25, CHANNEL_TYPE_DRUM);
        if (audio) {
            e->driver = new_fluid_audio_driver(e->settings, e->synth);
            if (!e->driver) return 0;
        }
        return static_cast<jlong>(reinterpret_cast<intptr_t>(e.release()));
    } catch (...) { return 0; }
}
extern "C" JNIEXPORT jboolean JNICALL Java_tw_idv_christorng_liveperformer_desktop_WindowsSynth_event(
    JNIEnv*, jobject, jlong handle, jint channel, jint type, jint a, jint b) {
    auto e = from(handle);
    if (!e || channel < 0 || channel >= 32 || a < 0 || b < 0 || b > 127) return JNI_FALSE;
    int result = FLUID_FAILED;
    if (type != 3 && a > 127) return JNI_FALSE;
    switch (type) {
        case 0: result = b ? fluid_synth_noteon(e->synth, channel, a, b) : fluid_synth_noteoff(e->synth, channel, a); break;
        case 1: fluid_synth_noteoff(e->synth, channel, a); return JNI_TRUE; // harmless if already released
        case 2: result = fluid_synth_cc(e->synth, channel, a, b); break;
        case 3: result = fluid_synth_program_select(e->synth, channel, e->font, a, b); break;
        case 4: result = fluid_synth_all_sounds_off(e->synth, channel); break;
        case 5: result = fluid_synth_pitch_bend(e->synth, channel, a | (b << 7)); break;
    }
    return result == FLUID_OK ? JNI_TRUE : JNI_FALSE;
}
extern "C" JNIEXPORT void JNICALL Java_tw_idv_christorng_liveperformer_desktop_WindowsSynth_destroy(
    JNIEnv*, jobject, jlong handle) { delete from(handle); }

extern "C" JNIEXPORT jboolean JNICALL Java_tw_idv_christorng_liveperformer_desktop_WindowsSynth_renderCheck(
    JNIEnv*, jobject, jlong handle) {
    auto e = from(handle);
    if (!e || e->driver) return JNI_FALSE;
    if (fluid_synth_program_select(e->synth, 0, e->font, 0, 0) != FLUID_OK) return JNI_FALSE;
    if (fluid_synth_noteon(e->synth, 0, 60, 100) != FLUID_OK) return JNI_FALSE;
    std::array<float, 4096> left{}, right{};
    if (fluid_synth_write_float(e->synth, 4096, left.data(), 0, 1, right.data(), 0, 1) != FLUID_OK) return JNI_FALSE;
    fluid_synth_all_sounds_off(e->synth, 0);
    float peak = 0;
    for (float v : left) {
        if (!std::isfinite(v)) return JNI_FALSE;
        peak = std::max(peak, std::abs(v));
    }
    return peak > 0.00001f ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL Java_tw_idv_christorng_liveperformer_desktop_WindowsSynth_setGain(
    JNIEnv*, jobject, jlong handle, jfloat value) {
    auto e = from(handle);
    if (e && std::isfinite(value)) fluid_synth_set_gain(e->synth, value);
}
