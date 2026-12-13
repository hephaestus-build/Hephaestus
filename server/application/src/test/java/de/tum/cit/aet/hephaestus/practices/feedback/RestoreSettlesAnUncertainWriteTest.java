package de.tum.cit.aet.hephaestus.practices.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.action.ActionKind;
import de.tum.cit.aet.hephaestus.core.action.ActionRequest;
import de.tum.cit.aet.hephaestus.core.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.core.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.core.action.DeliveryMarkers;
import de.tum.cit.aet.hephaestus.core.action.RestoreCheckStore;
import de.tum.cit.aet.hephaestus.core.action.RestoreScope;
import de.tum.cit.aet.hephaestus.integration.core.connection.ActiveScmConnections;
import de.tum.cit.aet.hephaestus.integration.core.connection.ActiveScmConnections.ActiveScm;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProvider;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.core.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.integration.core.spi.CopyDisposition;
import de.tum.cit.aet.hephaestus.integration.core.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.LineNoteWriter;
import de.tum.cit.aet.hephaestus.integration.core.spi.WorkRestoreTarget;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.integration.scm.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.feedback.ScriptedGitLabNotes;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.testconfig.GraphQlResponses;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.core.publisher.Mono;

/**
 * A send that reconciles an uncertain write can end in its restore check. The copies that check recovers must then
 * resolve that write, or the uncertain write blocks its work-target lane for every later copy on that work.
 */
class RestoreSettlesAnUncertainWriteTest extends AbstractFeedbackRestoreIntegrationTest {
    private static final String TARGET = "github:123#31";

    @Autowired
    private WebTestClient client;

    @Autowired
    private List<DeliveryMarkers> markerReaders;

    @MockitoSpyBean
    private ActiveScmConnections connections;

    @MockitoSpyBean
    private RepositoryRepository repositories;

    @MockitoBean
    private GitHubGraphQlClientProvider github;

    @MockitoBean
    private GitLabGraphQlClientProvider gitlab;

