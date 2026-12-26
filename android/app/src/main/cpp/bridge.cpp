#include "engine.hpp"
#include "song_file.hpp"

#include <jni.h>
#include <array>
#include <chrono>
#include <mutex>

namespace {
struct Player {
    explicit Player(const std::string& id) : engine(id, [this](const radio::Rendered& part) {
        if (part.stage == radio::Stage::rejoin && part.progress == 0) lastReturn = part.radioAt;
    }) {}
    radio::Frame lastReturn = -1;
    radio::Engine engine;
    std::mutex mutex;
};

std::string value(JNIEnv* env, jstring input) {
    static const auto getBytes = env->GetMethodID(env->FindClass("java/lang/String"), "getBytes",
                                                  "(Ljava/lang/String;)[B");
    const auto bytes = static_cast<jbyteArray>(env->CallObjectMethod(input, getBytes, env->NewStringUTF("UTF-8")));
    if (!bytes) return {};
    std::string result(env->GetArrayLength(bytes), '\0');
    env->GetByteArrayRegion(bytes, 0, result.size(), reinterpret_cast<jbyte*>(result.data()));
    return result;
}

// The core uses ordinary UTF-8. NewStringUTF expects JNI modified UTF-8, which can
// reject otherwise valid four-byte characters and malformed network input.
jstring display(JNIEnv* env, const std::string& value) {
    const auto type = env->FindClass("java/lang/String");
    static const auto init = env->GetMethodID(type, "<init>", "([BLjava/lang/String;)V");
    const auto bytes = env->NewByteArray(value.size());
    env->SetByteArrayRegion(bytes, 0, value.size(), reinterpret_cast<const jbyte*>(value.data()));
    return static_cast<jstring>(env->NewObject(type, init, bytes, env->NewStringUTF("UTF-8")));
}

Player* player(JNIEnv* env, jobject self) {
    static const jfieldID handle = env->GetFieldID(env->GetObjectClass(self), "handle", "J");
    return reinterpret_cast<Player*>(env->GetLongField(self, handle));
}

template<class Call>
auto locked(JNIEnv* env, jobject self, Call call) {
    auto* p = player(env, self);
    std::scoped_lock lock(p->mutex);
    return call(p->engine);
}

JavaVM* vm = nullptr;
jclass owner = nullptr;
jmethodID openDocument = nullptr;

// Called by whichever thread reads the song. All of them are Java threads.
int descriptor(const std::string& path) {
    JNIEnv* env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK) return -1;
    const auto name = display(env, path);
    const auto result = env->CallStaticIntMethod(owner, openDocument, name);
    env->DeleteLocalRef(name);
    return result;
}

bool usable(const std::optional<radio::Song>& song) {
    return song && song->track.vibe.style != radio::Style::excluded && song->track.vibe.bpm <= 165;
}

} // namespace

