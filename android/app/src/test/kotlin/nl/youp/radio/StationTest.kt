package nl.youp.radio

import org.junit.Assert.*
import org.junit.Test

class StationTest {
    @Test fun stationsHaveUniqueIdsAndSecureStreams() {
        assertEquals(stations.size, stations.distinctBy { it.id }.size)
        for (station in stations) {
            assertTrue(station.stream.startsWith("https://"))
            assertTrue(station.playlist.startsWith("https://"))
            assertSame(station, stationForSearch(station.name))
        }
    }

    @Test fun carVoiceSearchUnderstandsDutchAndDoesNotPlayAnUnknownStation() {
        for (query in listOf("npo radio twee", "RADIO  2", " NPO 2 ", "Radio Twee", "npo2", ""))
            assertEquals("npo2", stationForSearch(query)?.id)
        for (query in listOf("Sky", " SKY  RADIO ", "Skyradio", "Sky Radio 101 FM"))
            assertEquals("sky", stationForSearch(query)?.id)
        assertNull(stationForSearch("Onbekende zender"))
    }

    @Test fun radioAndCarUseTheSameDuration() {
        assertEquals("0:00", duration(0))
        assertEquals("0:59", duration(59999))
        assertEquals("2:03", duration(123456))
        assertEquals("10:05", duration(605432))
    }
}
