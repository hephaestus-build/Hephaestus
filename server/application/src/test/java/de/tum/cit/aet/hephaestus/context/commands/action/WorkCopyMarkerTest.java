package de.tum.cit.aet.hephaestus.context.commands.action;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class WorkCopyMarkerTest {
    private static final String LANE = "48107c69fc32cf4312624f3d8ae2f42b93f34830";
    private static final String KEY = "work:v1:a55c5f47c802e96faa6c702b68bd009c5d947cb6";
    private static final String MARKER = "<!-- hephaestus:v1 lane=" + LANE + " gen=12 key=" + KEY + " part=line-3 -->";

    @Test
    void roundTripsTheProviderMarker() {
        var marker = new DeliveryKeys.WorkMarker(LANE, 12, KEY, "line-3");

        assertThat(DeliveryKeys.workMarker(LANE, 12, KEY, "line-3")).isEqualTo(MARKER);
        assertThat(DeliveryKeys.trailingWorkMarkers("Copy text\n\n" + MARKER + "\n"))
                .containsExactly(marker);
    }

    @Test
    void ignoresQuotedOldAndMalformedMarkers() {
        assertThat(DeliveryKeys.trailingWorkMarkers(MARKER + "\nText after the comment"))
                .isEmpty();
        assertThat(DeliveryKeys.trailingWorkMarkers(
                        "<!-- hephaestus-feedback-copy:f52e3e3a-1671-4a32-b313-c094772e4a36 -->"))
                .isEmpty();
        assertThat(DeliveryKeys.trailingWorkMarkers(MARKER.replace("gen=12", "gen=2147483648")))
                .isEmpty();
    }
}
