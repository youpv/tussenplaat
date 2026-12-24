CXXFLAGS ?= -O2 -g
CXXFLAGS += -std=c++20 -Wall -Wextra -Wpedantic -Icore/src -Icore/test
CORE = $(patsubst core/src/%.cpp,build/%.o,$(wildcard core/src/*.cpp))

.PHONY: test android clean
test: build/audio_test build/music_test build/detection_test build/vibe_test build/playout_test build/external_test build/join_test build/select_test build/stations_test
	./build/audio_test assets/music/*.mp3
	./build/music_test assets/music/*.mp3
	./build/detection_test
	./build/join_test
	./build/vibe_test
	./build/playout_test
	./build/external_test
	./build/select_test
	./build/stations_test

android:
	cd android && ./gradlew --no-daemon -Pandroid.builder.sdkDownload=false :app:assembleDebug :app:testDebugUnitTest :app:lintDebug

# The downloads for a GitHub release. The signing key is not part of the repository.
.PHONY: release
release: web
	cd android && ./gradlew --no-daemon -Pandroid.builder.sdkDownload=false :app:assembleRelease :app:testDebugUnitTest :app:lintDebug
	@mkdir -p build/release
	cp android/app/build/outputs/apk/release/app-release.apk build/release/Tussenplaat.apk
	cp build/Radio.html build/release/Tussenplaat.html
	cd build/release && sha256sum Tussenplaat.apk > Tussenplaat.apk.sha256 && sha256sum Tussenplaat.html > Tussenplaat.html.sha256

build/%_test: core/test/%_test.cpp $(CORE) core/test/test.hpp
	$(CXX) $(CXXFLAGS) $< $(CORE) -o $@

build/%.o: core/src/%.cpp
	@mkdir -p $(@D)
	$(CXX) $(CXXFLAGS) -MMD -MP -c $< -o $@

.SECONDARY: $(CORE)
-include $(CORE:.o=.d)

clean:
	rm -rf build

build/profile: core/test/profile.cpp $(CORE)
	$(CXX) $(CXXFLAGS) $< $(CORE) -o $@

build/recording_test: core/test/recording.hpp core/test/fixtures.hpp

build/fingerprints: core/test/fingerprints.cpp core/test/fixtures.hpp build/audio.o build/spectrum.o build/song_reader.o build/song_decoder.o
	$(CXX) $(CXXFLAGS) $< build/audio.o build/spectrum.o build/song_reader.o build/song_decoder.o -o $@

.PHONY: fingerprints
fingerprints: build/fingerprints
	./build/fingerprints captures/replay/npo2.mp3 captures/live/538-00.mp3 > build/npo2.inc
	cp build/npo2.inc core/src/npo2.inc

build/measure: core/test/measure.cpp core/test/recording.hpp core/test/fixtures.hpp $(CORE)
	$(CXX) $(CXXFLAGS) $< $(CORE) -o $@

build/detection_test: core/test/benchmark.hpp core/test/fixtures.hpp

build/join_test: core/test/benchmark.hpp core/test/fixtures.hpp

build/vibe_test: core/test/benchmark.hpp core/test/fixtures.hpp

build/select_test: core/test/benchmark.hpp core/test/fixtures.hpp

build/stations_test: core/test/fixtures.hpp

build/playout_test: core/test/output.hpp core/test/benchmark.hpp core/test/fixtures.hpp

build/external_test: core/test/output.hpp core/test/benchmark.hpp core/test/fixtures.hpp

build/replay: core/test/replay.cpp core/test/output.hpp core/test/benchmark.hpp core/test/recording.hpp core/test/fixtures.hpp $(CORE)
	$(CXX) $(CXXFLAGS) $< $(CORE) -o $@

.PHONY: replay verify-capture replay-joins replay-show
replay-show: build/replay
	./build/replay captures/replay --skip-spijkers

replay-joins: build/join_test
	./build/join_test captures/replay/npo2.mp3 captures/live/npo2sb-00.mp3 451913

replay: build/replay build/recording_test
	./build/recording_test captures/replay
	./build/replay captures/replay

RADIO10 = captures/stations/radio10-replay.mp3
.PHONY: replay-radio10
replay-radio10: build/stations_test build/fingerprints
	echo '7cbfd227f759037440bce20ce2aad2eac017acbbef148e4bf6b12d76241dbdd6  $(RADIO10)' | sha256sum -c -
	./build/fingerprints $(RADIO10) $(RADIO10) docs/data/radio10-acoustics.tsv > build/radio10.inc
	cmp build/radio10.inc core/src/radio10.inc
	./build/stations_test radio10

SKY = captures/2026-12-19/sky-00.mp3
.PHONY: replay-sky
replay-sky: build/stations_test build/fingerprints
	sha256sum -c docs/data/triton.sha256
	./build/fingerprints $(SKY) $(SKY) docs/data/sky-acoustics.tsv > build/sky.inc
	cmp build/sky.inc core/src/sky.inc
	./build/stations_test sky

.PHONY: replay-stations
replay-stations: build/stations_test replay-radio10 replay-sky
	sha256sum -c docs/data/stations.sha256
	./build/stations_test manual

# These checks need the privately held audio. make test only needs the published measurements.
verify-capture: build/fingerprints build/measure build/profile
	sha256sum -c docs/data/comparison.sha256
	cmp captures/replay/events.tsv docs/data/events.tsv
	python3 -c 'import json; print(json.load(open("docs/data/capture.json"))["sha256"], " captures/replay/npo2.mp3")' | sha256sum -c -
	./build/fingerprints captures/replay/npo2.mp3 captures/live/538-00.mp3 > build/npo2.inc
	cmp build/npo2.inc core/src/npo2.inc
	./build/measure captures/replay > build/signals.tsv
	cmp build/signals.tsv docs/data/signals.tsv
	python3 tools/history.py --check-tempo --out build/history.tsv
	cmp build/history.tsv docs/data/history.tsv

# Portable browser build. Only the producer needs the NDK. Listening requires
# a browser with WebAssembly and Web Audio on Windows or Linux.
WEB_CORE = $(patsubst core/src/%.cpp,build/wasm/%.o,$(wildcard core/src/*.cpp))
WEB_OBJECTS = $(WEB_CORE) build/wasm/bridge.o build/wasm/runtime.o

build/wasm/%.o: core/src/%.cpp desktop/wasm/compile.sh
	@mkdir -p $(@D)
	sh desktop/wasm/compile.sh -MMD -MP -c $< -o $@

build/wasm/%.o: desktop/wasm/%.cpp desktop/wasm/compile.sh
	@mkdir -p $(@D)
	sh desktop/wasm/compile.sh -MMD -MP -c $< -o $@

-include $(WEB_OBJECTS:.o=.d)

build/web/radio.wasm: $(WEB_OBJECTS)
	@mkdir -p $(@D)
	sh desktop/wasm/compile.sh -Wl,--no-entry,--export-memory,--allow-undefined,--strip-all,--max-memory=268435456,-z,stack-size=1048576 $(WEB_OBJECTS) -o $@

build/web/library.json: build/web/radio.wasm desktop/catalogue.mjs desktop/site/engine.js assets/music/catalog.tsv $(wildcard assets/music/*.mp3)
	node desktop/catalogue.mjs

.PHONY: replay-web
replay-web: build/web/library.json
	sha256sum -c docs/data/radio10-night.sha256
	node desktop/tests/replay.mjs
	node desktop/tests/replay.mjs --show
	node desktop/tests/music-titles.mjs
	sha256sum -c docs/data/triton.sha256
	node desktop/tests/triton.mjs

.PHONY: web web-test
web: build/Radio.html build/web/index.html

build/Radio.html build/web/index.html &: build/web/library.json desktop/build.mjs $(wildcard desktop/site/*) android/app/src/main/res/values/programmes.xml assets/music/spotify.tsv assets/music/CREDITS.txt core/vendor/minimp3/LICENSE core/vendor/dr_libs/LICENSE
	node desktop/build.mjs

web-test: web
	node --test desktop/tests/*.test.mjs
	NODE_PATH="$${NODE_PATH:-$$HOME/.cache/ui-qa/node_modules}" node desktop/tests/browser.cjs

# A silent stand-in for the Spotify app on a private session bus.
.PHONY: spotify-test
spotify-test: web
	NODE_PATH="$${NODE_PATH:-$$HOME/.cache/ui-qa/node_modules}" dbus-run-session --config-file=desktop/tests/bus.conf -- node desktop/tests/spotify.cjs

.PHONY: receiver-test
receiver-test:
	python3 tools/receiver_check.py

# The private capture is optional. Run the APK's Kotlin → JNI boundary on
# Linux with the exact same sources and without installing anything on a phone.
HOST_JDK ?= $(shell dirname $$(dirname $$(readlink -f $$(command -v javac))))
HOST_CPP := $(patsubst build/%.o,build/jvm/%.o,$(CORE))
build/jvm/%.o: core/src/%.cpp
	@mkdir -p $(@D)
	$(CXX) $(CXXFLAGS) -fPIC -MMD -MP -c $< -o $@

-include $(HOST_CPP:.o=.d)

build/jvm/libradio.so: $(HOST_CPP) android/app/src/main/cpp/bridge.cpp core/src/engine.hpp
	$(CXX) $(CXXFLAGS) -shared -fPIC -I$(HOST_JDK)/include -I$(HOST_JDK)/include/linux $(HOST_CPP) android/app/src/main/cpp/bridge.cpp -o $@

.PHONY: replay-android
replay-android: build/jvm/libradio.so
	test -s captures/replay/npo2.mp3
	test -s captures/stations/sky-start/sky-00.mp3
	test -s captures/stations/sky-1300-b/sky-00.mp3
	cd android && LD_LIBRARY_PATH="$(CURDIR)/build/jvm$${LD_LIBRARY_PATH:+:$$LD_LIBRARY_PATH}" ./gradlew --no-daemon --offline -Pandroid.builder.sdkDownload=false -PradioReplay :app:testDebugUnitTest --rerun --tests nl.youp.radio.NativeReplayTest
	@grep 'NPO replay' android/app/build/test-results/testDebugUnitTest/TEST-nl.youp.radio.NativeReplayTest.xml
