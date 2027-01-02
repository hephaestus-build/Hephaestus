package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.spi.CommentBatch;
import de.tum.cit.aet.hephaestus.context.commands.spi.CommentTarget;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyDisposition;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyUpdateReceipt;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyWriteFence;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyWriteResult;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.context.commands.spi.InlineCommentWriter;
import de.tum.cit.aet.hephaestus.context.commands.spi.LiveHead;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery.FeedbackSendTransactions;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery.LookupPresence;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** What reading a comment back proves about a write that an earlier release started and got no answer for. */
class FeedbackRecheckIntegrationTest extends AbstractFeedbackDeliveryIntegrationTest {

    @Autowired
    WebTestClient client;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepAdviceWhenARetractionFindsTheCommentAlreadyMissing(boolean restoreUnconfirmed) {
        long ws = workspace.getId();
        prepare(false);
        sender.send(ws, feedbackId);
        var earlier = children().getFirst();
        if (restoreUnconfirmed) {
            UUID firstMark = mark(supportingCheck.getId());
            settleRetraction();
            remove(firstMark);
            PostgreSQLTestContainer.ownerJdbc()
                    .update(
                            "UPDATE comment_placement SET readback='TRANSIENT', seen='UNKNOWN' WHERE copy_id=?",
                            earlier.getId());
        }
        provider.physical.remove(earlier.getId());

        UUID mark = mark(supportingCheck.getId());
        settleRetraction();
        assertThat(children().getFirst().shownState()).isEqualTo(FeedbackCopyState.RETRACTED);
        assertThat(context.getBean(FeedbackReadService.class)
                        .detail(ws, feedbackId, QuoteAccess.CLOSED)
                        .markedComment())
                .isNull();
        remove(mark);

        var missing = children().getFirst();
        assertThat(missing.deletedOnWork()).isTrue();
        assertThat(missing.countsAsSaidOnWork()).isTrue();
        assertThat(missing.restoreUnconfirmed()).isFalse();
        assertThat(provider.summaryCreates).isOne();
        assertThat(provider.updates).isEqualTo(restoreUnconfirmed ? 2 : 1);
    }

    @Test
    void shouldNeverProveACopyAbsentWhileItsNotifyingRequestMayStillLand() {
        prepare(true);
        var staging = new StagingProvider();
        staging.loseNotify = true;
        newSender(staging).send(workspace.getId(), feedbackId);
        assertThat(children()).allSatisfy(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
            assertThat(copy.getWriteSentAt()).isNotNull();
        });

