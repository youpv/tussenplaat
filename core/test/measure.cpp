#include "broadcast.hpp"
#include "features.hpp"
#include "recording.hpp"
#include "timeshift.hpp"

#include <algorithm>
#include <iostream>

using namespace radio;

int main(int argc, char** argv) {
    if (argc != 2) return 2;
    fixtures::Recording recording(argv[1]);
    const int64_t start = recording.clock();
    TimeShift stream;
    stream.connect(recording.interval);
    Broadcast info("NPO Radio 2");
    Features measurements(npo2Signatures());
    std::cout << "end_cs\tcue\tmilli\tprogramme\n";
    auto observe = [&](Signal s) {
        auto programme = info.at(s.time, start + s.time * 1000 / rate);
        std::cout << s.time / (rate/100) << '\t' << cueNames[static_cast<int>(s.cue)] << '\t'
                  << s.score << '\t' << programme.speechSlot << '\n';
    };
    while (recording.remaining()) {
        recording.deliver(8192,
            [&](Bytes bytes, int64_t, bool end) {
                stream.feed(bytes, [&](Frame, Audio data) {
                    measurements.feed(data, observe);
                }, [&](Frame at, std::string title) {
                    info.title(at, std::move(title), start + at * 1000 / rate);
                }, end);
                stream.discardBefore(stream.head());
                info.discardBefore(stream.head());
            }, [&](const Metadata& song) { info.playlist(song); });
    }
    CHECK(stream.head() == recording.frames());
}
