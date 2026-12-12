#include "MidiQueue.h"
#include <oboe/Oboe.h>
#include <jni.h>
#include <android/log.h>
#include <fluidsynth.h>
#include <algorithm>
#include <atomic>
#include <array>
#include <vector>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <memory>
#include <mutex>
#include <string>
#include <thread>

namespace {
constexpr const char* TAG = "LivePerformer";
constexpr int SynthChannels = 32; // 0–15 live, 16–31 loop playback
using Clock = std::chrono::steady_clock;
int64_t nowNs() noexcept {
    return std::chrono::duration_cast<std::chrono::nanoseconds>(Clock::now().time_since_epoch()).count();
}


// Load the library delivered by fluidsynth-android AAR at runtime.
// This lets the C++ core keep a narrow, portable FluidSynth API boundary.
struct FluidApi {
    bool initialized{};
    fluid_settings_t* (*new_settings)(){};
    void (*delete_settings)(fluid_settings_t*){};
    int (*settings_setnum)(fluid_settings_t*, const char*, double){};
    int (*settings_setint)(fluid_settings_t*, const char*, int){};
    fluid_synth_t* (*new_synth)(fluid_settings_t*){};
    void (*delete_synth)(fluid_synth_t*){};
    int (*sfload)(fluid_synth_t*, const char*, int){};
    int (*program)(fluid_synth_t*, int, int){};
    int (*program_select)(fluid_synth_t*, int, int, int, int){};
    int (*noteon)(fluid_synth_t*, int, int, int){};
    int (*noteoff)(fluid_synth_t*, int, int){};
    int (*cc)(fluid_synth_t*, int, int, int){};
    int (*pitch_bend)(fluid_synth_t*, int, int){};
    int (*sounds_off)(fluid_synth_t*, int){};
    void (*set_gain)(fluid_synth_t*, float){};
    int (*write_float)(fluid_synth_t*, int, void*, int, int, void*, int, int){};

