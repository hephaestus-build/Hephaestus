package de.tum.cit.aet.hephaestus.integration.scm.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ActiveScmConnections;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ActiveScmConnections.ActiveScm;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.core.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.core.action.DeliveryMarkers;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.integration.scm.spi.WorkMarkerPages;
import de.tum.cit.aet.hephaestus.integration.scm.spi.WorkMarkerReader;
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
import org.junit.jupiter.params.provider.EnumSource;

@Tag("unit")
class ScmDeliveryMarkersTest {
    private static final String LANE = "48107c69fc32cf4312624f3d8ae2f42b93f34830";
    private static final String KEY = "work:v1:a55c5f47c802e96faa6c702b68bd009c5d947cb6";

    @Test
    void readsOnlyWorkItems() {
        var reader = new ScmDeliveryMarkers(
                mock(RepositoryRepository.class),
                mock(ActiveScmConnections.class),
                mock(IdentityProviderLookup.class),
                List.of());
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
    @EnumSource(
            value = IntegrationKind.class,
            names = {"GITHUB", "GITLAB"})
    void requiresVerifiedAuthorshipForMarkersOnTheBoundProvider(IntegrationKind kind) {
        String origin = kind == IntegrationKind.GITHUB ? "https://github.com" : "https://gitlab.example.com";
        var github = mock(ConnectionConfig.GitHubAppConfig.class);
        var gitlab = mock(ConnectionConfig.GitLabConfig.class);
        when(github.serverUrl()).thenReturn(origin);
        when(gitlab.serverUrl()).thenReturn(origin);
        ConnectionConfig config = kind == IntegrationKind.GITHUB ? github : gitlab;
        var credential = mock(ActiveScm.class);
        when(credential.kind()).thenReturn(kind);
        when(credential.config()).thenReturn(config);
        var connections = mock(ActiveScmConnections.class);
        when(connections.withReadOnlyToken(42L)).thenReturn(Optional.of(credential));
        when(connections.isCurrent(42L, credential)).thenReturn(true);
        var providers = mock(IdentityProviderLookup.class);
        when(providers.findId(IdentityProviderType.from(kind), origin)).thenReturn(Optional.of(17L));
        var repositories = mock(RepositoryRepository.class);
        when(repositories.findMonitoredPaths(42L, 123L, 17L)).thenReturn(List.of("group/project"));
        var adapter = mock(WorkMarkerReader.class);
        when(adapter.kind()).thenReturn(kind);
        var foreignBody = new AtomicReference<>("ordinary foreign comment");
        var authorKnown = new AtomicBoolean(true);
        doAnswer(call -> {
                    Consumer<WorkMarkerReader.NativePart> collect = call.getArgument(2);
                    String marker = DeliveryKeys.workMarker(LANE, 12, KEY, "line-1");
                    collect.accept(WorkMarkerReader.NativePart.fromProvider(
                            "comment",
                            "thread",
                            foreignBody.get(),
                            authorKnown.get() ? Boolean.FALSE : null,
                            false,
                            false));
                    collect.accept(new WorkMarkerReader.NativePart("n1", "thread", marker, true, false, false));
                    return null;
                })
                .when(adapter)
                .read(eq(credential), eq(new WorkMarkerReader.Target("group/project", 123L, 31, false)), any());
        var reader = new ScmDeliveryMarkers(repositories, connections, providers, List.of(adapter));

        String provider = kind == IntegrationKind.GITHUB ? "github" : "gitlab";
        var target = new DeliveryMarkers.WorkItem(provider + ":123#31");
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
        assertThat(reader.read(42L, new DeliveryMarkers.WorkItem(provider + ":124#31")))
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
    }

    private static DeliveryMarkers.Marker marker(String nativeRef, String part) {
        return new DeliveryMarkers.Marker(KEY, nativeRef, null, LANE, 12, part, null, List.of(), false);
    }
}
