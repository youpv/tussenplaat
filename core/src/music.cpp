#include "music.hpp"
#include "song_decoder.hpp"

#include <algorithm>
#include <array>
#include <cmath>
#include <limits>
#include <unordered_map>

namespace radio {

std::string key(std::string_view text) {
    std::string result;
    for (unsigned char c : text) {
        if (c >= 'A' && c <= 'Z') c += 'a' - 'A';
        if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c >= 128)
            result += static_cast<char>(c);
    }
    return result;
}

Style styleOf(std::string_view genre) {
    const auto tag = key(genre);
    const auto has = [&](const char* part) { return tag.find(part) != std::string::npos; };
    if (has("hardcore") || has("hardstyle") || has("gabber") || has("metal") ||
        has("techno") || has("dubstep") || has("drumandbass") || has("speedcore") ||
        has("rave") || has("trance") || has("edm") || tag == "129")
        return Style::excluded;
    if (has("acoustic") || has("folk") || has("country") || has("songwriter")) return Style::acoustic;
    if (has("funk") || has("disco")) return Style::funk;
    if (has("soul") || has("rb") || has("blues") || has("jazz")) return Style::soul;
    if (has("rock") || has("alternative") || has("indie") || tag == "17") return Style::rock;
    if (has("pop") || has("easylistening") || tag == "13") return Style::pop;
    return Style::unknown;
}

std::optional<Vibe> stationVibe(std::string_view station) {
    const auto name = key(station);
    // Evergreens of the sixties to eighties, the hits of the eighties and
    // nineties, and calm instrumental music for the classical station.
    if (name.ends_with("radio5")) return Vibe{Style::pop, 1975, 108, .52f};
    if (name.ends_with("radio10")) return Vibe{Style::pop, 1988, 114, .60f};
    if (name == "skyradio" || name == "sky") return Vibe{Style::pop, 2004, 105, .50f};
    if (name.find("klassiek") != std::string::npos) return Vibe{Style::acoustic, 0, 88, .30f};
    return {};
}

bool classical(std::string_view artist, std::string_view title) {
    // Whole words only: "bach" must not match Bacharach, nor "ravel" Travel.
    static constexpr std::string_view names[] = {
        "bach", "mozart", "beethoven", "chopin", "vivaldi", "handel", "händel", "haendel", "schubert",
        "brahms", "tchaikovsky", "tsjaikovski", "debussy", "satie", "haydn", "mahler", "dvorak", "dvořák",
        "liszt", "mendelssohn", "schumann", "verdi", "puccini", "rachmaninoff", "rachmaninov", "ravel",
        "grieg", "sibelius", "wagner", "strauss", "pärt", "einaudi", "elgar", "fauré", "faure", "purcell",
        "monteverdi", "telemann", "shostakovich", "sjostakovitsj", "prokofiev", "stravinsky", "bruckner",
        "rossini", "bizet", "albinoni", "pachelbel", "saëns", "saens", "scarlatti", "paganini", "berlioz"};
    static constexpr std::string_view ensembles[] = {
        "orchestra", "orkest", "philharmonic", "philharmonisch", "philharmoniker", "symphoniker",
        "symphony", "symfonie", "quartet", "kwartet", "concertgebouw", "sinfonietta", "kamerkoor",
        "concerto", "sonata", "sonate", "bwv", "requiem", "adagio", "allegro", "andante", "cantata",
        "cantate", "nocturne", "variations"};
    const auto has = [](std::string_view text, std::span<const std::string_view> words) {
        std::string word;
        for (size_t i = 0; i <= text.size(); ++i) {
            unsigned char c = i < text.size() ? text[i] : ' ';
            if (c >= 'A' && c <= 'Z') c += 'a' - 'A';
            if ((c >= 'a' && c <= 'z') || c >= 128) { word += char(c); continue; }
            if (std::find(words.begin(), words.end(), word) != words.end()) return true;
            word.clear();
        }
        return false;
    };
    return has(artist, names) || has(title, names) || has(artist, ensembles) || has(title, ensembles);
}

