package de.tum.cit.aet.hephaestus.mentor.context.providers.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountSummaryQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry.ActorProfile;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest.Access;
import de.tum.cit.aet.hephaestus.work.scm.context.OwnWork;
import de.tum.cit.aet.hephaestus.work.scm.context.ScmConversationWorkQuery;
import de.tum.cit.aet.hephaestus.work.spi.ConversationWorkQuery;
import de.tum.cit.aet.hephaestus.work.spi.ConversationWorkQuery.Reach;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspaceFacts;
import de.tum.cit.aet.hephaestus.workspaces.contract.Workspaces;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.Spy;
import tools.jackson.core.exc.StreamWriteException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class WorkspaceContentSourceTest extends BaseUnitTest {

    @Mock
    AccountSummaryQuery accounts;

    @Mock
    Workspaces workspaces;

    @Mock
    ConversationWorkQuery queryRepository;

    @Spy
    ObjectMapper objectMapper = new ObjectMapper();

    WorkspaceContentSource provider;

    @BeforeEach
    void connectedInstance() {
        provider = new WorkspaceContentSource(accounts, workspaces, queryRepository, objectMapper);
        lenient().when(queryRepository.reach(1L, 2L)).thenReturn(Reach.READABLE);
        lenient()
                .when(accounts.findAllByIds(List.of(2L)))
                .thenReturn(Map.of(2L, new AccountSummaryQuery.AccountSummary(2, "Octo", null)));
        var ws = new WorkspaceFacts(1L, "acme", "Acme", false, WorkspaceFacts.State.ACTIVE);
        lenient().when(workspaces.find(1L)).thenReturn(Optional.of(ws));
    }

    @Test
    void shouldWriteEmptyListsWhenBothReadsSucceed() {
        when(queryRepository.findAssignedOpenIssues(eq(1L), eq(2L))).thenReturn(List.of());
        when(queryRepository.findPendingReviewRequestPrs(eq(1L), eq(2L))).thenReturn(List.of());

        JsonNode root = readWorkspace();
        assertThat(root.at("/user/name").asString()).isEqualTo("Octo");
        assertThat(root.get("workspace").get("slug").asString()).isEqualTo("acme");
        assertThat(root.get("workspace").get("displayName").asString()).isEqualTo("Acme");
        assertThat(root.has("recentSessions")).isFalse();
        assertThat(root.has("status")).isFalse();
        assertThat(root.get("assignedIssues")).isEqualTo(objectMapper.createArrayNode());
        assertThat(root.get("pendingReviewRequests")).isEqualTo(objectMapper.createArrayNode());
        assertThat(root.has("unavailableLists")).isFalse();
    }

    @Test
    void shouldListAssignedIssuesWithTheirResourceDatesAndLabelsUpToTheBound() {
        Instant created = Instant.parse("2026-09-01T10:00:00Z");
        List<ConversationWorkQuery.AssignedIssue> issues = new ArrayList<>();
        for (int i = 1; i <= WorkspaceContentSource.MAX_LISTED + 1; i++) {
            issues.add(new ConversationWorkQuery.AssignedIssue(
                    100 + i,
                    i,
                    "Issue " + i,
                    "https://github.com/acme/app/issues/" + i,
                    "acme/app",
                    null,
                    null,
                    created,
                    created.plusSeconds(60),
                    List.of("bug", "ui")));
        }
        when(queryRepository.findAssignedOpenIssues(eq(1L), eq(2L))).thenReturn(issues);
        when(queryRepository.findPendingReviewRequestPrs(eq(1L), eq(2L)))
                .thenReturn(List.of(new ConversationWorkQuery.RequestedReview(
                        7, 42, "Fix login", "https://github.com/acme/app/pull/42", "mona", "acme/app", created)));

        JsonNode root = provider.buildPayload(1L, 2L);

        assertThat(root.get("assignedIssues")).hasSize(WorkspaceContentSource.MAX_LISTED);
        assertThat(root.get("assignedIssuesTruncated").asBoolean()).isTrue();
        JsonNode first = root.get("assignedIssues").get(0);
        assertThat(first.get("sourceId").asLong()).isEqualTo(101L);
        assertThat(first.get("resource").asString()).isEqualTo("inputs/context/issue/101.json");
        assertThat(first.get("repository").asString()).isEqualTo("acme/app");
        assertThat(first.get("createdAt").asString()).isEqualTo("2026-09-01T10:00:00Z");
        assertThat(first.get("updatedAt").asString()).isEqualTo("2026-09-01T10:01:00Z");
        assertThat(first.get("labels").valueStream().map(JsonNode::asString)).containsExactly("bug", "ui");
        JsonNode review = root.get("pendingReviewRequests").get(0);
        assertThat(root.get("pendingReviewRequestsTruncated").asBoolean()).isFalse();
        assertThat(review.get("repository").asString()).isEqualTo("acme/app");
        assertThat(review.get("prCreatedAt").asString()).isEqualTo("2026-09-01T10:00:00Z");
        assertThat(review.has("prOpenDays")).isTrue();
        assertThat(review.has("waitingDays"))
                .as("when the review was requested is not stored")
                .isFalse();
        var sources = mock(ConversationContextRequest.Sources.class);
        provider.contribute(
                new ConversationContextRequest(1L, 2L, UUID.randomUUID(), null, Access.FULL, sources), new HashMap<>());
        for (long issue = 101; issue <= 100 + WorkspaceContentSource.MAX_LISTED; issue++)
            verify(sources).scmItem(issue, WorkspaceContentSource.OUTPUT_KEY);
        verify(sources).scmItem(7L, WorkspaceContentSource.OUTPUT_KEY);
        verifyNoMoreInteractions(sources);
    }

    @Test
    void shouldSayUnavailableAndReadNoListsWithoutAConnectedInstance() {
        when(queryRepository.reach(1L, 2L)).thenReturn(Reach.NO_INSTANCE);

        JsonNode root = provider.buildPayload(1L, 2L);

        assertThat(root.get("status").asString()).isEqualTo("UNAVAILABLE");
        assertThat(root.has("assignedIssues")).isFalse();
        assertThat(root.has("pendingReviewRequests")).isFalse();
    }

    @Test
    void shouldSayTheListsAreUnknownWhenTheAccountIsNotLinked() {
        when(queryRepository.reach(1L, 2L)).thenReturn(Reach.NOT_LINKED);

        JsonNode root = provider.buildPayload(1L, 2L);

        assertThat(root.get("status").asString()).isEqualTo("UNAVAILABLE");
        assertThat(root.get("reason").asString()).contains("no linked identity").contains("unknown, not none");
        assertThat(root.has("assignedIssues")).isFalse();
        assertThat(root.has("pendingReviewRequests")).isFalse();
    }

    @Test
    void shouldNameAListWhenItsQueryFailsAndKeepTheOtherList() {
        when(queryRepository.findPendingReviewRequestPrs(1L, 2L)).thenThrow(new IllegalStateException("query failed"));
        when(queryRepository.findAssignedOpenIssues(1L, 2L)).thenReturn(List.of());

        JsonNode root = readWorkspace();

        assertThat(root.path("unavailableLists").path("pendingReviewRequests").asString())
                .isEqualTo("UNAVAILABLE");
        assertThat(root.has("pendingReviewRequests")).isFalse();
        assertThat(root.has("pendingReviewRequestsTruncated")).isFalse();
        assertThat(root.get("assignedIssues")).isEqualTo(objectMapper.createArrayNode());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldMarkTheListThatLostItsActorAfterReachSucceeded(boolean losesAssignedIssues) {
        var providers = mock(GitProviderRegistry.class);
        var repositorySources = mock(RepositorySources.class);
        var tool = mock(ToolOwnWork.class);
        when(tool.tools()).thenReturn(Set.of(IntegrationKind.GITHUB));
        var access = mock(RepositoryReadAccess.class);
        var linked = List.of(new ActorProfile(4L, 3L, "GITHUB", "https://github.com", "4", "octo", "Octo", true));
        List<ActorProfile> unlinked = List.of();
        when(providers.accountActors(2L))
                .thenReturn(linked)
                .thenReturn(losesAssignedIssues ? unlinked : linked)
                .thenReturn(losesAssignedIssues ? linked : unlinked);
        when(repositorySources.providerIds(1L)).thenReturn(Map.of(7L, 3L));
        when(access.features(1L, 2L))
                .thenReturn(Map.of(new RepositoryReadAccess.Source(7, 5), RepositoryReadAccess.Feature.ALL));

        if (losesAssignedIssues) {
            when(tool.pendingReviewRequests(eq(1L), any()))
                    .thenReturn(List.of(new ConversationWorkQuery.RequestedReview(
                            7, 42, "Fix login", "https://github.com/acme/app/pull/42", "mona", "acme/app", null)));
        } else {
            when(tool.assignedOpenIssues(eq(1L), any())).thenReturn(List.of());
        }

        provider = new WorkspaceContentSource(
                accounts,
                workspaces,
                new ScmConversationWorkQuery(providers, repositorySources, new OwnWork(List.of(tool)), access),
                objectMapper);
        JsonNode root = readWorkspace();

        String unavailable = losesAssignedIssues ? "assignedIssues" : "pendingReviewRequests";
        assertThat(root.path("unavailableLists").path(unavailable).asString()).isEqualTo("UNAVAILABLE");
        assertThat(root.has(unavailable)).isFalse();
        assertThat(root.has(unavailable + "Truncated")).isFalse();
        if (losesAssignedIssues) {
            assertThat(root.path("pendingReviewRequests")
                            .get(0)
                            .path("prNumber")
                            .asInt())
                    .isEqualTo(42);
        } else {
            assertThat(root.get("assignedIssues")).isEqualTo(objectMapper.createArrayNode());
        }
    }

    @Test
    void shouldNameAListWhenRenderingFailsAndKeepTheOtherList() {
        var listed = new ConversationWorkQuery.AssignedIssue(
                41, 5, "Draft the guide", null, null, null, null, null, null, List.of());
        var broken = mock(ConversationWorkQuery.AssignedIssue.class);
        when(broken.id()).thenReturn(42L);
        when(broken.labels()).thenThrow(new IllegalStateException("render failed"));
        when(queryRepository.findAssignedOpenIssues(1L, 2L)).thenReturn(List.of(listed, broken));
        when(queryRepository.findPendingReviewRequestPrs(1L, 2L))
                .thenReturn(List.of(new ConversationWorkQuery.RequestedReview(
                        7, 42, "Fix login", "https://github.com/acme/app/pull/42", "mona", "acme/app", null)));
        var sources = mock(ConversationContextRequest.Sources.class);

        JsonNode root = readWorkspace(sources);

        assertThat(root.path("unavailableLists").path("assignedIssues").asString())
                .isEqualTo("UNAVAILABLE");
        assertThat(root.has("assignedIssues")).isFalse();
        assertThat(root.has("assignedIssuesTruncated")).isFalse();
        assertThat(root.path("pendingReviewRequestsTruncated").asBoolean()).isFalse();
        assertThat(root.path("pendingReviewRequests")).hasSize(1);
        JsonNode review = root.path("pendingReviewRequests").get(0);
        assertThat(review.has("prCreatedAt")).isFalse();
        assertThat(review.has("prOpenDays")).isFalse();
        verify(sources).scmItem(7L, WorkspaceContentSource.OUTPUT_KEY);
        verifyNoMoreInteractions(sources);
    }

    @Test
    void shouldRegisterNoSourcesWhenTheDocumentCannotBeSerialized() {
        when(queryRepository.findPendingReviewRequestPrs(1L, 2L))
                .thenReturn(List.of(new ConversationWorkQuery.RequestedReview(
                        7, 42, "Fix login", "https://github.com/acme/app/pull/42", "mona", "acme/app", null)));
        doThrow(StreamWriteException.class).when(objectMapper).writeValueAsBytes(any());
        var sources = mock(ConversationContextRequest.Sources.class);

        assertThatThrownBy(() -> readWorkspace(sources)).hasCauseInstanceOf(StreamWriteException.class);

        verifyNoMoreInteractions(sources);
    }

    private JsonNode readWorkspace() {
        return readWorkspace(ConversationContextRequest.Sources.NONE);
    }

    private JsonNode readWorkspace(ConversationContextRequest.Sources sources) {
        Map<String, byte[]> files = new HashMap<>();
        provider.contribute(
                new ConversationContextRequest(1L, 2L, UUID.randomUUID(), null, Access.FULL, sources), files);

        byte[] bytes = files.get("inputs/context/workspace.json");
        assertThat(bytes).isNotNull();
        return objectMapper.readTree(bytes);
    }
}
