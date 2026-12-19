#pragma once

#include "music.hpp"
#include "test.hpp"
#include <fstream>
#include <sstream>

namespace fixtures {

using Row = std::vector<std::string>;

inline std::vector<Row> readTable(const std::string& path, size_t columns = 0) {
    std::ifstream file(path);
    CHECK(file);
    std::vector<Row> table;
    std::string line;
    while (std::getline(file, line)) {
        if (line.empty() || line[0] == '#') continue;
        std::istringstream input(line);
        std::string field;
        Row row;
        while (std::getline(input, field, '\t')) row.push_back(std::move(field));
        CHECK(!columns || row.size() == columns);
        table.push_back(std::move(row));
    }
    CHECK(!table.empty());
    return table;
}

inline std::vector<radio::Song> library() {
    std::vector<radio::Song> songs;
    for (const auto& row : readTable("assets/music/catalog.tsv", 7)) {
        if (row[0] == "file") continue;
        auto song = radio::scanSong("assets/music/" + row[0],
            {row[1], row[2], {radio::styleOf(row[3]), std::stoi(row[4]), std::stof(row[5]), std::stof(row[6])}});
        CHECK(song && song->track.vibe.style != radio::Style::unknown);
        songs.push_back(std::move(*song));
    }
    CHECK(!songs.empty());
    return songs;
}

inline std::deque<radio::Track> history(const std::string& group) {
    std::deque<radio::Track> songs;
    for (const auto& row : readTable("docs/data/history.tsv", 7)) {
        if (row[0] != group) continue;
        auto profile = radio::trackProfile(row[2], row[3]);
        if (!row[4].empty()) profile.bpm = std::stof(row[4]);
        if (!row[5].empty()) profile.energy = std::stof(row[5]);
        songs.push_back({row[2], row[3], profile});
    }
    CHECK(!songs.empty());
    return songs;
}

} // namespace fixtures
