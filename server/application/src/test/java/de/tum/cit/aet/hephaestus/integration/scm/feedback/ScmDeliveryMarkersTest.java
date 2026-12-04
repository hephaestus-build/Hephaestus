package de.tum.cit.aet.hephaestus.integration.scm.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.core.action.DeliveryMarkers;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ScmDeliveryMarkersTest {
    private static final String LANE = "48107c69fc32cf4312624f3d8ae2f42b93f34830";
    private static final String KEY = "work:v1:a55c5f47c802e96faa6c702b68bd009c5d947cb6";

    @Test
    void onlyACompleteScanProvesAbsence() {
        assertThat(ScmDeliveryMarkers.lookup(new DeliveryMarkers.Complete(List.of()), KEY))
                .isEqualTo(new DeliveryMarkers.Absent());
        assertThat(ScmDeliveryMarkers.lookup(new DeliveryMarkers.Incomplete("no-binding"), KEY))
                .isEqualTo(new DeliveryMarkers.Unknown("no-binding"));
    }

    @Test
    void distinctNativePartsOfAWriteAreFoundTogether() {
        var parsed = new DeliveryMarkers.Complete(List.of(marker("n1", "line-1"), marker("s", "summary")));
        assertThat(ScmDeliveryMarkers.lookup(parsed, KEY))
                .isEqualTo(new DeliveryMarkers.Found("s", List.of("summary", "line-1")));
    }

    @Test
    void twoNativeObjectsWithTheSameKeyAndPartAreUnknown() {
        var parsed = new DeliveryMarkers.Complete(List.of(marker("n1", "line-1"), marker("n2", "line-1")));
        assertThat(ScmDeliveryMarkers.lookup(parsed, KEY)).isEqualTo(new DeliveryMarkers.Unknown("duplicate-key"));
    }

    @Test
    void aDraftCanSetTheFloorAndDoesNotProveAPublishedWrite() {
        var draft = new DeliveryMarkers.Marker(KEY, "draft", null, LANE, 12, "line-1", null, List.of(), true);
        assertThat(ScmDeliveryMarkers.lookup(new DeliveryMarkers.Complete(List.of(draft)), KEY))
                .isEqualTo(new DeliveryMarkers.Absent());
    }

    @Test
    void readsPastTheFirstPageAndRefusesARepeatedCursor() {
        var nodes = new ArrayList<>();
        ScmDeliveryMarkers.pages(
                after -> after == null
                        ? Map.of("nodes", List.of(Map.of("id", "n1")), "pageInfo", Map.of("hasNextPage", true, "endCursor", "c1"))
                        : Map.of("nodes", List.of(Map.of("id", "n2")), "pageInfo", Map.of("hasNextPage", false)),
                "hasNextPage",
                "endCursor",
                nodes::add);
        assertThat(nodes).containsExactly(Map.of("id", "n1"), Map.of("id", "n2"));

        assertThatThrownBy(() -> ScmDeliveryMarkers.pages(
                        after -> Map.of("nodes", List.of(), "pageInfo", Map.of("hasNextPage", true, "endCursor", "same")),
                        "hasNextPage",
                        "endCursor",
                        node -> {}))
                .hasMessage("incomplete-page");
    }

    private static DeliveryMarkers.Marker marker(String nativeRef, String part) {
        return new DeliveryMarkers.Marker(KEY, nativeRef, null, LANE, 12, part, null, List.of(), false);
    }
}
