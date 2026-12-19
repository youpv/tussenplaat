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

build/fingerprints: core/test/fingerprints.cpp core/test/fixtures.hpp build/audio.o build/spectrum.o build/song_reader.o
	$(CXX) $(CXXFLAGS) $< build/audio.o build/spectrum.o build/song_reader.o -o $@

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

.PHONY: replay-stations
replay-stations: build/stations_test replay-radio10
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