Vibe trackProfile(std::string_view artist, std::string_view title) {
    // Broad style periods, not discography dates. Observed tempo/energy override these priors.
    static const std::unordered_map<std::string, Vibe> artists = [] {
        std::unordered_map<std::string, Vibe> rows;
        const auto group = [&](Vibe v, std::initializer_list<const char*> names) {
            for (auto name : names) rows.emplace(key(name), v);
        };
        group({Style::rock, 1975, 107, .64f}, {
            "Queen", "Led Zeppelin", "Pink Floyd", "Golden Earring", "Eagles", "The Eagles",
            "Fleetwood Mac", "Creedence Clearwater Revival", "CCR", "Status Quo", "Supertramp",
            "Deep Purple", "David Bowie", "Electric Light Orchestra", "The Rolling Stones",
            "Rolling Stones", "AC/DC", "Kiss", "The Who", "Aerosmith", "Boston", "Lynyrd Skynyrd",
            "Santana", "The Doors", "The Beatles", "The Kinks", "Meat Loaf", "John Lennon",
            "Elvis Presley", "The Beach Boys", "Jimi Hendrix", "Normaal", "The Moody Blues",
            "The Babys", "The Golden Earrings", "Golden Earrings", "Heart", "Alice Cooper", "The Hollies",
            "Yes", "The Doobie Brothers", "Doobie Brothers", "Janis Joplin", "Earth & Fire"});
        group({Style::rock, 1986, 116, .67f}, {
            "Bruce Springsteen", "U2", "The Police", "Dire Straits", "Toto", "Bon Jovi",
            "Simple Minds", "Guns N' Roses", "Bryan Adams", "The Cure", "INXS", "Journey",
            "Phil Collins", "Genesis", "De Dijk", "Doe Maar", "Het Goede Doel", "Van Halen",
            "Joan Jett & The Blackhearts", "Talking Heads", "Duran Duran", "Frank Boeijen Groep",
            "The Smiths", "Eric Clapton", "Peter Gabriel", "Talk Talk", "ZZ Top", "Scorpions",
            "Crowded House", "Herbert Grönemeyer", "Joe Jackson", "Joe Cocker"});
        group({Style::rock, 1996, 114, .69f}, {
            "Pearl Jam", "Nirvana", "Radiohead", "REM", "Red Hot Chili Peppers", "Oasis",
            "Blur", "Alanis Morissette", "Anouk", "K's Choice", "Green Day", "Metallica",
            "The Cranberries", "Foo Fighters", "The Verve", "Counting Crows", "Live",
            "BLØF", "Blof", "The Smashing Pumpkins", "Goo Goo Dolls", "Soundgarden", "Smashing Pumpkins",
            "Lenny Kravitz", "Sheryl Crow", "Van Dik Hout", "Jeff Buckley", "Sinéad O'Connor", "Sinead O'Connor"});
        group({Style::rock, 2006, 120, .73f}, {
            "Coldplay", "Avril Lavigne", "Hoobastank", "Linkin Park", "Muse", "The Killers",
            "Kings Of Leon", "Arctic Monkeys", "Melee", "Kane", "Kaiser Chiefs", "Keane", "Snow Patrol",
            "Within Temptation", "Kensington", "Imagine Dragons", "Nothing But Thieves", "Di-rect",
            "Editors", "Queens Of The Stone Age", "Gorillaz", "The War On Drugs", "Krezip", "The Black Keys",
            "Elbow", "Twenty One Pilots"});
        group({Style::acoustic, 1973, 92, .36f}, {
            "Billy Joel", "Simon & Garfunkel", "Boudewijn de Groot", "Elton John", "The Carpenters",
            "John Denver", "Dolly Parton", "Leonard Cohen", "Bob Dylan", "Cat Stevens",
            "Paul Simon", "Ramses Shaffy", "Neil Young", "James Taylor", "Van Morrison", "Johnny Cash",
            "Crosby Stills Nash & Young", "Neil Diamond", "The Cats", "Charles Aznavour", "Herman van Veen"});
        group({Style::acoustic, 1991, 94, .36f}, {"Tracy Chapman", "Stef Bos", "Spinvis", "Rob de Nijs"});
        group({Style::acoustic, 2008, 94, .39f}, {
            "Ilse DeLange", "Racoon", "Danny Vera", "James Blunt", "Plain White T's", "Acda en de Munnik",
            "Rowwen Hèze", "Miss Montreal", "John Mayer", "Norah Jones", "Passenger", "Jack Johnson",
            "Ed Sheeran", "Hozier", "Cameron Whitcomb", "Mumford & Sons", "Shania Twain", "Eddie Vedder",
            "Chris Stapleton", "Tom Odell"});
        group({Style::funk, 1980, 115, .72f}, {
            "Prince", "Chic", "Bee Gees", "Earth Wind & Fire", "Kool & The Gang", "Donna Summer",
            "The Jacksons", "Michael Jackson", "ABBA", "Sister Sledge", "KC & The Sunshine Band",
            "Prince & The Revolution", "Prince & The New Power Generation"});
        group({Style::soul, 1972, 101, .51f}, {
            "Otis Redding", "Aretha Franklin", "Stevie Wonder", "Marvin Gaye", "Bill Withers",
            "Al Green", "Diana Ross", "Lionel Richie", "Tina Turner", "Ray Charles", "James Brown",
            "Ike & Tina Turner", "Frank Sinatra", "Nina Simone"});
        group({Style::soul, 1987, 101, .51f}, {"Simply Red", "Sade", "Arthur Baker & Al Green"});
        group({Style::soul, 2011, 100, .55f}, {
            "Adele", "Amy Winehouse", "Bruno Mars", "Alicia Keys", "Michael Buble", "Michael Bublé",
            "John Legend", "Beyoncé", "Beyonce", "Justin Timberlake", "Aloe Blacc", "Sam Smith",
            "Michael Kiwanuka", "Paolo Nutini"});
        group({Style::pop, 1986, 111, .55f}, {
            "Annie Lennox", "Eurythmics", "Tears for Fears", "Wham!", "George Michael", "a-ha", "Madonna",
            "Cyndi Lauper", "Kate Bush", "Paul Young", "George Michael & Queen", "Sting", "Roxette",
            "Whitney Houston", "Depeche Mode", "Falco", "Band Aid", "The Alan Parsons Project", "Madness",
            "USA for Africa", "André Hazes", "Andre Hazes", "Frankie Goes To Hollywood", "UB40", "Alphaville"});
        group({Style::pop, 1999, 106, .53f}, {
            "Shakira", "Robbie Williams", "Guus Meeuwis", "Marco Borsato", "Cher", "Seal",
            "Sugababes", "Britney Spears", "Backstreet Boys", "Anastacia", "Mariah Carey", "Spice Girls",
            "George Ezra", "Kylie Minogue", "Natalie Imbruglia", "Pink", "Take That"});
        group({Style::pop, 2019, 112, .61f}, {
            "Dua Lipa", "Taylor Swift", "Sabrina Carpenter", "Harry Styles", "Miley Cyrus", "The Weeknd",
            "Billie Eilish", "Lady Gaga", "Rihanna", "Olivia Rodrigo", "Sombr", "Son Mieux",
            "Snelle/Maan", "Yves Berendse", "Teddy Swims", "Benson Boone", "Suzan & Freek",
            "Lewis Capaldi", "Katy Perry", "Froukje", "Roxy Dekker", "Davina Michelle", "Chef'Special",
            "Stromae", "Alex Warren", "P!nk", "Chappell Roan", "One Direction", "Sia"});
        group({Style::excluded, 0, 0, -1}, {"DJ Paul Elstak", "Paul Elstak", "Charly Lownoise & Mental Theo",
            "Angerfist", "2 Brothers On The 4th Floor", "The Prodigy", "Rammstein", "Iron Maiden"});
        return rows;
    }();
    const auto name = key(artist);
    const auto it = artists.find(name);
    Vibe profile = it == artists.end() ? Vibe{} : it->second;
    if (title.empty()) return profile;
    // The title gives a more precise year for artists with long careers.
    static constexpr uint64_t years[] = {
        #include "years.inc"
    };
    uint64_t id = 14695981039346656037ULL;
    for (unsigned char c : name + "/" + key(title)) id = (id ^ c) * 1099511628211ULL;
    id &= ~uint64_t{255};
    auto p = std::lower_bound(std::begin(years), std::end(years), id);
    if (p != std::end(years) && *p - id < 256) profile.era = int(1900 + (*p - id));
    return profile;
}