    bool init() {
        if (initialized) return true;
        new_settings = &new_fluid_settings;
        delete_settings = &delete_fluid_settings;
        settings_setnum = &fluid_settings_setnum;
        settings_setint = &fluid_settings_setint;
        new_synth = &new_fluid_synth;
        delete_synth = &delete_fluid_synth;
        sfload = &fluid_synth_sfload;
        program = &fluid_synth_program_change;
        program_select = &fluid_synth_program_select;
        noteon = &fluid_synth_noteon;
        noteoff = &fluid_synth_noteoff;
        cc = &fluid_synth_cc;
        pitch_bend = &fluid_synth_pitch_bend;
        sounds_off = &fluid_synth_all_sounds_off;
        set_gain = &fluid_synth_set_gain;
        write_float = &fluid_synth_write_float;
        initialized = true;
        return true;
    }
};

// A synth is created on a worker thread and swapped exclusively by the audio callback.
struct SynthInstance {
    FluidApi* api;
    fluid_settings_t* settings;
    fluid_synth_t* synth;
    int sfId{-1};
    std::vector<int> fontIds;
    explicit SynthInstance(FluidApi* a, int rate, float gain) : api(a), settings(a->new_settings()), synth(nullptr) {
        if (!settings) return;
        api->settings_setnum(settings, "synth.sample-rate", rate);
        api->settings_setnum(settings, "synth.gain", gain);
        api->settings_setint(settings, "synth.polyphony", 128);
        api->settings_setint(settings, "synth.midi-channels", SynthChannels);
        api->settings_setint(settings, "synth.reverb.active", 0);
        api->settings_setint(settings, "synth.chorus.active", 0);
        api->settings_setint(settings, "synth.cpu-cores", 1);
        synth = api->new_synth(settings);
    }
    ~SynthInstance() {
        if (synth) api->delete_synth(synth);
        if (settings) api->delete_settings(settings);
    }
    bool valid() const noexcept { return synth != nullptr; }
};

class Engine final : public oboe::AudioStreamDataCallback, public oboe::AudioStreamErrorCallback {
    FluidApi api_;
    lp::MidiQueue<2048> events_;
    std::shared_ptr<oboe::AudioStream> stream_;
    std::mutex controlMutex_;
    // Exactly one pending load at a time; owner thread waits until it is accepted.
    std::atomic<SynthInstance*> pending_{nullptr};
    std::atomic<SynthInstance*> retired_{nullptr};
    SynthInstance* active_{nullptr}; // Only touched by the callback when running.
    std::atomic<bool> running_{false};
    std::atomic<bool> reconnectRequested_{false};
    std::atomic<float> gain_{0.8f};
    std::atomic<float> outputPeak_{0.f};
    // Packed (fontIndex:8, bank:14, program:7). Sent in program-change events.
    std::array<std::atomic<uint32_t>, SynthChannels> channelPresets_{};
    // Immutable clips are replaced by the control thread, never freed in the callback.
    struct Pcm { std::vector<int16_t> samples; };
    std::array<std::atomic<Pcm*>, 8> audioClips_{};
    std::array<std::atomic<float>, 8> audioVolumes_{};
    std::atomic<bool> audioReading_{false};
    std::mutex audioWriteMutex_;
    std::vector<Pcm*> audioRetired_;
    std::atomic<int64_t> audioEpoch_{0}, audioPeriod_{0};
    static constexpr uint32_t MonitorCapacity = 4096;
    std::array<int16_t, MonitorCapacity> monitorPcm_{};
    std::atomic<uint32_t> monitorHead_{0}, monitorTail_{0};
    std::atomic<float> monitorGain_{0.f};
    std::mutex monitorProducerMutex_; // Not used by the callback.
    double monitorPhase_{0.0};
    float lastAppliedGain_{-1.0f}; // Audio callback only.
    std::atomic<bool> overrun_{false};
    std::atomic<int64_t> lastDispatchUs_{-1};
    std::atomic<int64_t> meanDispatchUs_{-1};
    std::atomic<uint64_t> dropped_{0};
    std::atomic<int> sampleRate_{48000};
    std::atomic<int> testSamples_{0};
    std::atomic<int64_t> lastPulseNs_{0};
    std::atomic<uint32_t> noiseState_{1};
    // Callback-owned oscillator for an audible, SoundFont-independent beat.
    int clickRemaining_{0};
    int clickTotal_{1};
    float clickPhase_{0.0f};
    float clickAmplitude_{0.0f};
    float clickStep_{0.0f};

public:
    bool start(int deviceId = oboe::kUnspecified) {
        std::lock_guard<std::mutex> lock(controlMutex_);
        if (running_) return true;
        if (!api_.init()) return false;
        oboe::AudioStreamBuilder builder;
        builder.setDirection(oboe::Direction::Output);
        builder.setPerformanceMode(oboe::PerformanceMode::LowLatency);
        builder.setSharingMode(oboe::SharingMode::Exclusive);
        builder.setFormat(oboe::AudioFormat::Float);
        builder.setChannelCount(2);
        builder.setSampleRate(oboe::kUnspecified);
        builder.setDataCallback(this);
        builder.setErrorCallback(this);
        if (deviceId > 0) builder.setDeviceId(deviceId);
        auto result = builder.openStream(stream_);
        if (result != oboe::Result::OK) {
            // Some devices reject exclusive streams; retry Shared low latency.
            builder.setSharingMode(oboe::SharingMode::Shared);
            result = builder.openStream(stream_);
            if (result != oboe::Result::OK) return false;
        }
        sampleRate_.store(stream_->getSampleRate());
        const int burst = stream_->getFramesPerBurst();
        if (burst > 0) stream_->setBufferSizeInFrames(burst * 2);
        if (stream_->requestStart() != oboe::Result::OK) { stream_->close(); stream_.reset(); return false; }
        running_.store(true);
        reconnectRequested_.store(false);
        return true;
    }
    void stop() {
        std::lock_guard<std::mutex> lock(controlMutex_);
        running_.store(false);
        if (stream_) { stream_->requestStop(); stream_->close(); stream_.reset(); }
        delete pending_.exchange(nullptr);
        delete retired_.exchange(nullptr);
        delete active_;
        active_ = nullptr;
        lastAppliedGain_ = -1.0f;
    }
    void setAudioClip(int slot, std::vector<int16_t> samples) {
        if (slot < 0 || slot >= 8) return;
        std::lock_guard<std::mutex> lock(audioWriteMutex_);
        Pcm* next = samples.empty() ? nullptr : new Pcm{std::move(samples)};
        if (auto* old = audioClips_[slot].exchange(next)) audioRetired_.push_back(old);
        if (!audioReading_.load()) {
            for (auto* old : audioRetired_) delete old;
            audioRetired_.clear();
        }
    }
    void setAudioVolume(int slot, float v) {
        if (slot >= 0 && slot < 8) audioVolumes_[slot].store(std::clamp(v, 0.f, 1.f));
    }
    void setAudioClock(int64_t epoch, int64_t period) {
        audioEpoch_.store(epoch);
        audioPeriod_.store(period);
    }
    void mixAudio(float* output, int frames, int rate) noexcept {
        const auto period = audioPeriod_.load();
        if (period <= 0 || rate <= 0) return;
        auto phase = (nowNs() - audioEpoch_.load()) % period;
        if (phase < 0) return;
        audioReading_.store(true);
        for (int slot = 0; slot < 8; ++slot) {
            const auto* pcm = audioClips_[slot].load();
            const float volume = audioVolumes_[slot].load() * gain_.load() / 0.8f;
            if (!pcm || volume <= 0) continue;
            for (int i = 0; i < frames; ++i) {
                const auto at = (phase + int64_t(i) * 1000000000LL / rate) % period;
                const auto pos = size_t(at * 48000LL / 1000000000LL);
                if (pos >= pcm->samples.size()) continue;
                const float sample = pcm->samples[pos] * (volume / 32768.f);
                output[2*i] += sample; output[2*i+1] += sample;
            }
        }
        audioReading_.store(false);
    }
    void setMonitorGain(float v) { monitorGain_.store(std::clamp(v, 0.f, 1.f)); }
    void pushMonitorPcm(const int16_t* pcm, int count) {
        std::lock_guard<std::mutex> guard(monitorProducerMutex_);
        if (monitorGain_.load() <= 0.f) return;
        auto head = monitorHead_.load(std::memory_order_relaxed);
        const auto tail = monitorTail_.load(std::memory_order_acquire);
        const auto n = std::min<uint32_t>(MonitorCapacity - (head - tail), count);
        for (uint32_t i = 0; i < n; ++i) monitorPcm_[(head+i) % MonitorCapacity] = pcm[i];
        monitorHead_.store(head+n, std::memory_order_release);
    }
    void mixMonitor(float* output, int frames, int rate) noexcept {
        auto tail = monitorTail_.load(std::memory_order_relaxed);
        const auto head = monitorHead_.load(std::memory_order_acquire);
        const float gain = monitorGain_.load() * gain_.load() / 0.8f;
        if (gain <= 0.f || rate <= 0) {
            monitorTail_.store(head, std::memory_order_release);
            monitorPhase_ = 0;
            return;
        }
        if (head - tail > 1440) tail = head - 960;
        for (int i = 0; i < frames; ++i) {
            if (tail == head) { monitorPhase_ = 0; continue; }
            const float sample = monitorPcm_[tail % MonitorCapacity] * (gain / 32768.f);
            output[i*2] += sample; output[i*2+1] += sample;
            monitorPhase_ += 48000.0 / rate;
            const auto step = static_cast<uint32_t>(monitorPhase_);
            monitorPhase_ -= step;
            tail += std::min(step, head-tail);
        }
        monitorTail_.store(tail, std::memory_order_release);
    }
    float outputPeak() noexcept { return outputPeak_.exchange(0.f, std::memory_order_relaxed); }
    void setGain(float gain) noexcept {
        if (std::isfinite(gain)) gain_.store(std::clamp(gain, 0.0f, 1.5f), std::memory_order_release);
    }
    bool consumeReconnectRequest() noexcept {
        return reconnectRequested_.exchange(false, std::memory_order_acq_rel);
    }
    void onErrorAfterClose(oboe::AudioStream*, oboe::Result) override {
        // AAudio may disconnect on wired/USB output hotplug or exclusive stream preemption.
        // Never reopen from the audio callback; Kotlin coordinates a safe restart and SF2 reload.
        reconnectRequested_.store(true, std::memory_order_release);
    }
    // Validate optional compressed SoundFont support on a worker thread, without
    // swapping or touching the synth used by the real-time audio callback.
    bool validateSoundFont(const char* filename) {
        if (!running_.load(std::memory_order_acquire)) return false;
        SynthInstance probe(&api_, sampleRate_.load(), gain_.load());
        return probe.valid() && api_.sfload(probe.synth, filename, 0) >= 0;
    }
    bool loadFonts(const std::vector<std::string>& filenames) {
        if (!api_.init() || !running_ || filenames.empty() || filenames.size() > 16) return false;
        // Prepare an entirely new multi-SF2 synth off-thread; no concurrent sfload on
        // the synthesizer the real-time callback is rendering.
        auto* ready = new SynthInstance(&api_, sampleRate_.load(), gain_.load());
        if (!ready->valid()) { delete ready; return false; }
        for (const auto& name : filenames) {
            const int id = api_.sfload(ready->synth, name.c_str(), 0);
            if (id < 0) { delete ready; return false; }
            ready->fontIds.push_back(id);
        }
        ready->sfId = ready->fontIds.front();
        // The loading worker can wait. The audio callback must never block.
        while (pending_.load(std::memory_order_acquire) || retired_.load(std::memory_order_acquire)) {
            if (!running_) { delete ready; return false; }
            collectRetired();
            std::this_thread::sleep_for(std::chrono::milliseconds(5));
        }
        pending_.store(ready, std::memory_order_release);
        return true;
    }
    bool loadFont(const char* filename) { return loadFonts({filename}); }
    void setChannelFontPreset(int ch, int fontIndex, int bank, int program) noexcept {
        if (ch < 0 || ch >= SynthChannels) return;
        const uint32_t packed = (static_cast<uint32_t>(fontIndex & 255) << 21)
            | (static_cast<uint32_t>(bank & 16383) << 7) | (program & 127);
        channelPresets_[ch].store(packed, std::memory_order_release);
        note(lp::MidiType::SelectFontPreset, ch, 0, 0);
    }
    void applyFontPreset(SynthInstance* instance, int ch) noexcept {
        if (!instance || instance->fontIds.empty()) return;
        const uint32_t packed = channelPresets_[ch].load(std::memory_order_acquire);
        const size_t fontIndex = (packed >> 21) & 255;
        const int bank = (packed >> 7) & 16383;
        const int program = packed & 127;
        const size_t safeIndex = fontIndex < instance->fontIds.size() ? fontIndex : 0;
        api_.program_select(instance->synth, ch, instance->fontIds[safeIndex], bank, program);
    }
    void collectRetired() {
        auto* old = retired_.exchange(nullptr, std::memory_order_acq_rel);
        delete old; // Must never be called from onAudioReady.
    }
    void note(lp::MidiType type, int channel, int a, int b) noexcept {
        if (channel < 0 || channel >= SynthChannels) return;
        lp::MidiEvent ev{type, static_cast<uint8_t>(channel),
            static_cast<uint8_t>(a & 127), static_cast<uint16_t>(b & 16383), nowNs()};
        if (!events_.push(ev)) { dropped_.fetch_add(1); overrun_.store(true); }
    }
    void silence() noexcept { note(lp::MidiType::AllSoundsOff, 0, 0, 0); }
    int64_t lastPulseNs() const noexcept { return lastPulseNs_.load(std::memory_order_acquire); }
    int xrunCount() {
        std::lock_guard<std::mutex> lock(controlMutex_);
        if (!stream_) return -1;
        auto value = stream_->getXRunCount();
        return value.error() == oboe::Result::OK ? value.value() : -1;
    }
    std::string status() {
        std::lock_guard<std::mutex> lock(controlMutex_);
        if (!stream_) return "Audio: stopped";
        char buf[360];
        auto xr = stream_->getXRunCount();
        const int xruns = xr.error() == oboe::Result::OK ? xr.value() : -1;
        std::snprintf(buf, sizeof(buf), "%d Hz · burst %d · buffer %d frames · %s · %s · outputId %d · xRuns %d · event→callback last %lld µs avg %lld µs · drops %llu",
            stream_->getSampleRate(), stream_->getFramesPerBurst(), stream_->getBufferSizeInFrames(),
            stream_->getAudioApi() == oboe::AudioApi::AAudio ? "AAudio" : "OpenSL ES",
            stream_->getSharingMode() == oboe::SharingMode::Exclusive ? "Exclusive" : "Shared",
            stream_->getDeviceId(), xruns, static_cast<long long>(lastDispatchUs_.load()),
            static_cast<long long>(meanDispatchUs_.load()),
            static_cast<unsigned long long>(dropped_.load()));
        return buf;
    }
    oboe::DataCallbackResult onAudioReady(oboe::AudioStream*, void* data, int32_t frames) override {
        auto* output = static_cast<float*>(data);
        if (auto* next = pending_.exchange(nullptr, std::memory_order_acq_rel)) {
            auto* prior = active_;
            active_ = next;
            lastAppliedGain_ = -1.0f;
            for (int ch = 0; ch < SynthChannels; ++ch) applyFontPreset(active_, ch);
            // Prior synth is retired on the worker, never deleted on the audio thread.
            if (prior) retired_.store(prior, std::memory_order_release);
        }
        if (active_) {
            const float g = gain_.load(std::memory_order_acquire);
            if (g != lastAppliedGain_) {
                api_.set_gain(active_->synth, g);
                lastAppliedGain_ = g;
            }
        }
        if (overrun_.exchange(false)) {
            if (active_) for (int ch = 0; ch < SynthChannels; ++ch) api_.sounds_off(active_->synth, ch);
        }
        lp::MidiEvent event;
        // MIDI processing is buffer-quantized in v0.1. Future versions will schedule sample offsets.
        while (events_.pop(event)) {
            if (event.type == lp::MidiType::TestPulse) {
                testSamples_.store(sampleRate_.load() / 50);
                lastPulseNs_.store(nowNs(), std::memory_order_release);
                continue;
            }
            if (event.type == lp::MidiType::MetronomeClick) {
                const int rate = sampleRate_.load(std::memory_order_relaxed);
                clickTotal_ = std::max(1, rate / 17); // ~59 ms, short and crisp
                clickRemaining_ = clickTotal_;
                clickPhase_ = 0.0f;
                clickAmplitude_ = event.data1 ? 0.72f : 0.57f;
                clickStep_ = static_cast<float>(2.0 * 3.14159265358979323846 *
                    (event.data1 ? 1750.0 : 1180.0) / rate);
                continue;
            }
            if (!active_) continue;
            const int c = event.channel;
            switch (event.type) {
                case lp::MidiType::NoteOn: api_.noteon(active_->synth, c, event.data1, event.data2); break;
                case lp::MidiType::NoteOff: api_.noteoff(active_->synth, c, event.data1); break;
                case lp::MidiType::Controller: api_.cc(active_->synth, c, event.data1, event.data2); break;
                case lp::MidiType::PitchBend: api_.pitch_bend(active_->synth, c, event.data2); break;
                case lp::MidiType::Program: api_.program(active_->synth, c, event.data1); break;
                case lp::MidiType::PresetSelect:
                    api_.program_select(active_->synth, c, active_->sfId, event.data2, event.data1);
                    break;
                case lp::MidiType::SelectFontPreset:
                    applyFontPreset(active_, c);
                    break;
                case lp::MidiType::AllSoundsOff:
                    for (int ch = 0; ch < SynthChannels; ++ch) api_.sounds_off(active_->synth, ch);
                    break;
                case lp::MidiType::TestPulse: break;
            }
            if (event.type == lp::MidiType::NoteOn) {
                const auto us = std::max<int64_t>(0, (nowNs() - event.arrivalNs) / 1000);
                lastDispatchUs_.store(us, std::memory_order_relaxed);
                const auto avg = meanDispatchUs_.load(std::memory_order_relaxed);
                meanDispatchUs_.store(avg < 0 ? us : (avg * 7 + us) / 8, std::memory_order_relaxed);
            }
        }
        if (active_) api_.write_float(active_->synth, frames, output, 0, 2, output, 1, 2);
        else std::memset(output, 0, sizeof(float) * frames * 2);
        int remaining = testSamples_.load(std::memory_order_relaxed);
        const int sampleRate = sampleRate_.load(std::memory_order_relaxed);
        const int chirpLength = std::max(1, sampleRate / 50);
        constexpr double PI = 3.14159265358979323846;
        const double duration = double(chirpLength) / sampleRate;
        for (int i = 0; i < frames && remaining > 0; ++i, --remaining) {
            const int p = chirpLength - remaining;
            const double t = double(p) / sampleRate;
            const double edge = std::sin(PI * p / chirpLength);
            const double phase = 2.0 * PI * (600.0 * t + 0.5 * 4000.0 * t * t / duration);
            const float signal = static_cast<float>(0.24 * edge * edge * std::sin(phase));
            output[2*i] += signal;
            output[2*i+1] += signal;
        }
        testSamples_.store(remaining, std::memory_order_relaxed);
        // Mix after FluidSynth: no SF2 sample/track CC7/CC11 attenuation.
        // K8 master gain still controls both instruments and the metronome.
        const float masterClickScale = std::clamp(
            gain_.load(std::memory_order_relaxed) / 0.8f, 0.0f, 1.5f);
        for (int i = 0; i < frames && clickRemaining_ > 0; ++i) {
            const int elapsed = clickTotal_ - clickRemaining_;
            const float progress = static_cast<float>(clickRemaining_) / clickTotal_;
            const float attack = std::min(1.0f,
                static_cast<float>(elapsed) / std::max(1, sampleRate / 500));
            const float envelope = attack * progress * progress;
            const float sample = clickAmplitude_ * masterClickScale * envelope * std::sin(clickPhase_);
            clickPhase_ += clickStep_;
            output[2*i] = std::clamp(output[2*i] + sample, -1.0f, 1.0f);
            output[2*i+1] = std::clamp(output[2*i+1] + sample, -1.0f, 1.0f);
            --clickRemaining_;
        }
        mixAudio(output, frames, sampleRate);
        mixMonitor(output, frames, sampleRate);
        float peak = 0.f;
        for (int i = 0; i < frames * 2; ++i) {
            output[i] = std::clamp(output[i], -1.f, 1.f);
            peak = std::max(peak, std::abs(output[i]));
        }
        // Hold the largest callback peak until the UI polls (~75ms), so drum
        // transients are not missed by sampling just one callback.
        float prior = outputPeak_.load(std::memory_order_relaxed);
        while (peak > prior && !outputPeak_.compare_exchange_weak(
            prior, peak, std::memory_order_relaxed)) {}
        return oboe::DataCallbackResult::Continue;
    }
};

Engine& engine() { static Engine instance; return instance; }
} // namespace