    @ParameterizedTest(name = "every copy found: {0}")
    @ValueSource(booleans = {true, false})
    void shouldResolveTheUncertainWriteOnlyWhenEveryStartedCopyIsRecovered(boolean everyCopyFound) {
        prepare(true);
        var uncertain = leaveBothCopiesUncertain();
        String lane = (String) Objects.requireNonNull(action(uncertain).get("lane_key"));
        assertThat(lane).isEqualTo("work-target:" + workspace.getId() + ":" + TARGET);
        assertThat(action(uncertain)).containsEntry("state", "UNCERTAIN");
        var reconciling = reconcilingSend(uncertain);
        var summary = startedMarker(children().getFirst());
        var note = startedMarker(children().get(1));
        markHistory(TARGET, everyCopyFound ? List.of(summary, note) : List.of(summary));

        settle(reconciling, () -> {}).run();

        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.POSTED);
        if (!everyCopyFound) {
            // The note may still be on the work: the reconciling send reads it back and decides.
            assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
            assertThat(resolution(uncertain)).isNull();
            return;
        }
        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(resolution(uncertain)).isEqualTo("FOUND");
        assertThat(context.getBean(RestoreCheckStore.class).lift()).isTrue();
        var later = new TransactionTemplate(transactionManager)
                .execute(status -> actions.enqueue(ActionRequest.keyedByIdempotency(
                        ActionKind.DELIVER_FEEDBACK,
                        workspace.getId(),
                        lane,
                        FeedbackSendQueue.lane(feedbackId) + ":later:POST",
                        mapper.createObjectNode().put("feedbackId", feedbackId.toString()),
                        new ActionRequest.Options(developerId, 8, null, null, new RestoreScope.Target(TARGET, AT)))));
        assertThat(ActionTestSupport.claimLane(jdbc, mapper, lane, context))
                .hasValueSatisfying(attempt -> assertThat(attempt.id()).isEqualTo(later));
    }

    @Test
    void shouldLeaveTheUncertainWriteUnresolvedWhenOnlyTheLaneMatchesTheLostNote() {
        prepare(true);
        var uncertain = leaveBothCopiesUncertain();
        var reconciling = reconcilingSend(uncertain);
        var summary = startedMarker(children().getFirst());
        var note = children().get(1);
        markHistory(TARGET, List.of(summary, laterNote(note)));

        settle(reconciling, () -> {}).run();

        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(copies.findById(note.getId()).orElseThrow()).satisfies(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
            assertThat(copy.getExternalRef()).isNull();
        });
        assertThat(resolution(uncertain)).isNull();
    }

    @ParameterizedTest
    @WithAdminUser
    @EnumSource(
            value = IntegrationKind.class,
            names = {"GITLAB", "GITHUB"})
    void shouldShowAFileNoteWhenRestoreFindsTheStartedLineMarkerOnTheOverview(IntegrationKind kind) {
        String providerTarget = kind == IntegrationKind.GITLAB ? "gitlab:123!31" : TARGET;
        long workspaceId = workspace.getId();
        doReturn(Optional.of(providerTarget)).when(deliveryTargets).find(workspaceId, itemId);
        doReturn(Optional.of(new WorkRestoreTarget.Target(providerTarget, itemId, null, AT)))
                .when(restoreTargets)
                .restoreTarget(workspaceId, itemId);
        prepare(true);
        var uncertain = leaveBothCopiesUncertain();
        var summary = children().getFirst();
        var note = children().get(1);
        assertThat(note.getKind()).isEqualTo(FeedbackCopyKind.LINE_NOTE);
        assertThat(note.getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
        assertThat(note.getExternalRef()).isNull();
        String noteMarker = Objects.requireNonNull(note.getWriteMarker());
        assertThat(noteMarker).contains("part=line-1");
        String externalRef = providerOverview(kind, Objects.requireNonNull(summary.getWriteMarker()), noteMarker);
        var reconciling = reconcilingSend(uncertain);
        var reader = DeliveryMarkers.readerOf(DeliveryMarkers.WorkItem.class, markerReaders)
                .orElseThrow();

        settle(reconciling, reader, () -> {}).run();

        assertThat(action(reconciling)).containsEntry("restore_outcome", "FOUND");
        assertThat(resolution(uncertain)).isEqualTo("FOUND");
        assertThat(children().getFirst().getKind()).isEqualTo(FeedbackCopyKind.SUMMARY);
        assertThat(copies.findById(note.getId()).orElseThrow()).satisfies(recovered -> {
            assertThat(recovered.getState()).isEqualTo(FeedbackCopyState.POSTED);
            assertThat(recovered.getExternalRef()).isEqualTo(externalRef);
            assertThat(recovered.getWriteMarker()).isEqualTo(noteMarker);
            assertThat(recovered.getKind()).isEqualTo(FeedbackCopyKind.FILE_NOTE);
        });

        UUID page = feedback.saveAndFlush(Feedback.builder()
                        .id(UUID.randomUUID())
                        .workspaceId(workspaceId)
                        .reviewId(reviewId)
                        .developerId(developerId)
                        .destination(FeedbackDestination.PRACTICE_PAGE)
                        .state(FeedbackState.READY)
                        .body("Add a focused regression test.")
                        .createdAt(AT)
                        .build())
                .getId();
        client.get()
                .uri("/workspaces/" + workspace.getWorkspaceSlug() + "/practices/feedback/" + page + "/card")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.copyState")
                .isEqualTo("POSTED")
                .jsonPath("$.copies[1].id")
                .isEqualTo(note.getId().toString())
                .jsonPath("$.copies[1].kind")
                .isEqualTo("FILE_NOTE");
    }

    private String providerOverview(IntegrationKind kind, String summaryMarker, String noteMarker) {
        long workspaceId = workspace.getId();
        boolean gitLab = kind == IntegrationKind.GITLAB;
        String origin = gitLab ? ScriptedGitLabNotes.SERVER : "https://github.com";
        var provider = gitLab
                ? gitProviderRepository
                        .findByTypeAndServerUrl(IdentityProviderType.GITLAB, origin)
                        .orElseGet(() ->
                                gitProviderRepository.save(new IdentityProvider(IdentityProviderType.GITLAB, origin)))
                : ensureGitHubProvider();
        ConnectionConfig config = gitLab
                ? new ConnectionConfig.GitLabConfig(origin, 123L, null, Set.of(), null)
                : new ConnectionConfig.GitHubAppConfig(1L, "group", origin, Set.of());
        var credential = new ActiveScm(1L, 0L, kind, config, new BearerToken("synthetic-token", null));
        doReturn(Optional.of(credential)).when(connections).withReadOnlyToken(workspaceId);
        doReturn(true).when(connections).isCurrent(workspaceId, credential);
        doReturn(List.of("group/project"))
                .when(repositories)
                .findMonitoredPaths(workspaceId, 123L, Objects.requireNonNull(provider.getId()));

        var gql = mock(HttpGraphQlClient.class);
        var request = mock(GraphQlClient.RequestSpec.class, RETURNS_SELF);
        when(gql.document(anyString())).thenReturn(request);
        if (gitLab) {
            when(gitlab.forRestoreRead(credential)).thenReturn(gql);
            String author = "gid://gitlab/User/17";
            String noteRef = "gid://gitlab/DiscussionNote/2";
            var summary = gitLabNote("gid://gitlab/Note/1", author, "Review summary\n\n" + summaryMarker);
            var note = gitLabNote(
                    noteRef,
                    author,
                    "[src/A.java:10–12](/group/project/-/blob/base/src/A.java#L10-12)\n\n" + noteMarker);
            note.put("discussion", Map.of("id", "gid://gitlab/Discussion/d2"));
            when(request.execute())
                    .thenReturn(Mono.just(GraphQlResponses.of(
                            Map.of(
                                    "currentUser",
                                    Map.of("id", author),
                                    "project",
                                    Map.of(
                                            "id",
                                            "gid://gitlab/Project/123",
                                            "target",
                                            Map.of(
                                                    "notes",
                                                    Map.of(
                                                            "nodes",
                                                            List.of(summary, note),
                                                            "pageInfo",
                                                            Map.of("hasPreviousPage", false))))),
                            List.of())));
            return noteRef;
        }

        when(github.forRestoreRead(credential)).thenReturn(gql);
        String noteRef = "issue-comment-2";
        var note = Map.of(
                "id",
                noteRef,
                "body",
                "[src/A.java:10–12](/group/project/blob/base/src/A.java#L10-L12)\n\n" + noteMarker,
                "viewerDidAuthor",
                true);
        var summary = Map.of("id", "review-1", "body", "Review summary\n\n" + summaryMarker, "viewerDidAuthor", true);
        when(request.execute())
                .thenReturn(gitHubPage("comments", List.of(note)))
                .thenReturn(gitHubPage("reviews", List.of(summary)))
                .thenReturn(gitHubPage("reviewThreads", List.of()));
        return noteRef;
    }

    private static Map<String, @Nullable Object> gitLabNote(String ref, String author, String body) {
        var note = new HashMap<String, @Nullable Object>();
        note.put("id", ref);
        note.put("author", Map.of("id", author));
        note.put("body", body);
        note.put("position", null);
        return note;
    }

    private static Mono<ClientGraphQlResponse> gitHubPage(String connection, List<Map<String, ?>> nodes) {
        return Mono.just(GraphQlResponses.of(
                Map.of(
                        "repository",
                        Map.of(
                                "databaseId",
                                123,
                                "target",
                                Map.of(
                                        "__typename",
                                        "PullRequest",
                                        connection,
                                        Map.of("nodes", nodes, "pageInfo", Map.of("hasNextPage", false))))),
                List.of()));
    }

    @ParameterizedTest(name = "legacy lane receipt stored: {0}")
    @ValueSource(booleans = {false, true})
    void shouldReadBackTheOldNoteWhenAReconcilingSendHasNoProofForIt(boolean legacyReceipt) {
        prepare(true);
        long workspaceId = workspace.getId();
        var uncertain = leaveBothCopiesUncertain();
        var reconciling = reconcilingSend(uncertain);
        var summary = children().getFirst();
        var note = children().get(1);
        var summaryMarker = startedMarker(summary);
        var later = laterNote(note);
        markHistory(TARGET, List.of(summaryMarker, later));
        settle(reconciling, () -> {}).run();
        assertThat(action(reconciling)).containsEntry("restore_outcome", "ABSENT");

        if (legacyReceipt) {
            // Reproduce the receipt that a check could have stored from the later note before this fix.
            new TransactionTemplate(transactionManager)
                    .executeWithoutResult(status -> assertThat(copies.recoverPosted(
                                    workspaceId,
                                    feedbackId,
                                    note.getId(),
                                    later.nativeRef(),
                                    later.threadRef(),
                                    Instant.now(),
                                    false))
                            .isOne());
        }
        assertThat(context.getBean(RestoreCheckStore.class).lift()).isTrue();
        var writer = mock(LineNoteWriter.class);
        when(writer.kind()).thenReturn(IntegrationKind.GITHUB);
        when(writer.findPosted(eq(target), any()))
                .thenReturn(List.of(new CopyReceipt(
                        summary.getId(),
                        CopyDisposition.PRESERVED_EXISTING,
                        summaryMarker.nativeRef(),
                        null,
                        true,
                        null)));

        due();
        newSender(writer).send(workspaceId, feedbackId);

        verify(writer)
                .findPosted(
                        eq(target),
                        argThat(publication -> publication.notes().size() == 1
                                && publication.notes().getFirst().copyId().equals(note.getId())
                                && publication.notes().getFirst().writeMarker().equals(note.getWriteMarker())));
        verify(writer, never()).postPackage(any(), any(), any());
        assertThat(resolution(uncertain)).isNull();
    }

    private DeliveryMarkers.Marker laterNote(FeedbackCopy note) {
        // The newer feedback's rows were lost in the restore. Its note still exists on the same lane.
        var original = startedMarker(note);
        int generation = Objects.requireNonNull(original.gen()) + 1;
        var newerKey = deliveryKey(TARGET, FeedbackSendAction.POST, generation);
        return marker(TARGET, newerKey, generation, Objects.requireNonNull(original.part()));
    }

    /** Holds the restore barrier, rechecks the feedback, and returns the send that reconciles {@code uncertain}. */
    private UUID reconcilingSend(UUID uncertain) {
        barrier(false);
        store.recheck(workspace.getId(), feedbackId, developerId);
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM agent_action WHERE workspace_id=? AND payload->>'reconciles'=?",
                UUID.class,
                workspace.getId(),
                uncertain.toString()));
    }

    /** Starts both copies and ends the send on its last attempt without a receipt, so its write stays uncertain. */
    private UUID leaveBothCopiesUncertain() {
        var owner = claimSend(feedbackId);
        var copyIds = children().stream().map(FeedbackCopy::getId).toList();
        assertThat(owner.fence()
                        .beginWrite(() -> transactions.fence(workspace.getId(), feedbackId, owner, copyIds, List.of())))
                .isTrue();
        finishSend(feedbackId, owner, true);
        return owner.id();
    }

    /** The marker that the copy's started write left on the work. */
    private DeliveryMarkers.Marker startedMarker(FeedbackCopy copy) {
        var written = DeliveryKeys.workMarkerOf(Objects.requireNonNull(copy.getWriteMarker()))
                .orElseThrow();
        return marker(TARGET, written.key(), Objects.requireNonNull(written.gen()), written.part());
    }

    private @Nullable String resolution(UUID actionId) {
        return jdbc.queryForObject(
                "SELECT uncertainty_resolution FROM agent_action WHERE id = ?", String.class, actionId);
    }
}