void MusicMeter::feed(Audio samples) {
    for (const auto& s : samples) {
        const float x = (int(s.left) + s.right) / 65536.f;
        const float high = x - previous;
        previous = x;
        bass += .018f * (x - bass);
        sum += x * x;
        highSum += high * high;
        bassSum += bass * bass;
        peak = std::max(peak, float(std::max(std::abs(int(s.left)), std::abs(int(s.right)))) / 32768);
        if (++count < step) continue;

        // Sample 10 ms attack windows every 2 ms. All five possible alignments
        // of a 24 ms MP3 packet then contribute to each beat estimate.
        auto onset = [this](double energy, auto& band) {
            auto& current = band[ticks % phases];
            current.power = energy;
            double power = 0;
            for (const auto& bin : band) power += bin.power;
            const float value = std::log(float(power) + .002f);
            const float rise = value - current.logPower;
            current.logPower = value;
            return std::clamp(rise, 0.f, 3.f);
        };
        // Omit the opening fade and measure the next minute.
        if (ticks >= 800 * phases && envelope.size() < 6000 * phases)
            envelope.push_back(.45f * onset(highSum, highs) + .35f * onset(bassSum, lows) +
                               .20f * onset(sum, full));
        total += sum;
        totalHigh += highSum;
        ++ticks;
        sum = highSum = bassSum = 0;
        count = 0;
    }
}

