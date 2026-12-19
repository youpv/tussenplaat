#include "output.hpp"
#include "recording.hpp"

using namespace radio;

int main(int argc, char** argv) {
    const bool skipShow = argc == 3 && std::string_view(argv[2]) == "--skip-spijkers";
    if (argc != 2 && !skipShow) return 2;
    fixtures::Recording source(argv[1]);
    benchmark::Audit check({{}, std::string(argv[1]) + "/npo2.mp3", source.frames(), 1}, true);
    Engine player("npo2", [&](const Rendered& data){check.observe(data);});
    player.connect(source.interval);
    // From the NPO programme guide on 19 December 2026, 12:00–14:00 CET.
    const Show show{"Spijkers Met Koppen", 1797678000000, 1797685200000};
    const Frame begin = (show.startMs-source.clock())*rate/1000;
    const Frame end = (show.endMs-source.clock())*rate/1000;
    if (skipShow) player.programmes({show});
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
    if (skipShow) {
        CHECK(check.radioPosition() > end + 5*rate);
        const auto programme = benchmark::Intervals{{begin,end}};
        const auto covered = benchmark::overlap(check.skipped, programme);
        const auto ads = benchmark::labels("ad");
        CHECK(benchmark::length(ads) == benchmark::overlap(check.skipped, ads));
        CHECK(covered == end-begin);
        // The first presenter came in just before the nominal start.
        const auto opening = benchmark::crop(benchmark::labels("dj"), begin-6*rate, begin);
        CHECK(benchmark::length(opening) > 0);
        CHECK(benchmark::overlap(check.skipped, opening) == benchmark::length(opening));
        const auto omitted = benchmark::crop(check.skipped, begin, end);
        CHECK(omitted.size() == 1);
        const auto hello = benchmark::crop(benchmark::labels("dj"), end, end+60*rate);
        CHECK(hello.size() == 1 && benchmark::overlap(check.skipped, hello) == 0);
        const auto exit = benchmark::crop(check.skipped, end, hello.front().begin);
        CHECK(exit.size() == 1);
        const Frame margin = hello.front().begin-exit.front().end-rate*3/2;
        CHECK(margin > 0);
        std::cout << "First presenter after show: " << benchmark::seconds(benchmark::length(hello))
                  << " s preserved, return fade complete " << benchmark::seconds(margin)
                  << " s before the greeting\n";
        std::cout << show.name << ": " << benchmark::seconds(covered)
                  << " s omitted, including music, news and all intervening ads, one return\n";
    } else {
        benchmark::report(check.skipped, check.radioPosition());
    }
    std::cout << "Raw PCM: " << check.cleanFrames << " radio frames identical, "
              << check.completed << "/" << check.started << " complete songs, "
              << check.returns << " crossfades to radio, " << underflows << " underflows, "
              << player.snapshot().delayMs << " ms behind protected live edge\n";
    CHECK(check.started > 0 && check.returns > 0 && underflows == 0);
    CHECK(check.radioPosition() > benchmark::labels("ad").back().end);
}
