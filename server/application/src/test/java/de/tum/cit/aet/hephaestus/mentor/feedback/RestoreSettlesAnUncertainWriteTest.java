package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionRequest;
import de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryMarkers;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreCheckStore;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreScope;
import de.tum.cit.aet.hephaestus.delivery.scm.gitlab.feedback.ScriptedGitLabNotes;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyDisposition;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.delivery.spi.LineNoteWriter;
import de.tum.cit.aet.hephaestus.delivery.spi.WorkRestoreTarget;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGitHub;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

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

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private CredentialBundleConverter credentials;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private ScriptedGitHub github;

    @Autowired
    private ScriptedGitLabNotes gitlab;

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

    /**
     * The person withdrew the copy from its card while its write was uncertain. The restore check finds both started
     * copies on the work, so the withdrawal queues their retraction, and the command waits for it.
     */
    @Test
    void shouldQueueTheRetractionAndKeepThePendingWithdrawWhenTheRestoreCheckRecoversTheStartedCopies() {
        prepare(true);
        long workspaceId = workspace.getId();
        var uncertain = leaveBothCopiesUncertain();
        var reconciling = reconcilingSend(uncertain);
        UUID operationId = pendingWithdraw();
        markHistory(
                TARGET,
                List.of(
                        startedMarker(children().getFirst()),
                        startedMarker(children().get(1))));

        settle(reconciling, markerReader, () -> {}).run();

        assertThat(action(reconciling)).containsEntry("restore_outcome", "FOUND");
        assertThat(resolution(uncertain)).isEqualTo("FOUND");
        assertThat(children()).allSatisfy(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.POSTED);
            assertThat(copy.getExternalRef()).isNotNull();
        });
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM agent_action WHERE workspace_id=? AND starts_with(idempotency_key, ?)"
                                + " AND idempotency_key LIKE '%:RETRACT' AND ended_at IS NULL",
                        Long.class, workspaceId, FeedbackSendQueue.lane(feedbackId) + ":"))
                .as("the withdrawal queues the retraction of the recovered copies")
                .isOne();
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForMap(
                                "SELECT state,reason,settled_at FROM card_command WHERE workspace_id=? AND operation_id=?",
                                workspaceId,
                                operationId))
                .containsEntry("state", "PENDING")
                .containsEntry("reason", null)
                .containsEntry("settled_at", null);
        assertThat(jdbc.queryForObject(
                        "SELECT action FROM feedback_decision WHERE workspace_id=? AND feedback_id=?"
                                + " ORDER BY decided_at DESC, id DESC LIMIT 1",
                        String.class,
                        workspaceId,
                        feedbackId))
                .isEqualTo("WITHDRAW");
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
        int number = ThreadLocalRandom.current().nextInt(1_000_000, Integer.MAX_VALUE);
        String project = monitorRestoreProject(kind, number);
        String providerTarget =
                kind == IntegrationKind.GITLAB ? "gitlab:" + number + "!" + number : "github:" + number + "#" + number;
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
        String externalRef =
                postOverview(kind, project, number, Objects.requireNonNull(summary.getWriteMarker()), noteMarker);
        var reconciling = reconcilingSend(uncertain);
        var reader = DeliveryMarkers.readerOf(DeliveryMarkers.WorkItem.class, markerReaders)
                .orElseThrow();

        settle(reconciling, reader, () -> {}).run();

        assertThat(action(reconciling)).containsEntry("restore_outcome", "FOUND");
        assertThat(resolution(uncertain)).isEqualTo("FOUND");
        assertThat(children().getFirst().getKind()).isEqualTo(FeedbackCopyKind.SUMMARY);
        var recovered = copies.findById(note.getId()).orElseThrow();
        assertThat(recovered.getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(recovered.getExternalRef()).isEqualTo(externalRef);
        assertThat(recovered.getWriteMarker()).isEqualTo(noteMarker);
        assertAll(
                () -> assertThat(recovered.getKind()).isEqualTo(FeedbackCopyKind.FILE_NOTE),
                () -> assertFileNoteCard(note.getId()));
    }

    private void assertFileNoteCard(UUID noteId) {
        UUID page = feedback.saveAndFlush(Feedback.builder()
                        .id(UUID.randomUUID())
                        .workspaceId(workspace.getId())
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
                .isEqualTo(noteId.toString())
                .jsonPath("$.copies[1].kind")
                .isEqualTo("FILE_NOTE");
    }

    private String monitorRestoreProject(IntegrationKind kind, int number) {
        boolean isGitLab = kind == IntegrationKind.GITLAB;
        String origin = isGitLab ? ScriptedGitLabNotes.SERVER : "https://github.com";
        var provider = isGitLab
                ? gitProviderRepository
                        .findByTypeAndServerUrl(IdentityProviderType.GITLAB, origin)
                        .orElseGet(() ->
                                gitProviderRepository.save(new IdentityProvider(IdentityProviderType.GITLAB, origin)))
                : ensureGitHubProvider();
        String owner = workspace.getAccountLogin();
        ConnectionConfig config =
                isGitLab ? new GitLabConfig(origin, (long) number, null) : new GitHubPatConfig(origin);
        var connection = new Connection(workspace.getId(), kind, config);
        connection.setCredentials(new BearerToken("restore-test-token", null), credentials);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);

        String name = "restore-" + number;
        String project = owner + "/" + name;
        var repository = new Repository();
        repository.setNativeId((long) number);
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository.setName(name);
        repository.setNameWithOwner(project);
        repository.setHtmlUrl(origin + "/" + project);
        repository.setDefaultBranch("main");
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository.setPushedAt(AT);
        repositories.saveAndFlush(repository);
        monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(workspace, project, number));
        return project;
    }

    private String postOverview(
            IntegrationKind kind, String project, int number, String summaryMarker, String noteMarker) {
        String summary = "Review summary\n\n" + summaryMarker;
        if (kind == IntegrationKind.GITLAB) {
            gitlab.restoreProject(project, number, number);
            String thread = ScriptedGitLabNotes.mergeRequest(number);
            gitlab.threads().append(thread, "gid://gitlab/Note/", summary);
            return gitlab.threads()
                    .append(
                            thread,
                            "gid://gitlab/DiscussionNote/",
                            "[src/A.java:10–12](/" + project + "/-/blob/base/src/A.java#L10-12)\n\n" + noteMarker);
        }

        github.restoreRepository(project, number);
        String thread = ScriptedGitHub.pullRequest(project, number);
        github.threads().append(thread, "IC_", summary);
        return github.threads()
                .append(
                        thread,
                        "IC_",
                        "[src/A.java:10–12](/" + project + "/blob/base/src/A.java#L10-L12)\n\n" + noteMarker);
    }

    @Test
    void shouldReadBackTheOldNoteWhenAReconcilingSendHasNoProofForIt() {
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

    /**
     * Two accounts of the author join the claimed account after a write started. The action moved with each join and
     * kept its lane and keys, so the restore check reads the lane of the comment from its stored marker, and finds it.
     */
    @Test
    void shouldFindTheStartedCopyByItsOriginalMarkerAfterTwoJoins() {
        long claimed = developerId;
        var identity = prepareForAnUnclaimedAuthor();
        var uncertain = leaveBothCopiesUncertain();
        var copy = children().getFirst();
        var written = DeliveryKeys.workMarkerOf(Objects.requireNonNull(copy.getWriteMarker()))
                .orElseThrow();
        claimAuthor(claimed, identity);
        claimAnotherAccountOfTheAuthor(claimed);
        assertThat(written.lane()).isNotEqualTo(lane(TARGET));
        assertThat(action(uncertain))
                .containsEntry("subject_account_id", claimed)
                .containsEntry("state", "UNCERTAIN");
        var reconciling = reconcilingSend(uncertain);
        markHistory(
                TARGET,
                List.of(new DeliveryMarkers.Marker(
                        written.key(),
                        "ref-" + written.key(),
                        null,
                        written.lane(),
                        written.gen(),
                        written.part(),
                        null,
                        List.of(),
                        false)));

        settle(reconciling, () -> {}).run();

        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(children().getFirst().getExternalRef()).isEqualTo("ref-" + written.key());
        assertThat(resolution(uncertain)).isEqualTo("FOUND");
        assertThat(provider.summaryCreates).isZero();
    }

    /**
     * A comment queued for an unclaimed account was lost with the database, and the author claimed the account before
     * the restore. The copy never started, so its stored marker and the payload of its send still name the lane of the
     * unclaimed account. The restore check reads that lane, finds the comment at the provider, and posts nothing.
     */
    @Test
    void shouldFindAQueuedCopyByItsQueuedLaneAfterTheAuthorClaimsTheirAccount() {
        long claimed = developerId;
        var identity = prepareForAnUnclaimedAuthor();
        UUID queued = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM agent_action WHERE workspace_id=? AND kind='DELIVER_FEEDBACK'"
                        + " AND starts_with(idempotency_key, ?)",
                UUID.class,
                workspace.getId(),
                FeedbackSendQueue.lane(feedbackId) + ":"));
        var copy = children().getFirst();
        assertThat(copy.getWriteStartedAt()).isNull();
        var queuedMarker = DeliveryKeys.workMarkerOf(Objects.requireNonNull(copy.getWriteMarker()))
                .orElseThrow();
        claimAuthor(claimed, identity);
        assertThat(queuedMarker.lane()).isNotEqualTo(lane(TARGET));
        barrier(false);
        markPending(queued);
        markHistory(
                TARGET,
                List.of(new DeliveryMarkers.Marker(
                        queuedMarker.key(),
                        "ref-" + queuedMarker.key(),
                        null,
                        queuedMarker.lane(),
                        queuedMarker.gen(),
                        queuedMarker.part(),
                        null,
                        List.of(),
                        false)));

        settle(queued, () -> {}).run();

        assertThat(action(queued)).containsEntry("restore_outcome", "FOUND");
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(children().getFirst().getExternalRef()).isEqualTo("ref-" + queuedMarker.key());
        assertThat(provider.summaryCreates).isZero();
    }

    private DeliveryMarkers.Marker laterNote(FeedbackCopy note) {
        // The newer feedback's rows were lost in the restore. Its note still exists on the same lane.
        var original = startedMarker(note);
        int generation = Objects.requireNonNull(original.gen()) + 1;
        var newerKey = deliveryKey(TARGET, FeedbackSendAction.POST, generation);
        return marker(TARGET, newerKey, generation, Objects.requireNonNull(original.part()));
    }

    /**
     * The rows that the card's {@code WITHDRAW} stores for the copy: the person's decision and the open command of a
     * practice-page card.
     */
    private UUID pendingWithdraw() {
        long workspaceId = workspace.getId();
        UUID page = feedback.saveAndFlush(Feedback.builder()
                        .id(UUID.randomUUID())
                        .workspaceId(workspaceId)
                        .reviewId(reviewId)
                        .developerId(developerId)
                        .destination(FeedbackDestination.PRACTICE_PAGE)
                        .state(FeedbackState.DELIVERED)
                        .body("Add a focused regression test.")
                        .createdAt(AT)
                        .deliveredAt(AT)
                        .build())
                .getId();
        Instant confirmedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        jdbc.update(
                "INSERT INTO feedback_decision(id,workspace_id,feedback_id,action,actor_account_id,note,decided_at)"
                        + " VALUES(?,?,?,'WITHDRAW',?,'Withdrawn from the practice page.',?)",
                UUID.randomUUID(),
                workspaceId,
                feedbackId,
                developerId,
                Timestamp.from(confirmedAt));
        UUID operationId = UUID.randomUUID();
        // Its row security needs the workspace owner context that a card request sets, so the fixture writes as owner.
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "INSERT INTO card_command(operation_id,workspace_id,feedback_id,copy_feedback_id,command,state,"
                                + "confirmed_at) VALUES(?,?,?,?,'WITHDRAW','PENDING',?)",
                        operationId,
                        workspaceId,
                        page,
                        feedbackId,
                        Timestamp.from(confirmedAt));
        return operationId;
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