Vibe MusicMeter::measure(Vibe tags) const {
    if (envelope.size() < 600 * phases || total < 1e-4) return tags;
    const auto n = static_cast<int>(envelope.size());
    std::array<float, 202> correlation{};
    float average = 0;
    for (float v : envelope) average += v / n;
    for (int lag = 0; lag <= 201; ++lag) {
        float sum = 0;
        for (int i = lag * phases; i < n; ++i)
            sum += (envelope[i] - average) * (envelope[i - lag * phases] - average);
        correlation[lag] = sum / (n - lag * phases);
    }
    float strongest = 0;
    float tempo = 0;
    for (int lag = 32; lag <= 100; ++lag) {
        const float v = correlation[lag];
        if (v < correlation[lag-1] || v < correlation[lag+1]) continue;
        const float bpm = 6000.f / lag;
        float score = v + .45f * std::max({correlation[2*lag-1], correlation[2*lag], correlation[2*lag+1]});
        if (bpm < 78 || bpm > 158) score *= .82f;
        if (score > strongest) {
            strongest = score;
            const float denom = 2*v - correlation[lag-1] - correlation[lag+1];
            const float offset = denom > 0 ? .5f * (correlation[lag+1] - correlation[lag-1]) / denom : 0;
            tempo = 6000.f / (lag + offset);
        }
    }
    if (strongest > .08f * correlation[0]) {
        // A beat and its subdivision can have almost identical onset peaks. Choose
        // the nearer octave only for artists with a known tempo range.
        if (tags.bpm > 0) {
            if (tempo > 1.45f * tags.bpm && tempo >= 132) tempo *= .5f;
            else if (tempo < .65f * tags.bpm && tempo <= 80) tempo *= 2;
        }
        tags.bpm = tempo;
    }
    const float brightness = std::clamp(float((10 * std::log10(totalHigh/total + 1e-10) + 22) / 13), 0.f, 1.f);
    const float pace = std::clamp((tags.bpm - 60) / 100.f, 0.f, 1.f);
    const float activity = std::clamp((average - .15f) / .5f, 0.f, 1.f);
    const float energy = std::clamp(.05f + .6f * brightness + .47f * pace + .27f * activity, 0.f, 1.f);
    tags.energy = tags.energy < 0 ? energy : .4f * tags.energy + .6f * energy;
    return tags;
}

