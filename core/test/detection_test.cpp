#include "benchmark.hpp"

using namespace radio;

namespace {

void campaignCheck(const std::vector<benchmark::Measurement>& input) {
    // Repeat the affected broadcast with just the campaign signatures withheld.
    // Also replay its real signals with no subsequent Ster block.
    const auto spot = benchmark::labels("campaign").front();
    Breaks without, standalone;
    auto control = detectorFor("npo2", without);
    auto single = detectorFor("npo2", standalone);
    for (auto [signal, programme] : input) {
        if (signal.time < spot.begin - 10*rate) continue;
        if (signal.time > spot.end + 8*rate) break;
        if (signal.cue != Cue::campaign && signal.cue != Cue::campaignEnd)
            control->observe(signal, programme);
        if (signal.time <= spot.end || signal.cue == Cue::speech)
            single->observe(signal, programme);
    }
    const auto* late = without.next(spot.begin, {});
    CHECK(late && late->begin - spot.begin == 31574LL * rate/1000);
    const auto* alone = standalone.next(spot.begin, {});
    CHECK(alone && alone->begin <= spot.begin && spot.begin - alone->begin < rate/4);
    CHECK(alone->end >= spot.end && alone->end - spot.end < rate/4);
    std::cout << "Without campaign signature: " << benchmark::seconds(late->begin - spot.begin)
              << " s until Ster. Campaign alone: end within 250 ms.\n";
}

} // namespace

int main() {
    Breaks timeline;
    auto detector = detectorFor("npo2", timeline);
    auto input = benchmark::signals();
    for (auto [signal, programme] : input) detector->observe(signal, programme);
    benchmark::Intervals ads, news, talk;
    const auto end = input.back().signal.time;
    for (const auto& entry : timeline.entries()) {
        auto& spans = entry.type == Content::ad ? ads : entry.type == Content::news ? news : talk;
        if (entry.end <= entry.begin) continue;
        spans.push_back({entry.begin, std::min(entry.end, end)});
        if (entry.type != Content::talk)
            std::cout << (entry.type == Content::ad ? "STER " : "NOS  ") << std::fixed << std::setprecision(3)
                      << benchmark::seconds(entry.begin) << " .. " << benchmark::seconds(spans.back().end) << " s\n";
    }
    benchmark::report(ads, end);
    const auto nos = benchmark::labels("news");
    const auto dj = benchmark::labels("dj");
    const auto newsRecall = double(benchmark::overlap(news,nos)) / benchmark::length(nos);
    const auto talkRecall = double(benchmark::overlap(talk,dj)) / benchmark::length(dj);
    std::cout << "Optional news recall " << newsRecall*100 << "%, "
              << benchmark::seconds(benchmark::overlap(news,dj)) << " s of presentation included. "
              << "Presentation recall " << talkRecall*100 << "%, "
              << benchmark::seconds(benchmark::overlap(talk,nos)) << " s of news included\n";
    CHECK(newsRecall >= .90 && talkRecall >= .65);
    CHECK(benchmark::overlap(talk, news) == 0);
    CHECK(benchmark::overlap(talk, nos) < benchmark::length(nos)*.05);
    campaignCheck(input);
}
