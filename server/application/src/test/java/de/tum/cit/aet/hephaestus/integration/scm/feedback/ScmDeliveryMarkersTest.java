package de.tum.cit.aet.hephaestus.integration.scm.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.core.action.DeliveryMarkers;
import de.tum.cit.aet.hephaestus.integration.core.connection.ActiveScmConnections;
import de.tum.cit.aet.hephaestus.integration.core.connection.ActiveScmConnections.ActiveScm;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProvider;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.integration.scm.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabWebClients;
import de.tum.cit.aet.hephaestus.testconfig.GraphQlResponses;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.HttpGraphQlClient;
import reactor.core.publisher.Mono;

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

    @Test
    void findsTheGitLabIssueMarkerOnAnOlderDiscussionPage() {
        var repository = new Repository();
        repository.setNativeId(123L);
        repository.setNameWithOwner("group/project");
        repository.setProvider(new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.example"));
        var repositories = mock(RepositoryRepository.class);
        when(repositories.findAllByWorkspaceMonitors(42L)).thenReturn(List.of(repository));
        var credential = mock(ActiveScm.class);
        when(credential.kind()).thenReturn(IntegrationKind.GITLAB);
        var connections = mock(ActiveScmConnections.class);
        when(connections.withReadOnlyToken(42L)).thenReturn(Optional.of(credential));
        when(connections.isCurrent(42L, credential)).thenReturn(true);

        var client = mock(HttpGraphQlClient.class);
        var request = mock(GraphQlClient.RequestSpec.class);
        when(client.document(anyString())).thenAnswer(call -> {
            assertThat(call.<String>getArgument(0)).contains("target: issue(iid: $iid)");
            return request;
        });
        when(request.variables(Map.of("project", "group/project", "iid", "31"))).thenReturn(request);
        when(request.execute())
                .thenReturn(
                        Mono.just(gitLabIssuePage(Map.of("hasPreviousPage", true, "startCursor", "older"), List.of())),
                        Mono.just(gitLabIssuePage(
                                Map.of("hasPreviousPage", false),
                                List.of(Map.of(
                                        "id", "gid://gitlab/Note/7",
                                        "author", Map.of("id", "gid://gitlab/User/17"),
                                        "discussion", Map.of("id", "gid://gitlab/Discussion/1"),
                                        "body", DeliveryKeys.workMarker(LANE, 12, KEY, "summary"))))));
        var gitlab = mock(GitLabGraphQlClientProvider.class);
        when(gitlab.forRestoreRead(credential)).thenReturn(client);
        var beans = new DefaultListableBeanFactory();
        beans.registerSingleton("gitlab", gitlab);
        var reader = new ScmDeliveryMarkers(
                repositories,
                connections,
                mock(GitHubGraphQlClientProvider.class),
                beans.getBeanProvider(GitLabGraphQlClientProvider.class),
                beans.getBeanProvider(GitLabWebClients.class));

        assertThat(reader.find(42L, new DeliveryMarkers.WorkItem("gitlab:123#31"), KEY))
                .isEqualTo(new DeliveryMarkers.Found("gid://gitlab/Note/7", List.of("summary")));
        verify(request).variable("before", "older");
        verify(request, times(2)).execute();
    }

    private static ClientGraphQlResponse gitLabIssuePage(Map<String, ?> pageInfo, List<Map<String, ?>> nodes) {
        return GraphQlResponses.of(
                Map.of(
                        "currentUser", Map.of("id", "gid://gitlab/User/17"),
                        "project",
                        Map.of(
                                "id", "gid://gitlab/Project/123",
                                "target", Map.of("notes", Map.of("pageInfo", pageInfo, "nodes", nodes)))),
                List.of());
    }

    private static DeliveryMarkers.Marker marker(String nativeRef, String part) {
        return new DeliveryMarkers.Marker(KEY, nativeRef, null, LANE, 12, part, null, List.of(), false);
    }
}
