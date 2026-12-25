#pragma once

#include "breaks.hpp"
#include "fixtures.hpp"
#include <algorithm>
#include <cmath>
#include <iomanip>
#include <iostream>

namespace benchmark {
using namespace radio;

struct Interval {
    Frame begin, end;
};
using Intervals = std::vector<Interval>;

inline auto labels(std::string_view type) {
    Intervals selected;
    for (const auto& row : fixtures::readTable("docs/data/annotations.tsv", 5))
        if (row[2] == type)
            selected.push_back({std::llround(std::stod(row[0])*rate), std::llround(std::stod(row[1])*rate)});
    CHECK(!selected.empty());
    return selected;
}

inline Frame length(const Intervals& parts) {
    Frame duration = 0;
    for (auto part : parts) duration += part.end - part.begin;
    return duration;
}

inline Frame intersection(Interval a, Interval b) {
    return std::max<Frame>(0, std::min(a.end,b.end) - std::max(a.begin,b.begin));
}

inline Frame overlap(const Intervals& a, const Intervals& b) {
    Frame n = 0;
    for (auto i : a)
        for (auto j : b) n += intersection(i, j);
    return n;
}

inline Intervals crop(const Intervals& sections, Frame start, Frame end) {
    Intervals clipped;
    for (auto part : sections) {
        if (part.end > start && part.begin < end)
            clipped.push_back({std::max(start,part.begin),std::min(end,part.end)});
    }
    return clipped;
}

inline double seconds(Frame n) { return double(n)/rate; }

struct Metrics {
    Frame duration = 0, predicted = 0, hits = 0, missed = 0, dj = 0, lost = 0, newsLost = 0;
    int blocks = 0, detections = 0, correct = 0, found = 0;
};

inline Metrics evaluate(const Intervals& predictions, Frame first, Frame last, std::string name) {
    auto ads = crop(labels("ad"), first, last);
    auto talks = crop(labels("dj"), first, last);
    auto news = crop(labels("news"), first, last);
    auto detected = crop(predictions, first, last);
    Metrics m;
    m.duration = length(ads);
    m.predicted = length(detected);
    m.hits = overlap(ads, detected);
    m.missed = m.duration - m.hits;
    m.dj = length(talks);
    m.lost = overlap(talks, detected);
    m.newsLost = overlap(news, detected);
    m.blocks = int(ads.size());
    m.detections = int(detected.size());
    // Each event requires at least half the reference duration and a unique match.
    std::vector<bool> used(detected.size());
    for (auto ad : ads) {
        for (size_t j = 0; j < detected.size(); ++j) {
            if (used[j] || 2*intersection(ad, detected[j]) < ad.end-ad.begin) continue;
            used[j] = true;
            ++m.correct;
            ++m.found;
            break;
        }
    }
    auto pct = [](Frame x, Frame n) {
        if (!n) return std::string("n/a");
        std::ostringstream result;
        result << std::fixed << std::setprecision(3) << 100.*x/n << '%';
        return result.str();
    };
    std::cout << std::fixed << std::setprecision(3) << name
        << "  events " << m.found << "/" << m.blocks << " true, " << m.detections-m.correct
        << " false  event precision=" << pct(m.correct,m.detections) << " recall=" << pct(m.found,m.blocks)
        << "  time precision=" << pct(m.hits,m.predicted) << " recall=" << pct(m.hits,m.duration)
        << "  DJ=" << seconds(m.lost) << "/" << seconds(m.dj) << "s (" << pct(m.lost,m.dj) << ")"
        << "  news_lost=" << seconds(m.newsLost) << "s  ad_leakage=" << seconds(m.missed)
        << "/" << seconds(m.duration) << "s\n";
    return m;
}

inline Cue cue(const std::string& value) {
    auto it = std::find(cueNames.begin(), cueNames.end(), value);
    CHECK(it != cueNames.end());
    return Cue(it - cueNames.begin());
}

struct Measurement {
    Signal signal;
    bool programme;
};

inline std::vector<Measurement> signals(const std::string& file = "docs/data/signals.tsv") {
    std::vector<Measurement> data;
    for (const auto& row : fixtures::readTable(file, 4)) {
        if (row[0] == "end_cs") continue;
        data.push_back({{std::stoll(row[0])*(rate/100), cue(row[1]), std::stoi(row[2])}, row[3]=="1"});
    }
    CHECK(!data.empty());
    return data;
}

inline void report(const Intervals& predictions, Frame last) {
    constexpr Frame calibration = 7200LL*rate;
    // 11:51:08 local time, after both the campaign detector and the
    // Android startup change were committed, before the next break.
    constexpr Frame regression = 12900LL*rate;
    evaluate(predictions, 0, calibration, "Calibration");
    if (last > calibration + rate*60)
        evaluate(predictions, calibration, std::min(last,regression), "Regression");
    if (last > regression) evaluate(predictions, regression, last, "Later broadcast");
    const auto m = evaluate(predictions, 0, last, "All");
    CHECK(m.found == m.blocks && m.correct == m.detections);
    CHECK(m.lost == 0 && m.newsLost == 0 && m.missed == 0);
    CHECK(m.predicted * .95 <= m.hits);
}
} // namespace benchmark
