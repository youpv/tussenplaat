#include "output.hpp"
#include "recording.hpp"

using namespace radio;

int main(int argc, char** argv) {
    if (argc != 2) return 2;
    fixtures::Recording source(argv[1]);
    benchmark::Audit check({{}, std::string(argv[1]) + "/npo2.mp3", source.frames(), 1}, true);
    Engine player("npo2", [&](const Rendered& data){check.observe(data);});
    player.connect(source.interval);
    for (auto song : fixtures::library()) player.add(std::move(song));

    std::array<Stereo,960> pcm;
    bool started = false;
    int underflows = 0;
    // Checked against the audible programme, including conflicting API and
    // ICY titles. Sample the listener's cursor, which can trail the network.
    struct Expected { Frame at; const char* title; };
    const Expected checks[] = {{8378LL*rate, "Stop The Wedding!"}, {8690LL*rate, "Disappear"},
        {8812LL*rate, ""}, {9105LL*rate, "Guaranteed"}, {9520LL*rate, "Everywhere"}};
    size_t index = 0;
    while (source.remaining()) {
        // 20 ms of on-air time pass for every 20 ms requested by AudioTrack.
        source.push(player,source.bytesPerSecond / 50);
        auto n = player.render(pcm);
        if (started && n != int(pcm.size())) ++underflows;
        if (n) started = true;
        if (index < std::size(checks) && check.radioPosition() >= checks[index].at) {
            const auto heard = player.snapshot();
            std::cout << "  at " << benchmark::seconds(checks[index].at) << "s: "
                      << heard.artist << " / " << heard.title << '\n';
            CHECK(heard.title == checks[index].title && !heard.filler);
            ++index;
        }
    }
    check.check();
    benchmark::report(check.skipped, check.radioPosition());
    std::cout << "Raw PCM: " << check.cleanFrames << " radio frames identical, "
              << check.completed << "/" << check.started << " complete songs, "
              << check.returns << " crossfades to radio, " << underflows << " underflows, "
              << player.snapshot().delayMs << " ms behind protected live edge\n";
    CHECK(check.started > 0 && check.returns > 0 && underflows == 0);
    CHECK(check.radioPosition() > benchmark::labels("ad").back().end);
}