#define RADIO_JNI(type, name) extern "C" JNIEXPORT type JNICALL Java_nl_youp_radio_NativeRadio_##name

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* machine, void*) {
    JNIEnv* env = nullptr;
    if (machine->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
    vm = machine;
    owner = static_cast<jclass>(env->NewGlobalRef(env->FindClass("nl/youp/radio/NativeRadio")));
    openDocument = env->GetStaticMethodID(owner, "open", "(Ljava/lang/String;)I");
    if (!openDocument) return JNI_ERR;
    radio::SongFile::opener = descriptor;
    return JNI_VERSION_1_6;
}

RADIO_JNI(jlong, create)(JNIEnv* env, jobject, jstring station) {
    return reinterpret_cast<jlong>(new Player(value(env, station)));
}

RADIO_JNI(void, close)(JNIEnv* env, jobject self) { delete player(env, self); }

RADIO_JNI(void, configure)(JNIEnv* env, jobject self, jint seconds, jboolean ads, jboolean news, jboolean talk) {
    locked(env, self, [&](auto& radio) { radio.configure({seconds, bool(ads), bool(news), bool(talk)}); });
}

RADIO_JNI(void, programmes)(JNIEnv* env, jobject self, jobjectArray selected) {
    auto type = env->FindClass("nl/youp/radio/Programme");
    static const auto name = env->GetFieldID(type, "name", "Ljava/lang/String;");
    static const auto start = env->GetFieldID(type, "startMs", "J");
    static const auto end = env->GetFieldID(type, "endMs", "J");
    std::vector<radio::Show> shows;
    const auto count = env->GetArrayLength(selected);
    for (jsize i = 0; i < count; ++i) {
        if (env->PushLocalFrame(8) != JNI_OK) return;
        const auto row = env->GetObjectArrayElement(selected, i);
        shows.push_back({value(env, static_cast<jstring>(env->GetObjectField(row, name))),
                         env->GetLongField(row, start), env->GetLongField(row, end)});
        env->PopLocalFrame(nullptr);
    }
    locked(env, self, [&](auto& radio) { radio.programmes(std::move(shows)); });
}

RADIO_JNI(void, avoid)(JNIEnv* env, jobject self, jobjectArray selected, jobjectArray artists, jboolean skipBandsIL) {
    std::vector<radio::Track> ignored;
    const auto count = env->GetArrayLength(selected);
    for (jsize i = 0; i + 1 < count; i += 2) {
        if (env->PushLocalFrame(12) != JNI_OK) return;
        auto artist = static_cast<jstring>(env->GetObjectArrayElement(selected, i));
        auto title = static_cast<jstring>(env->GetObjectArrayElement(selected, i + 1));
        ignored.push_back({value(env, artist), value(env, title), {}});
        env->PopLocalFrame(nullptr);
    }
    std::vector<std::string> names;
    const auto artistCount = env->GetArrayLength(artists);
    for (jsize i = 0; i < artistCount; ++i) {
        if (env->PushLocalFrame(8) != JNI_OK) return;
        names.push_back(value(env, static_cast<jstring>(env->GetObjectArrayElement(artists, i))));
        env->PopLocalFrame(nullptr);
    }
    locked(env, self, [&](auto& radio) { radio.avoid(std::move(ignored), std::move(names), bool(skipBandsIL)); });
}

RADIO_JNI(void, connect)(JNIEnv* env, jobject self, jint interval, jboolean resumed) {
    locked(env, self, [&](auto& radio) { radio.connect(interval, bool(resumed)); });
}

RADIO_JNI(void, history)(JNIEnv* env, jobject self, jbyteArray array) {
    const auto count = env->GetArrayLength(array);
    if (count < 1 || count > 384*1024) return;
    std::vector<uint8_t> bytes(count);
    env->GetByteArrayRegion(array, 0, count, reinterpret_cast<jbyte*>(bytes.data()));
    locked(env, self, [&](auto& radio) { radio.history(bytes); });
}

RADIO_JNI(void, feed)(JNIEnv* env, jobject self, jbyteArray array, jint count) {
    using namespace std::chrono;
    std::array<uint8_t, 8192> input;
    if (count <= 0 || count > int(input.size()) || count > env->GetArrayLength(array)) return;
    env->GetByteArrayRegion(array, 0, count, reinterpret_cast<jbyte*>(input.data()));
    const auto now = duration_cast<milliseconds>(system_clock::now().time_since_epoch()).count();
    locked(env, self, [&](auto& radio) { radio.feed({input.data(), size_t(count)}, now); });
}

RADIO_JNI(void, preRoll)(JNIEnv* env, jobject self, jint durationMs) {
    locked(env, self, [&](auto& radio) { radio.preRoll(durationMs); });
}

RADIO_JNI(void, streamTitle)(JNIEnv* env, jobject self, jstring label, jint behindMs,
                            jint spotMs, jlong spotStartMs) {
    auto title = value(env, label);
    locked(env, self, [&](auto& radio) { radio.streamTitle(std::move(title), behindMs, spotMs, spotStartMs); });
}

RADIO_JNI(jint, render)(JNIEnv* env, jobject self, jshortArray output) {
    std::array<radio::Stereo, 960> pcm;
    const auto count = locked(env, self, [&](auto& radio) { return radio.render(pcm); });
    if (count > 0) env->SetShortArrayRegion(output, 0, count * 2, reinterpret_cast<const jshort*>(pcm.data()));
    return count;
}

RADIO_JNI(void, metadata)(JNIEnv* env, jobject self, jstring artist, jstring title,
                          jstring artwork, jlong start, jlong end) {
    radio::Metadata track{value(env, artist), value(env, title), value(env, artwork), start, end};
    locked(env, self, [&](auto& radio) { radio.metadata(std::move(track)); });
}

// Frames, tempo, energy and gain, or null for a song that will not be played.
// The caller keeps them: decoding a long 96 kHz FLAC takes a phone seconds.
RADIO_JNI(jdoubleArray, measure)(JNIEnv* env, jclass, jstring path, jstring artist, jstring title,
                                 jstring genre, jint year) {
    const auto song = radio::scanSong(value(env, path), {value(env, artist), value(env, title),
        {radio::styleOf(value(env, genre)), year}});
    if (!usable(song)) return nullptr;
    const std::array<jdouble, 4> values{double(song->frames), song->track.vibe.bpm, song->track.vibe.energy, song->gain};
    const auto result = env->NewDoubleArray(values.size());
    if (result) env->SetDoubleArrayRegion(result, 0, values.size(), values.data());
    return result;
}

RADIO_JNI(void, folder)(JNIEnv* env, jobject self, jobjectArray tracks) {
    auto type = env->FindClass("nl/youp/radio/FolderTrack");
    const auto path = env->GetFieldID(type, "path", "Ljava/lang/String;");
    const auto artist = env->GetFieldID(type, "artist", "Ljava/lang/String;");
    const auto title = env->GetFieldID(type, "title", "Ljava/lang/String;");
    const auto genre = env->GetFieldID(type, "genre", "Ljava/lang/String;");
    const auto year = env->GetFieldID(type, "year", "I");
    const auto frames = env->GetFieldID(type, "frames", "J");
    const auto bpm = env->GetFieldID(type, "bpm", "F");
    const auto energy = env->GetFieldID(type, "energy", "F");
    const auto gain = env->GetFieldID(type, "gain", "F");
    // Read the tracks without holding the audio thread's lock. SongReader
    // already owns the open file for the currently playing track.
    std::vector<radio::Song> selected;
    for (int i = 0; i < env->GetArrayLength(tracks); ++i) {
        if (env->PushLocalFrame(20) != JNI_OK) return;
        auto row = env->GetObjectArrayElement(tracks, i);
        const auto text = [&](jfieldID id) { return value(env, static_cast<jstring>(env->GetObjectField(row, id))); };
        auto song = radio::knownSong(text(path), {text(artist), text(title),
            {radio::styleOf(text(genre)), env->GetIntField(row, year), env->GetFloatField(row, bpm),
             env->GetFloatField(row, energy)}}, env->GetLongField(row, frames), env->GetFloatField(row, gain));
        if (song.frames > 0) {
            song.personal = true;
            selected.push_back(std::move(song));
        }
        env->PopLocalFrame(nullptr);
    }
    locked(env, self, [&](auto& radio) { radio.folder(std::move(selected)); });
}

RADIO_JNI(jboolean, register)(JNIEnv* env, jobject self, jstring path, jstring artist, jstring title,
                              jstring genre, jint year, jfloat bpm, jfloat energy, jboolean personal,
                              jlong frames, jfloat gain) {
    radio::Track track{value(env, artist), value(env, title), {radio::styleOf(value(env, genre)), year, bpm, energy}};
    auto song = frames > 0 ? radio::knownSong(value(env, path), std::move(track), frames, gain)
                           : radio::scanSong(value(env, path), std::move(track));
    if (!usable(song) || (!personal && song->track.vibe.style == radio::Style::unknown)) return false;
    song->personal = personal;
    locked(env, self, [&](auto& radio) { radio.add(std::move(*song)); });
    return true;
}

RADIO_JNI(jobjectArray, heard)(JNIEnv* env, jobject self) {
    const auto paths = locked(env, self, [](auto& radio) { return radio.heard(); });
    const auto result = env->NewObjectArray(paths.size(), env->FindClass("java/lang/String"), nullptr);
    for (size_t i = 0; i < paths.size(); ++i) {
        if (env->PushLocalFrame(8) != JNI_OK) return nullptr;
        env->SetObjectArrayElement(result, i, display(env, paths[i]));
        env->PopLocalFrame(nullptr);
    }
    return result;
}

RADIO_JNI(void, remember)(JNIEnv* env, jobject self, jobjectArray list) {
    std::vector<std::string> paths;
    for (jsize i = 0; i < env->GetArrayLength(list); ++i) {
        if (env->PushLocalFrame(8) != JNI_OK) return;
        paths.push_back(value(env, static_cast<jstring>(env->GetObjectArrayElement(list, i))));
        env->PopLocalFrame(nullptr);
    }
    locked(env, self, [&](auto& radio) { radio.remember(paths); });
}

RADIO_JNI(void, skip)(JNIEnv* env, jobject self) {
    locked(env, self, [](auto& radio) { radio.skip(); });
}

RADIO_JNI(void, live)(JNIEnv* env, jobject self) {
    locked(env, self, [](auto& radio) { radio.live(); });
}

// Keep UTF-8 conversion outside the audio lock. The indices refer to the
// caller's exact selection, without keeping any Java references in the DSP.
RADIO_JNI(jintArray, rank)(JNIEnv* env, jobject self, jobjectArray choices) {
    auto type = env->FindClass("nl/youp/radio/SpotifyChoice");
    static const auto artist = env->GetFieldID(type, "artist", "Ljava/lang/String;");
    static const auto title = env->GetFieldID(type, "title", "Ljava/lang/String;");
    static const auto duration = env->GetFieldID(type, "durationMs", "I");
    static const auto bpm = env->GetFieldID(type, "bpm", "I");
    static const auto style = env->GetFieldID(type, "style", "Ljava/lang/String;");
    static const auto era = env->GetFieldID(type, "era", "I");
    static const auto energy = env->GetFieldID(type, "energy", "F");
    const auto count = env->GetArrayLength(choices);
    std::vector<radio::Candidate> songs;
    songs.reserve(count);
    for (jsize i = 0; i < count; ++i) {
        if (env->PushLocalFrame(16) != JNI_OK) return nullptr;
        const auto row = env->GetObjectArrayElement(choices, i);
        const auto field = [&](jfieldID name) {
            return value(env, static_cast<jstring>(env->GetObjectField(row, name)));
        };
        songs.push_back({field(artist), field(title), env->GetIntField(row, duration),
            {radio::styleOf(field(style)), env->GetIntField(row, era), float(env->GetIntField(row, bpm)),
             env->GetFloatField(row, energy)}});
        env->PopLocalFrame(nullptr);
    }
    const auto ranked = locked(env, self, [&](auto& radio) { return radio.rank(songs); });
    const auto out = env->NewIntArray(jsize(ranked.order.size()));
    if (out && !ranked.order.empty())
        env->SetIntArrayRegion(out, 0, jsize(ranked.order.size()), ranked.order.data());
    return out;
}

// Debug instrumentation needs the exact decoded sample, not the display delay
// or the number of compressed bytes buffered by the MP3 decoder.
RADIO_JNI(jlong, lastReturnFrame)(JNIEnv* env, jobject self) {
    auto* p = player(env, self);
    std::scoped_lock lock(p->mutex);
    return p->lastReturn;
}

RADIO_JNI(jint, targetMs)(JNIEnv* env, jobject self) {
    return locked(env, self, [](auto& radio) { return radio.rank({}).targetMs; });
}

RADIO_JNI(void, useExternal)(JNIEnv* env, jobject self, jboolean available) {
    locked(env, self, [&](auto& radio) { radio.external(available); });
}

RADIO_JNI(jint, externalRequest)(JNIEnv* env, jobject self) {
    const auto source = locked(env, self, [](auto& radio) { return radio.external(); });
    return source.state == radio::External::State::requested ? source.request : 0;
}

RADIO_JNI(jboolean, externalEnough)(JNIEnv* env, jobject self, jint id) {
    const auto source = locked(env, self, [](auto& radio) { return radio.external(); });
    return source.request == id && source.enough;
}

RADIO_JNI(jboolean, externalStarted)(JNIEnv* env, jobject self, jint id) {
    return locked(env, self, [&](auto& radio) { return radio.externalStarted(id); });
}

RADIO_JNI(jboolean, canReplace)(JNIEnv* env, jobject self, jint id) {
    return locked(env, self, [&](auto& radio) {
        const auto source = radio.external();
        if (source.request != id || source.state != radio::External::State::playing) return false;
        // Stop the pending fade before the controller looks up another song.
        radio.externalRemaining(id, -1);
        return true;
    });
}

RADIO_JNI(void, externalRemaining)(JNIEnv* env, jobject self, jint id, jint ms) {
    locked(env, self, [&](auto& radio) { radio.externalRemaining(id, ms); });
}

RADIO_JNI(void, externalEnded)(JNIEnv* env, jobject self, jint id) {
    locked(env, self, [&](auto& radio) { radio.externalEnded(id); });
}

RADIO_JNI(void, externalFailed)(JNIEnv* env, jobject self, jint id) {
    locked(env, self, [&](auto& radio) { radio.externalFailed(id); });
}

RADIO_JNI(jobject, snapshot)(JNIEnv* env, jobject self) {
    const auto state = locked(env, self, [](auto& radio) { return radio.snapshot(); });
    const auto type = env->FindClass("nl/youp/radio/NowPlaying");
    static const auto init = env->GetMethodID(type, "<init>",
        "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;IIIIIZZZZ)V");
    return env->NewObject(type, init, display(env, state.artist), display(env, state.title),
        display(env, state.artwork), display(env, state.status), state.delayMs,
        state.bufferedMs, state.elapsedMs, state.durationMs, state.librarySize, state.filler, state.pendingLive, state.buffering, state.external);
}
