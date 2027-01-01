package de.tum.cit.aet.hephaestus.context.commands.scm.feedback;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitHubApp;
import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitLab;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryMarkers;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("unit")
class ScmDeliveryMarkersTest {
    private static final String LANE = "48107c69fc32cf4312624f3d8ae2f42b93f34830";
    private static final String KEY = "work:v1:a55c5f47c802e96faa6c702b68bd009c5d947cb6";

    @Test
    void readsOnlyWorkItems() {
        var reader = new ScmDeliveryMarkers(mock(ActiveConnections.class), List.of());
        assertThat(reader.reads(DeliveryMarkers.WorkItem.class)).isTrue();
        assertThat(reader.reads(DeliveryMarkers.SlackConversation.class)).isFalse();
    }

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
    void aDraftDoesNotProveAPublishedWrite() {
        var draft = new DeliveryMarkers.Marker(KEY, "draft", null, LANE, 2, "line-1", null, List.of(), true);
        assertThat(ScmDeliveryMarkers.lookup(new DeliveryMarkers.Complete(List.of(draft)), KEY))
                .isEqualTo(new DeliveryMarkers.Absent());
    }

    @Test
    void readsPastTheFirstPageAndRefusesARepeatedCursor() {
        var nodes = new ArrayList<>();
        WorkMarkerPages.pages(
                after -> after == null
                        ? Map.of(
                                "nodes",
                                List.of(Map.of("id", "n1")),
                                "pageInfo",
                                Map.of("hasNextPage", true, "endCursor", "c1"))
                        : Map.of("nodes", List.of(Map.of("id", "n2")), "pageInfo", Map.of("hasNextPage", false)),
                "hasNextPage",
                "endCursor",
                nodes::add);
        assertThat(nodes).containsExactly(Map.of("id", "n1"), Map.of("id", "n2"));

        assertThatThrownBy(() -> WorkMarkerPages.pages(
                        after -> Map.of(
                                "nodes", List.of(), "pageInfo", Map.of("hasNextPage", true, "endCursor", "same")),
                        "hasNextPage",
                        "endCursor",
                        node -> {}))
                .hasMessage("incomplete-page");
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "GITLAB"})
    void requiresVerifiedAuthorshipForMarkersOnTheBoundProvider(IntegrationKind kind) {
        String origin = IntegrationKind.GITHUB.equals(kind) ? "https://github.com" : "https://gitlab.example.com";
        var connection = IntegrationKind.GITHUB.equals(kind) ? gitHubApp(1L, 1L) : gitLab(1L, 41L, origin);
        var connections = mock(ActiveConnections.class);
        when(connections.findForRequests(42L, 1L)).thenReturn(Optional.of(connection));
        when(connections.isCurrent(42L, connection.fencingToken())).thenReturn(true);
        var adapter = mock(WorkMarkerReader.class);
        when(adapter.kind()).thenReturn(kind);
        var foreignBody = new AtomicReference<>("ordinary foreign comment");
        var authorKnown = new AtomicBoolean(true);
        doAnswer(call -> {
                    Consumer<WorkMarkerReader.NativePart> collect = call.getArgument(3);
                    String marker = DeliveryKeys.workMarker(LANE, 12, KEY, "line-1");
                    collect.accept(WorkMarkerReader.NativePart.fromProvider(
                            "comment",
                            "thread",
                            foreignBody.get(),
                            authorKnown.get() ? Boolean.FALSE : null,
                            false,
                            false));
                    collect.accept(new WorkMarkerReader.NativePart("n1", "thread", marker, true, false, false));
                    // An integration action posted this text and another one edited it.
                    String declared = DeliveryKeys.actionMarker("act:v1:" + "a".repeat(40), "n0")
                            + "\n"
                            + DeliveryKeys.actionMarker("act:v1:" + "b".repeat(40));
                    collect.accept(new WorkMarkerReader.NativePart("n2", "thread", declared, true, false, false));
                    return null;
                })
                .when(adapter)
                .read(
                        eq(42L),
                        eq(connection),
                        eq(new WorkMarkerReader.Target("group/project", 123L, 31, false)),
                        any());
        var reader = new ScmDeliveryMarkers(connections, List.of(adapter));

        String provider = IntegrationKind.GITHUB.equals(kind) ? "github" : "gitlab";
        var target = new DeliveryMarkers.WorkItem(1L, provider + ":123#31", origin, "group/project");
        assertThat(reader.read(42L, target))
                .isEqualTo(new DeliveryMarkers.Complete(List.of(new DeliveryMarkers.Marker(
                        KEY,
                        "n1",
                        "thread",
                        LANE,
                        12,
                        "line-1",
                        null,
                        List.of(),
                        false,
                        DeliveryMarkers.NoteForm.FILE))));
        assertThat(reader.read(
                        42L,
                        new DeliveryMarkers.WorkItem(
                                1L, provider + ":123#31", "https://other.example", "group/project")))
                .isEqualTo(new DeliveryMarkers.Incomplete("no-binding"));

        for (String body :
                List.of(DeliveryKeys.workMarker(LANE, 12, KEY, "line-1"), "<!-- hephaestus:v1 malformed -->")) {
            foreignBody.set(body);
            assertThat(reader.read(42L, target)).isEqualTo(new DeliveryMarkers.Incomplete("foreign-marker:comment"));
            assertThat(reader.find(42L, target, KEY)).isEqualTo(new DeliveryMarkers.Unknown("foreign-marker:comment"));
        }

        authorKnown.set(false);
        assertThat(reader.read(42L, target)).isEqualTo(new DeliveryMarkers.Incomplete("author-unknown:comment"));
        assertThat(reader.find(42L, target, KEY)).isEqualTo(new DeliveryMarkers.Unknown("author-unknown:comment"));
        when(connections.findForRequests(42L, 1L)).thenReturn(Optional.empty());
        when(connections.findForRequests(42L, 2L))
                .thenReturn(
                        Optional.of(IntegrationKind.GITHUB.equals(kind) ? gitHubApp(2L, 2L) : gitLab(2L, 42L, origin)));
        assertThat(reader.find(42L, target, KEY)).isEqualTo(new DeliveryMarkers.Unknown("no-binding"));
    }

    private static DeliveryMarkers.Marker marker(String nativeRef, String part) {
        return new DeliveryMarkers.Marker(KEY, nativeRef, null, LANE, 12, part, null, List.of(), false);
    }
}
