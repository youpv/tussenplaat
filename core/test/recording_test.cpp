#include "recording.hpp"

#include <cstring>

int main(int argc, char** argv) {
    CHECK(argc == 2);
    const std::string dir = argv[1];
    fixtures::Recording source(dir);
    std::ifstream raw(dir + "/npo2.mp3", std::ios::binary);
    radio::Icy icy(fixtures::Recording::interval);
    int64_t bytes = 0;
    int titles = 0, songs = 0;
    std::array<char, 8192> reference{};
    const auto first = source.clock();
    while (source.remaining()) {
        source.deliver(4967, [&](radio::Bytes wire, int64_t time, bool end) {
            icy.feed(wire, [&](radio::Bytes payload) {
                raw.read(reference.data(), payload.size());
                CHECK(raw.gcount() == int64_t(payload.size()));
                CHECK(!std::memcmp(reference.data(), payload.data(), payload.size()));
                bytes += payload.size();
            }, [&](const std::string& value) {
                if (titles == 0) CHECK(value == "Annie Lennox - Why" && bytes == 64000);
                ++titles;
            });
            CHECK(time == first + bytes / 24);
            CHECK(end == (source.remaining() == 0));
        }, [&](const radio::Metadata& entry) {
            CHECK(!entry.title.empty() && !entry.artist.empty() && entry.startMs > 0);
            ++songs;
        });
    }
    CHECK(2 * bytes == source.frames());
    CHECK(titles && songs);
    std::cout << bytes << " bytes identical, " << titles << " ICY changes, " << songs << " playlist entries\n";
}