        // Readback finds nothing while the request may still land: the copies stay unresolved, and the send waits.
        due();
        newSender(staging).send(workspace.getId(), feedbackId);
        assertThat(current().getState()).isEqualTo(FeedbackState.UNCONFIRMED);
        assertThat(children()).allSatisfy(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
            assertThat(copy.getReadback()).isNotEqualTo(FeedbackCopyReadback.ABSENT);
        });

        // The request lands late, and the next readback finds it: one delivery, never a second post.
        staging.land();
        due();
        newSender(staging).send(workspace.getId(), feedbackId);
        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
        assertThat(children()).allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.POSTED));
        assertThat(staging.submissions).isEqualTo(1);
    }

    @Test
    void shouldNeverProveACopyAbsentWhileADraftCreationMayStillLand() {
        prepare(true);
        var staging = new StagingProvider();
        staging.loseStaging = true;
        newSender(staging).send(workspace.getId(), feedbackId);

        // Readback finds no draft yet, and the creation may still commit: the copies stay unresolved.
        due();
        newSender(staging).send(workspace.getId(), feedbackId);
        assertThat(current().getState()).isEqualTo(FeedbackState.UNCONFIRMED);
        assertThat(children())
                .allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED));

        // The draft commits late; once no request can land any more, readback deletes it and proves the copies absent.
        staging.landDrafts();
        settledWrites();
        due();
        newSender(staging).send(workspace.getId(), feedbackId);
        assertThat(staging.drafts).isEmpty();
        assertNotFound();
    }

    @Test
    void shouldWaitAFullSettleTimeForACopyWhoseWriteAnEarlierReleaseSentUnrecorded() {
        prepare(true);
        var staging = new StagingProvider();
        staging.loseNotify = true;
        newSender(staging).send(workspace.getId(), feedbackId);
        staging.inFlight.clear();
        // As an earlier release left it: the write started, and nobody recorded when it was sent.
        PostgreSQLTestContainer.ownerJdbc()
                .update("UPDATE comment_placement SET write_sent_at = NULL WHERE owner_id = ?", feedbackId);

        due();
        newSender(staging).send(workspace.getId(), feedbackId);

        assertThat(current().getState()).isEqualTo(FeedbackState.UNCONFIRMED);
        assertThat(children()).allSatisfy(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
            assertThat(copy.getWriteSentAt()).isNotNull();
        });
    }

    @Test
    void shouldProveACopyAbsentOnceItsNotifyingRequestCanNoLongerLand() {
        prepare(true);
        var staging = new StagingProvider();
        staging.loseNotify = true;
        newSender(staging).send(workspace.getId(), feedbackId);
        // The request ended without publishing anything, and the settle time has passed.
        staging.inFlight.clear();
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE comment_placement SET write_sent_at = ? WHERE owner_id = ?",
                        Timestamp.from(Instant.now()
                                .minus(FeedbackSendTransactions.WRITE_SETTLED)
                                .minusSeconds(60)),
                        feedbackId);

        due();
        newSender(staging).send(workspace.getId(), feedbackId);

        assertNotFound();
    }

    /** The copies may have been on the work, so they are not withheld: withheld would say never sent. */
    private void assertNotFound() {
        assertThat(current().getState()).isEqualTo(FeedbackState.UNCONFIRMED);
        assertThat(children()).hasSize(2).allSatisfy(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.FAILED);
            assertThat(copy.getStopReason()).isNull();
            assertThat(copy.getReadback()).isEqualTo(FeedbackCopyReadback.ABSENT);
            assertThat(copy.getWriteStartedAt()).isNotNull();
        });
    }

    /**
     * Stages a package as private drafts that notify nobody, then publishes it with one submission, as GitHub and
     * GitLab do. Readback deletes a draft that a stop left behind.
     */
    private static final class StagingProvider implements InlineCommentWriter {
        final Map<UUID, String> drafts = new LinkedHashMap<>();
        final Map<UUID, String> published = new LinkedHashMap<>();
        final Map<UUID, String> inFlight = new LinkedHashMap<>();
        int submissions;
        /** The next notifying request loses its answer and stays in flight until {@link #land}. */
        boolean loseNotify;

        /** The next staging request loses its answer, and its drafts appear only at {@link #landDrafts}. */
        boolean loseStaging;

        final Map<UUID, String> lateDrafts = new LinkedHashMap<>();

        @Override
        public IntegrationKind kind() {
            return IntegrationKind.GITHUB;
        }

        @Override
        public LiveHead liveHead(CommentTarget target) {
            return LiveHead.CURRENT;
        }

        @Override
        public CopyWriteResult postPackage(CommentTarget target, CommentBatch publication, CopyWriteFence fence) {
            if (!fence.beforeCreate(publication.copyIds(), List.of())) return CopyWriteResult.of(List.of());
            if (loseStaging) {
                publication.copyIds().forEach(id -> lateDrafts.put(id, "draft"));
                return publication.attempted();
            }
            publication.copyIds().forEach(id -> drafts.put(id, "draft"));
            submissions++;
            if (loseNotify) {
                publication.copyIds().forEach(id -> inFlight.put(id, Objects.requireNonNull(drafts.remove(id))));
                return publication.attempted();
            }
            publication.copyIds().forEach(id -> published.put(id, Objects.requireNonNull(drafts.remove(id))));
            return CopyWriteResult.of(receipts(publication));
        }

        /** The staging requests complete on the provider after their answers were lost. */
        void landDrafts() {
            drafts.putAll(lateDrafts);
            lateDrafts.clear();
        }

        /** The request in flight completes on the provider, after its answer was lost. */
        void land() {
            published.putAll(inFlight);
            inFlight.clear();
        }

        @Override
        public List<CopyReceipt> findPosted(CommentTarget target, CommentBatch publication) {
            publication.copyIds().forEach(drafts::remove);
            return receipts(publication);
        }

        private List<CopyReceipt> receipts(CommentBatch publication) {
            return publication.copyIds().stream()
                    .filter(published::containsKey)
                    .map(id -> new CopyReceipt(
                            id, CopyDisposition.POSTED, id.toString(), "https://example.test/" + id, true, null))
                    .toList();
        }

        @Override
        public List<CopyUpdateReceipt> retract(CommentTarget target, List<CopyReceipt> copies) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<CopyUpdateReceipt> delete(CommentTarget target, List<CopyReceipt> copies) {
            throw new UnsupportedOperationException();
        }
    }

    @ParameterizedTest
    @EnumSource(LookupPresence.class)
    void shouldRecheckAnUnknownWriteOnlyByReadingItBack(LookupPresence presence) {
        settledUnknown();
        var summary = children().getFirst();
        if (presence == LookupPresence.FOUND)
            provider.physical.put(summary.getId(), current().getBody());
        provider.readback = presence == LookupPresence.UNKNOWN ? LookupPresence.UNKNOWN : LookupPresence.FOUND;
        store.recheck(workspace.getId(), feedbackId, developerId);
        settledWrites();
        due();
        newSender().send(workspace.getId(), feedbackId);
        assertThat(provider.summaryCreates).isZero();
        assertThat(provider.noteCreates).isZero();
        var after = children();
        assertThat(after.getFirst().getId()).isEqualTo(summary.getId());
        assertThat(after.getFirst().getWriteKey()).isEqualTo(summary.getWriteKey());
        assertThat(after.getFirst().getWriteStartedAt()).isEqualTo(summary.getWriteStartedAt());
        assertThat(after.getFirst().getState())
                .isEqualTo(
                        switch (presence) {
                            case FOUND -> FeedbackCopyState.POSTED;
                            case ABSENT -> FeedbackCopyState.FAILED;
                            case UNKNOWN -> FeedbackCopyState.WRITE_STARTED;
                        });
        // A recheck only reads the started write back; the note that the earlier release never wrote is withheld.
        assertThat(after.get(1).getState()).isEqualTo(FeedbackCopyState.WITHHELD);
        assertThat(after.get(1).getWriteStartedAt()).isNull();
        var send = sends.findById(feedbackId).orElseThrow();
        if (presence == LookupPresence.UNKNOWN)
            assertThat(send.getAttempts()).as("the readback is a new send").isOne();
        else assertThat(send.getState()).isEqualTo(FeedbackSendState.DONE);
    }

    @ParameterizedTest
    @EnumSource(LookupPresence.class)
    void shouldRecheckAWithdrawnUnknownWriteWithoutCreatingAnotherCopy(LookupPresence presence) {
        settledUnknown();
        var summary = children().getFirst();
        withdraw();
        assertThat(visibility.withdrawn(workspace.getId(), feedbackId)).isTrue();
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
        if (presence == LookupPresence.FOUND)
            provider.physical.put(summary.getId(), current().getBody());
        provider.readback = presence == LookupPresence.UNKNOWN ? LookupPresence.UNKNOWN : LookupPresence.FOUND;

        store.recheck(workspace.getId(), feedbackId, developerId);
        assertThat(recheckAudit(workspace.getId()))
                .singleElement()
                .satisfies(row -> assertThat(
                                Objects.requireNonNull(mapper.readTree(String.valueOf(row.get("new_value"))))
                                        .path("withdrawn")
                                        .asBoolean())
                        .isTrue());
        settledWrites();
        due();
        newSender().send(workspace.getId(), feedbackId);
        assertThat(provider.summaryCreates).isZero();
        assertThat(provider.noteCreates).isZero();
        var after = children();
        assertThat(after.getFirst().getId()).isEqualTo(summary.getId());
        assertThat(after.getFirst().getWriteKey()).isEqualTo(summary.getWriteKey());
        assertThat(after.getFirst().getWriteStartedAt()).isEqualTo(summary.getWriteStartedAt());
        assertThat(after.get(1).getState()).isEqualTo(FeedbackCopyState.WITHHELD);
        assertThat(after.get(1).getWriteStartedAt()).isNull();
        assertThat(visibility.withdrawn(workspace.getId(), feedbackId)).isTrue();
        if (presence == LookupPresence.FOUND) {
            var correction = sends.findById(feedbackId).orElseThrow();
            assertThat(correction.getAction()).isEqualTo(FeedbackSendAction.RETRACT);
            assertThat(correction.getState()).isEqualTo(FeedbackSendState.PENDING);
            due();
            newSender().send(workspace.getId(), feedbackId);
            assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.RETRACTED);
            assertThat(provider.updates).isEqualTo(1);
            assertThat(provider.summaryCreates).isZero();
            assertThat(provider.noteCreates).isZero();
        } else if (presence == LookupPresence.ABSENT) {
            assertThat(after.getFirst().getState()).isEqualTo(FeedbackCopyState.FAILED);
            assertThat(after.getFirst().getReadback()).isEqualTo(FeedbackCopyReadback.ABSENT);
        } else {
            assertThat(after.getFirst().getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
            assertThat(after.getFirst().getReadback()).isNotEqualTo(FeedbackCopyReadback.ABSENT);
        }
    }

    @ParameterizedTest
    @CsvSource({
        "WITHDRAWAL, FOUND",
        "WITHDRAWAL, ABSENT",
        "WITHDRAWAL, UNKNOWN",
        "INCORRECT_MARK, FOUND",
        "INCORRECT_MARK, ABSENT",
        "INCORRECT_MARK, UNKNOWN"
    })
    void shouldSettleAnUnknownNoteBeforeTheRetractionOfItsPostedSummary(
            Correction correction, LookupPresence presence) {
        prepare(true);
        var summary = children().getFirst();
        var note = children().get(1);
        settledPartialPackage(summary, note);
        var started = children().get(1);
        if (correction == Correction.WITHDRAWAL) withdraw();
        else mark(supportingCheck.getId());
        // The retraction replaced the post, and waits until the started note is proved (ADR 0151 decision 2).
        assertThat(sends.findById(feedbackId).orElseThrow().getAction()).isEqualTo(FeedbackSendAction.RETRACT);
        assertThat(Boolean.TRUE.equals(new TransactionTemplate(transactionManager)
                        .execute(status -> sendQueue.awaitingWriteProof(
                                sends.findById(feedbackId).orElseThrow()))))
                .isTrue();
        due();
        newSender().send(workspace.getId(), feedbackId);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(provider.updates).isZero();
        if (presence == LookupPresence.FOUND) provider.physical.put(note.getId(), note.getBody());
        provider.readback = presence == LookupPresence.UNKNOWN ? LookupPresence.UNKNOWN : LookupPresence.FOUND;

        assertThatCode(() -> store.recheck(workspace.getId(), feedbackId, developerId))
                .doesNotThrowAnyException();
        assertThat(recheckAudit(workspace.getId())).singleElement().satisfies(row -> {
            assertThat(Objects.requireNonNull(mapper.readTree(String.valueOf(row.get("old_value"))))
                            .path("action")
                            .asString())
                    .isEqualTo("RETRACT");
            assertThat(Objects.requireNonNull(mapper.readTree(String.valueOf(row.get("new_value"))))
                            .path("action")
                            .asString())
                    .isEqualTo("POST");
        });
        settledWrites();
        due();
        newSender().send(workspace.getId(), feedbackId);
        assertThat(provider.summaryCreates).isZero();
        assertThat(provider.noteCreates).isZero();
        var after = children();
        assertThat(after.get(1).getId()).isEqualTo(started.getId());
        assertThat(after.get(1).getWriteKey()).isEqualTo(started.getWriteKey());
        assertThat(after.get(1).getWriteStartedAt()).isEqualTo(started.getWriteStartedAt());
        switch (presence) {
            case FOUND -> {
                assertThat(after.get(1).getState()).isEqualTo(FeedbackCopyState.POSTED);
                settleRetraction();
                assertThat(children()).extracting(FeedbackCopy::getState).containsOnly(FeedbackCopyState.RETRACTED);
                assertThat(provider.physical).containsEntry(note.getId(), "This feedback was withdrawn.");
                assertThat(provider.summaryCreates).isZero();
                assertThat(provider.noteCreates).isZero();
            }
            case ABSENT -> {
                // The mark refuses the note now, but the note may have been on the work, so it is not withheld.
                assertThat(after.get(1).getState()).isEqualTo(FeedbackCopyState.FAILED);
                assertThat(after.get(1).getReadback()).isEqualTo(FeedbackCopyReadback.ABSENT);
                settleRetraction();
                assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.RETRACTED);
            }
            case UNKNOWN -> {
                assertThat(after.get(1).getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
                assertThat(after.get(1).getReadback()).isNotEqualTo(FeedbackCopyReadback.ABSENT);
                assertThat(after.getFirst().getState()).isEqualTo(FeedbackCopyState.POSTED);
            }
        }
    }

    @Test
    void shouldRefuseARecheckWithoutAnUnknownWriteOrWhileItsSendIsOpen() {
        prepare(true);
        assertThatThrownBy(() -> store.recheck(workspace.getId(), feedbackId, developerId))
                .isInstanceOf(ResponseStatusException.class);
        settledUnknownFromPrepared();
        store.recheck(workspace.getId(), feedbackId, developerId);
        assertThatThrownBy(() -> store.recheck(workspace.getId(), feedbackId, developerId))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> store.retry(workspace.getId(), feedbackId, developerId))
                .isInstanceOf(ResponseStatusException.class);
        // Only the accepted request reached the audit trail; the refused ones rolled back.
        assertThat(recheckAudit(workspace.getId())).hasSize(1);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.PLANNED);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @WithAdminUser
    void shouldRecordWhoAskedForARecheckOnTheConfigurationAuditTrail(boolean withdrawn) {
        settledUnknown();
        if (withdrawn) withdraw();
        client.post()
                .uri(route() + "/" + feedbackId + "/recheck")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isAccepted()
                .expectBody()
                .jsonPath("$.state")
                .exists();
        var rows = recheckAudit(workspace.getId());
        assertThat(rows).singleElement().satisfies(row -> {
            assertThat(row.get("actor_account_id")).isEqualTo(developerId);
            assertThat(row.get("entity_id")).isEqualTo(feedbackId.toString());
            assertThat(row.get("action")).isEqualTo("UPDATED");
            assertThat(row.get("occurred_at")).isNotNull();
            var snapshot = Objects.requireNonNull(mapper.readTree(String.valueOf(row.get("new_value"))));
            assertThat(snapshot.path("state").asString()).isEqualTo("PENDING");
            assertThat(snapshot.path("withdrawn").asBoolean()).isEqualTo(withdrawn);
        });
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.PENDING);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
    }

    @Test
    @WithAdminUser
    void shouldNotRecheckAnotherWorkspacesFeedback() {
        settledUnknown();
        var other = createWorkspace(
                "recheck-other", "Other workspace", "recheck-org", AccountType.ORG, persistUser("other-owner"));
        ensureAdminMembership(other);
        client.post()
                .uri("/workspaces/" + other.getWorkspaceSlug() + "/practices/reviews/feedback/" + feedbackId
                        + "/recheck")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(recheckAudit(workspace.getId())).isEmpty();
        assertThat(recheckAudit(other.getId())).isEmpty();
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
    }

    @Test
    @WithMentorUser
    void shouldRequireWorkspaceAdministrationToRecheck() {
        settledUnknown();
        ensureMembership(workspace, persistUser("mentor"), Membership.WorkspaceRole.MEMBER);
        client.post()
                .uri(route() + "/" + feedbackId + "/recheck")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        assertThat(recheckAudit(workspace.getId())).isEmpty();
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
    }

    /** The fixture piece: its summary write started and its send settled at the readback limit; its note planned. */
    private void settledUnknown() {
        prepare(true);
        settledUnknownFromPrepared();
    }

    private void settledUnknownFromPrepared() {
        var owner = owner(feedbackId);
        var summary = children().getFirst();
        // The last release started its action together with its first copies.
        assertThat(owner.fence()
                        .beginWrite(() -> EarlierFeedback.startWrite(
                                context, workspace.getId(), feedbackId, List.of(summary.getId()))))
                .isTrue();
        finishSend(feedbackId, owner, true);
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.PLANNED);
    }

    /** A posted summary and a note whose write stayed unknown after the post settled its readbacks. */
    private void settledPartialPackage(FeedbackCopy summary, FeedbackCopy note) {
        var owner = owner(feedbackId);
        assertThat(owner.fence()
                        .beginWrite(() -> EarlierFeedback.startWrite(
                                context, workspace.getId(), feedbackId, List.of(summary.getId()))))
                .isTrue();
        provider.physical.put(summary.getId(), current().getBody());
        transactions.receipt(
                workspace.getId(),
                feedbackId,
                owner,
                List.of(new CopyReceipt(
                        summary.getId(),
                        CopyDisposition.POSTED,
                        summary.getId().toString(),
                        "https://example.test/comments/" + summary.getId(),
                        true,
                        null)));
        assertThat(EarlierFeedback.startWrite(context, workspace.getId(), feedbackId, List.of(note.getId())))
                .isTrue();
        finishSend(feedbackId, owner, true);
        var post = sends.findById(feedbackId).orElseThrow();
        assertThat(post.getAction()).isEqualTo(FeedbackSendAction.POST);
        assertThat(post.getState()).isEqualTo(FeedbackSendState.DONE);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
    }

    private void settleRetraction() {
        for (int attempt = 0;
                attempt < 10 && sends.findById(feedbackId).orElseThrow().getState() != FeedbackSendState.DONE;
                attempt++) {
            due();
            newSender().send(workspace.getId(), feedbackId);
        }
        var retraction = sends.findById(feedbackId).orElseThrow();
        assertThat(retraction.getAction()).isEqualTo(FeedbackSendAction.RETRACT);
        assertThat(retraction.getState()).isEqualTo(FeedbackSendState.DONE);
    }

    private enum Correction {
        WITHDRAWAL,
        INCORRECT_MARK
    }

    private String route() {
        return "/workspaces/" + workspace.getWorkspaceSlug() + "/practices/reviews/feedback";
    }

    private List<Map<String, @Nullable Object>> recheckAudit(long workspace) {
        return jdbc.queryForList(
                "SELECT actor_account_id, entity_id, action, occurred_at, old_value, new_value FROM config_audit_event"
                        + " WHERE workspace_id=? AND entity_type='FEEDBACK_DELIVERY_RECHECK'",
                workspace);
    }
}