float MusicMeter::gain() const {
    if (ticks == 0 || peak == 0) return 1;
    return std::min({1.8f, .98f / peak, .15f / float(std::sqrt(total / (ticks * step)))});
}

// What the artist and title say about a song, without listening to it.
static void profile(Track& track) {
    const auto artist = trackProfile(track.artist, track.title);
    Vibe& tags = track.vibe;
    if (tags.style == Style::unknown) tags.style = artist.style;
    if (artist.style == Style::excluded || styleOf(track.title) == Style::excluded)
        tags.style = Style::excluded;
    if (tags.era == 0) tags.era = artist.era;
}

Song knownSong(const std::string& path, Track track, Frame frames, float gain) {
    profile(track);
    return {std::move(track), path, frames, gain};
}

std::optional<Song> scanSong(const std::string& path, Track track) {
    SongDecoder decoder(path);
    MusicMeter meter;
    Frame duration = 0;
    while (!decoder.done()) {
        const auto pcm = decoder.next();
        duration += static_cast<Frame>(pcm.size());
        if (duration > rate * 15 * 60) return {};
        meter.feed(pcm);
    }
    if (decoder.failed() || duration < rate * 15) return {};
    profile(track);
    Vibe& tags = track.vibe;
    auto measured = meter.measure(tags);
    if (tags.bpm == 0) tags.bpm = measured.bpm;
    if (tags.energy < 0) tags.energy = measured.energy;
    return Song{std::move(track), path, duration, meter.gain()};
}

Vibe recentVibe(const std::deque<Track>& history) {
    std::array<float, 6> weights{};
    float year = 0, bpm = 0, energy = 0, yearCount = 0, bpmCount = 0, energyCount = 0;
    float weight = 1;
    for (auto it = history.rbegin(); it != history.rend() && weight > .25f; ++it) {
        const auto& v = it->vibe;
        if (v.style == Style::excluded) continue;
        if (v.style != Style::unknown) weights[int(v.style)] += weight;
        if (v.era > 0) { year += v.era * weight; yearCount += weight; }
        if (v.bpm > 0) { bpm += v.bpm * weight; bpmCount += weight; }
        if (v.energy >= 0) { energy += v.energy * weight; energyCount += weight; }
        weight *= .76f;
    }
    const auto best = std::max_element(weights.begin(), weights.end());
    return {*best ? Style(best - weights.begin()) : Style::pop,
            yearCount ? int(std::round(year / yearCount)) : 0,
            bpmCount ? bpm / bpmCount : 108, energyCount ? energy / energyCount : .52f};
}

float vibeDistance(Vibe song, Vibe recent) {
    if (song.style == Style::excluded || song.style == Style::unknown || song.bpm > 165)
        return std::numeric_limits<float>::infinity();
    const bool related = song.style == Style::pop || recent.style == Style::pop ||
        (song.style == Style::soul && recent.style == Style::funk) ||
        (song.style == Style::funk && recent.style == Style::soul);
    const float genre = song.style == recent.style ? 0 : related ? .37f : .85f;
    const float era = song.era && recent.era ? std::min(1.f, std::abs(song.era - recent.era)/35.f) : .35f;
    const float tempo = song.bpm ? std::min(1.f, std::abs(song.bpm - recent.bpm)/50.f) : .4f;
    const float energy = std::min(1.f, 1.8f * std::abs(song.energy - recent.energy));
    return .39f * genre + .23f * era + .18f * tempo + .20f * energy;
}

} // namespace radio