extern "C" {
JNIEXPORT void JNICALL Java_tw_idv_christorng_liveperformer_NativeEngine_setMonitorGain(JNIEnv*, jobject, jfloat gain) { engine().setMonitorGain(gain); }
JNIEXPORT void JNICALL Java_tw_idv_christorng_liveperformer_NativeEngine_pushMonitorPcm(JNIEnv* env, jobject, jshortArray pcm, jint count) {
    if (count <= 0 || count > 480 || count > env->GetArrayLength(pcm)) return;
    std::array<jshort, 480> block{};
    env->GetShortArrayRegion(pcm, 0, count, block.data());
    if (!env->ExceptionCheck()) engine().pushMonitorPcm(reinterpret_cast<const int16_t*>(block.data()), count);
}
JNIEXPORT void JNICALL Java_tw_idv_christorng_liveperformer_NativeEngine_setAudioClip(JNIEnv* env, jobject, jint slot, jshortArray pcm) {
    const auto count = env->GetArrayLength(pcm);
    if (count < 0 || count > 48000 * 48) return;
    std::vector<int16_t> samples(count);
    if (count) env->GetShortArrayRegion(pcm, 0, count, reinterpret_cast<jshort*>(samples.data()));
    if (!env->ExceptionCheck()) engine().setAudioClip(slot, std::move(samples));
}
JNIEXPORT void JNICALL Java_tw_idv_christorng_liveperformer_NativeEngine_setAudioVolume(JNIEnv*, jobject, jint slot, jfloat v) {
    engine().setAudioVolume(slot, v);
}
JNIEXPORT void JNICALL Java_tw_idv_christorng_liveperformer_NativeEngine_setAudioClock(JNIEnv*, jobject, jlong epoch, jlong period) {
    engine().setAudioClock(epoch, period);
}
JNIEXPORT jboolean JNICALL Java_tw_idv_christorng_liveperformer_NativeEngine_start(JNIEnv*, jobject) { return engine().start(); }
JNIEXPORT jboolean JNICALL Java_tw_idv_christorng_liveperformer_NativeEngine_restart(JNIEnv*, jobject, jint deviceId) {
    engine().stop();
    return engine().start(deviceId);
}
JNIEXPORT jboolean JNICALL Java_tw_idv_christorng_liveperformer_NativeEngine_consumeReconnectRequest(JNIEnv*, jobject) {
    return engine().consumeReconnectRequest();
}
JNIEXPORT jfloat JNICALL Java_tw_idv_christorng_liveperformer_NativeEngine_outputPeak(JNIEnv*, jobject) {
    return engine().outputPeak();
}
JNIEXPORT void JNICALL Java_tw_idv_christorng_liveperformer_NativeEngine_setGain(JNIEnv*, jobject, jfloat gain) {
    engine().setGain(gain);
}
JNIEXPORT void JNICALL Java_tw_idv_christorng_liveperformer_NativeEngine_stop(JNIEnv*, jobject) { engine().stop(); }
JNIEXPORT jboolean JNICALL Java_tw_idv_christorng_liveperformer_NativeEngine_validateSoundFont(JNIEnv* env, jobject, jstring path) {
    if (!path) return JNI_FALSE;
    const char* cpath = env->GetStringUTFChars(path, nullptr);
    if (!cpath) return JNI_FALSE;
    const bool ok = engine().validateSoundFont(cpath);
    env->ReleaseStringUTFChars(path, cpath);
    return ok ? JNI_TRUE : JNI_FALSE;
}
JNIEXPORT jboolean JNICALL Java_tw_idv_christorng_liveperformer_NativeEngine_loadSf2(JNIEnv* env, jobject, jstring path) {
    const char* cpath = env->GetStringUTFChars(path, nullptr);
    const bool ok = engine().loadFont(cpath);
    env->ReleaseStringUTFChars(path, cpath);
    return ok;
}
JNIEXPORT jboolean JNICALL Java_tw_idv_christorng_liveperformer_NativeEngine_loadFontCollection(JNIEnv* env, jobject, jobjectArray paths) {
    if (!paths) return JNI_FALSE;
    const jsize n = env->GetArrayLength(paths);
    if (n < 1 || n > 16) return JNI_FALSE;
    std::vector<std::string> filenames;
    filenames.reserve(n);
    for (jsize i = 0; i < n; ++i) {
        auto str = static_cast<jstring>(env->GetObjectArrayElement(paths, i));
        if (!str) return JNI_FALSE;
        const char* utf = env->GetStringUTFChars(str, nullptr);
        if (!utf) { env->DeleteLocalRef(str); return JNI_FALSE; }
        filenames.emplace_back(utf);
        env->ReleaseStringUTFChars(str, utf);
        env->DeleteLocalRef(str);
    }
    return engine().loadFonts(filenames);
}
JNIEXPORT void JNICALL Java_tw_idv_christorng_liveperformer_NativeEngine_selectFontPreset(
    JNIEnv*, jobject, jint channel, jint fontIndex, jint bank, jint program) {
    engine().setChannelFontPreset(channel, fontIndex, bank, program);
}
JNIEXPORT void JNICALL Java_tw_idv_christorng_liveperformer_NativeEngine_collectRetired(JNIEnv*, jobject) { engine().collectRetired(); }
JNIEXPORT void JNICALL Java_tw_idv_christorng_liveperformer_NativeEngine_midi(JNIEnv*, jobject, jint type, jint channel, jint a, jint b) {
    if (type < 0 || type > 9 || type == 8) return;
    engine().note(static_cast<lp::MidiType>(type), channel, a, b);
}
JNIEXPORT jint JNICALL Java_tw_idv_christorng_liveperformer_NativeEngine_xrunCount(JNIEnv*, jobject) {
    return engine().xrunCount();
}
JNIEXPORT jlong JNICALL Java_tw_idv_christorng_liveperformer_NativeEngine_lastPulseNs(JNIEnv*, jobject) {
    return engine().lastPulseNs();
}
JNIEXPORT jstring JNICALL Java_tw_idv_christorng_liveperformer_NativeEngine_status(JNIEnv* env, jobject) {
    return env->NewStringUTF(engine().status().c_str());
}
}
