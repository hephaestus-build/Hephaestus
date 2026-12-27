package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.AccountPurger;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.FeedbackRetentionProperties;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyUnresolved;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressSuppressedException;
import de.tum.cit.aet.hephaestus.delivery.spi.CommentAnchor;
import de.tum.cit.aet.hephaestus.delivery.spi.CommentCopyReader;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyReadRequest;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyReadback;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyInput;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackRepairStatus;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.mentor.adapter.privacy.PracticesPersonDataCatalog;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.FeedbackOwnCopyEditor;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.FeedbackReadbackMeters;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.FeedbackSendService;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.FeedbackSendTransactions;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.FeedbackTargetResolverMocks;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.PostedCopyCorrector;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackBasisInput;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheck;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckFacts;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackRepair;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.adapter.PracticesWorkspacePurgeAdapter;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRetentionService;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackErasure;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("integration")
class FeedbackRepairIntegrationTest extends AbstractFeedbackDeliveryIntegrationTest {
    @Autowired
    FeedbackRepair repairs;

    @Autowired
    CommentRemoval removal;

    @Autowired
    FeedbackCardService cards;

    @Autowired
    FeedbackPublicationContext publication;

    @Autowired
    Removals removals;

    @Autowired
    FeedbackCopiedIdentities copiedIdentities;

    @Autowired
    FeedbackCopiedIdentityRepository copiedRows;

    @Autowired
    FeedbackRetentionProperties retention;

    @Autowired
    ResultRetentionService retentionService;

    @Autowired
    FeedbackCopyCleanupCustody custody;

    @Autowired
    PracticesPersonDataCatalog personData;

    @Autowired
    PracticesWorkspacePurgeAdapter workspacePurge;

    @Autowired
    FeedbackErasure lineages;

    private boolean readbackUnavailable;
    private boolean missingFromListing;
    private boolean movedByProvider;

    /** Whether the provider limits the reads of the notes, but not those of the summary. */
    private boolean notesLimited;

    /** Whether the reader already names the other account of {@code provider.otherAccount} as the author. */
    private boolean authorRead;

    /** Runs once, at the start of the next provider read. */
    private @Nullable Runnable duringRead;

    /** Where the provider shows an anchored note; {@code null} while it is where Hephaestus placed it. */
    private @Nullable CommentAnchor movedTo;

    @Test
    void shouldCommitOneEditOfTheSamePostedCopiesAndReadBackTheRevision() {
        prepare(true);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        var original = children();
        UUID prior = feedbackId;
        createReviewOn(itemId);
        supportingResult = negativeResult();
        feedbackId = FeedbackIds.onWork(workspace.getId(), reviewId, developerId);
        var edit = correctionOf(supportingResult);
        repairs.check(edit, prior, "checked");
        var receipt = repairs.prepare(edit, prior, "checked");
        UUID revision = receipt.pieces().getFirst().feedbackId();
        assertThat(revision).isEqualTo(feedbackId);
        assertThat(repairs.prepare(edit, prior, "checked")).isEqualTo(receipt);
        assertThat(sends.findById(revision).orElseThrow().getAction()).isEqualTo(FeedbackSendAction.EDIT);
        assertThat(jdbc.queryForList(
                        "SELECT operation FROM agent_action WHERE workspace_id = ? AND starts_with(idempotency_key, ?)",
                        String.class,
                        workspace.getId(),
                        "feedback:" + revision + ":"))
                .containsExactly("EDIT");

        transport.sender().send(workspace.getId(), revision);

        var edited = copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision);
        assertThat(edited)
                .extracting(FeedbackCopy::getExternalRef)
                .containsExactlyElementsOf(
                        original.stream().map(FeedbackCopy::getExternalRef).toList());
        assertThat(edited).allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.POSTED));
        var readback = repairs.status(workspace.getId(), reviewId).copies();
        assertThat(readback.getFirst().body()).contains("Cover the exception path.");
        assertThat(readback.getLast().body()).contains("Check the exception type.");
        assertThat(provider.summaryCreates).isOne();
        assertThat(provider.noteCreates).isOne();
        assertThat(provider.updates).isOne();
    }

    @Test
    void shouldKeepAnAcknowledgedEditUnconfirmedUntilReadbackProvesTheNewMarker() {
        prepare(false);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        var edit = changed("Cover the exception path.");
        UUID revision =
                repairs.prepare(edit, feedbackId, "checked").pieces().getFirst().feedbackId();
        provider.duringWrite = () -> readbackUnavailable = true;

        transport.sender().send(workspace.getId(), revision);

        var pending = copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision)
                .getFirst();
        assertThat(pending.getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
        assertThat(pending.getStopReason()).isEqualTo(FeedbackStopReason.DELIVERY_UNCONFIRMED);
        var unconfirmed = feedback.findById(revision).orElseThrow();
        assertThat(unconfirmed.getDeliveredAt()).isNull();
        assertThat(unconfirmed.getState()).isEqualTo(FeedbackState.UNCONFIRMED);
        assertThat(unconfirmed.getStopReason()).isEqualTo(FeedbackStopReason.DELIVERY_UNCONFIRMED);
        readbackUnavailable = false;
        ActionTestSupport.due(jdbc, executionLane(revision));
        transport.sender().send(workspace.getId(), revision);
        assertThat(copies.findById(pending.getId()).orElseThrow().getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(provider.updates).isOne();
    }

    @Test
    void shouldRefuseAnEditWhoseTargetIsMissingOrUnderHumanControlAtCommit() {
        prepare(false);
        transport(false).sender().send(workspace.getId(), feedbackId);
        var draft = changed("Cover the exception path.");
        assertThatThrownBy(() -> repairs.prepare(draft, UUID.randomUUID(), "foreign"))
                .isInstanceOf(IllegalArgumentException.class);
        repairs.check(draft, feedbackId, "checked");
        jdbc.update(
                "UPDATE feedback SET composition = jsonb_set(composition, '{humanControlled}', 'true')"
                        + " WHERE workspace_id = ? AND id = ?",
                workspace.getId(),
                feedbackId);
        assertThatThrownBy(() -> repairs.prepare(draft, feedbackId, "checked"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(provider.updates).isZero();
        assertThat(repairs.status(workspace.getId(), reviewId).edits()).isZero();
    }

    /** Silent Mode engages after the edit's own check and before its request. Nothing leaves, so the send ends. */
    @Test
    void shouldWithholdAnEditThatSilentModeStopsBetweenItsCheckAndItsRequest() {
        prepare(true);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        var onTheWork = Map.copyOf(provider.physical);
        UUID revision = repairs.prepare(changed("Cover the exception path.", true), feedbackId, "silenced")
                .pieces()
                .getFirst()
                .feedbackId();
        provider.duringWrite = () -> {
            doReturn(new FeedbackCheck(
                            FeedbackCheckStage.EGRESS,
                            false,
                            FeedbackStopReason.INSTANCE_SILENCED,
                            Instant.now(),
                            new FeedbackCheckFacts(0, 0, true, true, true, true, false, true, true, false)))
                    .when(gate)
                    .evaluate(any(), any());
            throw new OutboundEgressSuppressedException("test");
        };

        transport.sender().send(workspace.getId(), revision);

        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision))
                .hasSize(2)
                .allSatisfy(copy -> {
                    assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WITHHELD);
                    assertThat(copy.getStopReason()).isEqualTo(FeedbackStopReason.INSTANCE_SILENCED);
                });
        var row = feedback.findById(revision).orElseThrow();
        assertThat(row.getState()).isEqualTo(FeedbackState.WITHHELD);
        assertThat(row.getStopReason()).isEqualTo(FeedbackStopReason.INSTANCE_SILENCED);
        assertThat(sends.findById(revision).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
        assertThat(feedback.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackState.DELIVERED);
        assertThat(provider.physical).isEqualTo(onTheWork);
    }

    /** The next review cites its own result and the exact history that includes the earlier comment. */
    private FeedbackDraft correctionOf(Result summary) {
        var proposal = changed("Cover the exception path.", true);
        var basis = new ArrayList<>(proposal.basis());
        if (!summary.getId().equals(supportingResult.getId()))
            basis.add(new FeedbackBasisInput(summary.getId(), null, basis.size()));
        var trace = new FeedbackCompositionTrace(
                proposal.copies().stream()
                        .map(copy -> new FeedbackCompositionTrace.CopySupport(
                                copy.kind(),
                                copy.position(),
                                List.of(new FeedbackCompositionTrace.Support(
                                        (copy.kind() == FeedbackCopyKind.SUMMARY ? summary : supportingResult).getId(),
                                        null))))
                        .toList(),
                List.of(),
                null,
                null,
                publication.issue(workspace.getId(), itemId, reviewId, List.of(developerId)));
        var revised = proposal.copies().stream()
                .map(copy -> copy.kind() == FeedbackCopyKind.SUMMARY
                        ? copy
                        : new FeedbackCopyInput(
                                copy.id(),
                                copy.kind(),
                                copy.position(),
                                "Check the exception type.",
                                copy.path(),
                                copy.startLine(),
                                copy.endLine(),
                                copy.side(),
                                copy.writeKey()))
                .toList();
        return new FeedbackDraft(
                proposal.id(),
                workspace.getId(),
                reviewId,
                itemId,
                developerId,
                proposal.destination(),
                proposal.state(),
                null,
                proposal.body(),
                basis,
                revised,
                proposal.checks(),
                trace,
                null,
                null,
                List.of());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRefuseAnEarlierReviewsCopyForAnotherDeveloperOrAnotherItem(boolean otherDeveloper) {
        prepare(true);
        transport(false).sender().send(workspace.getId(), feedbackId);
        UUID prior = feedbackId;
        if (otherDeveloper) developerId = anotherMember("other-author");
        long item = otherDeveloper
                ? itemId
                : Objects.requireNonNull(jdbc.queryForObject(
                        "INSERT INTO item(workspace_id,kind,source_id,created_at)"
                                + " VALUES (?,'scm.pull_request',43,now()) RETURNING id",
                        Long.class,
                        workspace.getId()));
        createReviewOn(item);
        supportingResult = negativeResult();
        feedbackId = FeedbackIds.onWork(workspace.getId(), reviewId, developerId);
        var edit = correctionOf(supportingResult);

        assertThatThrownBy(() -> repairs.prepare(edit, prior, "checked")).isInstanceOf(IllegalArgumentException.class);
        assertThat(feedback.findById(feedbackId)).isEmpty();
        assertThat(provider.updates).isZero();
    }

    @Test
    void shouldKeepImmutableWordsAndEditTheSameProviderObjectWithOneNotification() {
        prepare(false);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        var original = current();
        var originalCopy = children().getFirst();
        var proposal = changed("Cover the exception path.");
        repairs.check(proposal, feedbackId, "checked-one");
        var receipt = repairs.prepare(proposal, feedbackId, "checked-one");
        UUID revision = receipt.pieces().getFirst().feedbackId();
        assertThat(revision).isNotEqualTo(feedbackId);
        assertThat(sends.findById(revision).orElseThrow().getAction()).isEqualTo(FeedbackSendAction.EDIT);
        assertThat(feedback.findById(feedbackId).orElseThrow().getBody()).isEqualTo(original.getBody());
        assertThat(repairs.prepare(proposal, feedbackId, "checked-one")).isEqualTo(receipt);
        assertThat(repairs.status(workspace.getId(), reviewId).edits()).isEqualTo(1);
        var observation = observeNextWrite();
        transport.sender().send(workspace.getId(), revision);
        assertThat(observation.calls).isEqualTo(1);
        assertThat(observation.identities).isPositive();
        assertThat(observation.problems).isEmpty();
        var edited = copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision)
                .getFirst();
        assertThat(edited.getState())
                .withFailMessage(
                        "state=%s reason=%s error=%s updates=%s",
                        edited.getState(), edited.getStopReason(), edited.getLastError(), provider.updates)
                .isEqualTo(FeedbackCopyState.POSTED);
        assertThat(edited.getExternalRef()).isEqualTo(originalCopy.getExternalRef());
        assertThat(edited.getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(provider.updates).isEqualTo(1);
        assertThat(repairs.status(workspace.getId(), reviewId)).satisfies(status -> {
            assertThat(status.feedbackId()).isEqualTo(revision);
            assertThat(status.copies()).singleElement().satisfies(copy -> {
                assertThat(copy.body()).contains("Cover the exception path.");
                assertThat(copy.renderedBody()).contains("Provider rendered");
            });
        });
    }

    @Test
    void shouldNameThePeopleOfTheCorrectedPieceOnItsEdit() {
        var first = new PersonCopyIdentity("GITHUB", "https://github.com", "71", null);
        var second = new PersonCopyIdentity("GITHUB", "https://github.com", "72", null);
        store.prepareAll(workspace.getId(), reviewId, List.of(draft(false).withCopiedPeople(List.of(first))));
        transport(false).sender().send(workspace.getId(), feedbackId);

        UUID revision = edit(changed("Cover the exception path.").withCopiedPeople(List.of(second)));

        assertThat(copiedIdentities.recorded(workspace.getId(), List.of(feedbackId, revision)))
                .hasEntrySatisfying(feedbackId, people -> assertThat(people).containsExactly(first))
                .hasEntrySatisfying(revision, people -> assertThat(people).containsExactlyInAnyOrder(first, second));
        assertThat(feedback.findById(revision).orElseThrow().isCopiedIdentitiesRecorded())
                .isTrue();
    }

    /**
     * The edit can keep words of a person whom neither record names, so its record stays incomplete. It still names the
     * people of the corrected piece and those whom it read, also when no receipt of the review's jobs names them any more.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldCarryTheKnownPeopleOnAnEditWhenSomePeopleAreNotKnown(boolean correctedIsRecorded) {
        var corrected = new PersonCopyIdentity("GITHUB", "https://github.com", "71", null);
        var read = new PersonCopyIdentity("GITHUB", "https://github.com", "72", null);
        store.prepareAll(
                workspace.getId(),
                reviewId,
                List.of(draft(false).withCopiedPeople(correctedIsRecorded ? List.of(corrected) : null)));
        if (!correctedIsRecorded)
            // A person whom a receipt named when the corrected piece was prepared; no receipt names them now.
            copiedRows.saveAndFlush(
                    FeedbackCopiedIdentity.of(feedback.findById(feedbackId).orElseThrow(), corrected));
        transport(false).sender().send(workspace.getId(), feedbackId);

        UUID revision =
                edit(changed("Cover the exception path.").withCopiedPeople(correctedIsRecorded ? null : List.of(read)));

        assertThat(copiedIdentities.recorded(workspace.getId(), List.of(revision)))
                .hasEntrySatisfying(
                        revision,
                        people -> assertThat(people)
                                .containsExactlyInAnyOrderElementsOf(
                                        correctedIsRecorded ? List.of(corrected) : List.of(corrected, read)));
        assertThat(feedback.findById(revision).orElseThrow().isCopiedIdentitiesRecorded())
                .isFalse();
    }

    private UUID edit(FeedbackDraft proposal) {
        return repairs.prepare(proposal, feedbackId, "checked-one")
                .pieces()
                .getFirst()
                .feedbackId();
    }

    @Test
    void shouldRecordUnavailableProviderProofWithoutKeepingTheComposerWaiting() {
        prepare(false);
        readbackUnavailable = true;
        transport(false).sender().send(workspace.getId(), feedbackId);
        assertThat(repairs.status(workspace.getId(), reviewId)).satisfies(status -> {
            assertThat(status.state()).isEqualTo(FeedbackRepairStatus.State.READBACK);
            assertThat(status.copies()).singleElement().satisfies(copy -> {
                assertThat(copy.status()).isEqualTo(CopyReadback.Status.UNAVAILABLE);
                assertThat(copy.body()).isNull();
            });
        });
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThatThrownBy(() -> repairs.check(changed("Cover the exception path."), feedbackId, "unavailable"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRefreshUnavailableReadbackOnceWithoutAnotherProviderWrite(boolean deleted) {
        prepare(false);
        readbackUnavailable = true;
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        assertThat(repairs.status(workspace.getId(), reviewId).copies())
                .singleElement()
                .satisfies(copy -> assertThat(copy.status()).isEqualTo(CopyReadback.Status.UNAVAILABLE));
        assertThat(children().getFirst().getSeen()).isEqualTo("PRESENT");
        if (deleted) provider.physical.clear();
        readbackUnavailable = false;
        assertThat(repairs.readback(workspace.getId(), reviewId, feedbackId).state())
                .isEqualTo(FeedbackRepairStatus.State.WAITING);
        assertThat(sends.findById(feedbackId).orElseThrow().getAction()).isEqualTo(FeedbackSendAction.READBACK);
        assertThat(repairs.readbackStatus(workspace.getId(), reviewId, feedbackId)
                        .state())
                .isEqualTo(FeedbackRepairStatus.State.WAITING);
        transport.sender().send(workspace.getId(), feedbackId);
        assertThat(repairs.readbackStatus(workspace.getId(), reviewId, feedbackId)
                        .copies())
                .singleElement()
                .satisfies(copy -> assertThat(copy.status())
                        .isEqualTo(deleted ? CopyReadback.Status.GONE : CopyReadback.Status.FOUND));
        assertThat(children().getFirst().getSeen()).isEqualTo("PRESENT");
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(provider.updates).isZero();
    }

    @Test
    void shouldRemoveANewCommentMissingFromTheFirstListing() {
        prepare(false);
        var transport = transport(false);
        long ws = workspace.getId();
        missingFromListing = true;
        transport.sender().send(ws, feedbackId);

        var copy = children().getFirst();
        assertThat(repairs.status(ws, reviewId).copies())
                .singleElement()
                .satisfies(snapshot -> assertThat(snapshot.status()).isEqualTo(CopyReadback.Status.GONE));
        assertThat(copy.getSeen()).isEqualTo("PRESENT");
        assertThat(provider.physical).containsKey(copy.getId());

        missingFromListing = false;
        askToRemove(feedbackId);
        transport.sender().send(ws, feedbackId);
        assertThat(provider.deleted).containsExactly(copy.getId());
        assertThat(provider.physical).isEmpty();
    }

    @Test
    void shouldSpendThreeEditsAcrossRevisionsAndNeverResetTheBudgetOnReplay() {
        prepare(false);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        UUID latest = feedbackId;
        for (int index = 1; index <= 3; index++) {
            var proposal = changed("Cover exception path " + index + ".");
            UUID previous = latest;
            var receipt = repairs.prepare(proposal, previous, "draft-" + index);
            assertThat(repairs.prepare(proposal, previous, "draft-" + index)).isEqualTo(receipt);
            latest = receipt.pieces().getFirst().feedbackId();
            transport.sender().send(workspace.getId(), latest);
            assertThat(repairs.status(workspace.getId(), reviewId).edits()).isEqualTo(index);
        }
        UUID target = latest;
        assertThatThrownBy(() -> repairs.prepare(changed("Another edit."), target, "fourth"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Budget spent");
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(provider.updates).isEqualTo(3);
        assertThat(repairs.status(workspace.getId(), reviewId).edits()).isEqualTo(3);
    }

    @Test
    void shouldKeepThePostedCopyWhenARecipientTakesControlBeforeTheEdit() {
        prepare(false);
        var initial = transport(false);
        initial.sender().send(workspace.getId(), feedbackId);
        var receipt = repairs.prepare(changed("Cover the exception path."), feedbackId, "human-state");
        UUID revision = receipt.pieces().getFirst().feedbackId();
        transport(true).sender().send(workspace.getId(), revision);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(provider.updates).isZero();
        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision))
                .allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WITHHELD));
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.POSTED);
    }

    @Test
    void shouldRejectALateReadbackFromAnExpiredSendOwner() {
        prepare(false);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        String recorded = current().getComposition().toString();
        UUID physicalId = UUID.fromString(children().getFirst().getExternalRef());
        provider.physical.put(physicalId, "A later provider observation.");
        queueSend(feedbackId, FeedbackSendAction.READBACK);
        var expired = claimSend(feedbackId);
        expireClaim();
        var owner = claimSend(feedbackId);
        assertThat(transactions.claim(workspace.getId(), feedbackId, owner)).isNotNull();
        transport.readback().capture(workspace.getId(), feedbackId, expired);
        assertThat(current().getComposition().toString()).isEqualTo(recorded);
        transport.readback().capture(workspace.getId(), feedbackId, owner);
        assertThat(current()
                        .getComposition()
                        .path("readback")
                        .path(0)
                        .path("body")
                        .asString())
                .contains("A later provider observation.");
        finishSend(feedbackId, owner, false);
    }

    @Test
    void shouldKeepAConfirmedThreadReferenceImmutableInPostgreSQL() {
        prepare(false);
        sender.send(workspace.getId(), feedbackId);
        UUID copyId = children().getFirst().getId();
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE comment_placement SET thread_ref='owned-thread' WHERE workspace_id=? AND copy_id=?",
                        workspace.getId(),
                        copyId);
        assertThatThrownBy(() -> PostgreSQLTestContainer.ownerJdbc()
                        .update(
                                "UPDATE comment_placement SET thread_ref='another-thread' WHERE workspace_id=? AND copy_id=?",
                                workspace.getId(),
                                copyId))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("thread binding is immutable");
        assertThat(copies.findById(copyId).orElseThrow().getThreadRef()).isEqualTo("owned-thread");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldReadBackAnAmbiguousEditWithoutAnotherProviderWrite(boolean applied) {
        prepare(false);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        var originalRef = children().getFirst().getExternalRef();
        UUID revision = repairs.prepare(changed("Cover the exception path."), feedbackId, "uncertain-edit")
                .pieces()
                .getFirst()
                .feedbackId();
        provider.updateFailure = applied ? Failure.AFTER_CREATE : Failure.BEFORE_CREATE;
        transport.sender().send(workspace.getId(), revision);
        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision)
                        .getFirst()
                        .getState())
                .isEqualTo(FeedbackCopyState.WRITE_STARTED);
        ActionTestSupport.due(jdbc, executionLane(revision));
        provider.updateFailure = Failure.NONE;
        transport.sender().send(workspace.getId(), revision);
        var copy = copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision)
                .getFirst();
        assertThat(copy.getState()).isEqualTo(applied ? FeedbackCopyState.POSTED : FeedbackCopyState.WRITE_STARTED);
        if (applied) assertThat(copy.getExternalRef()).isEqualTo(originalRef);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(provider.updates).isEqualTo(1);
    }

    /**
     * #6504: the provider applied the edit or not, and no read can prove it. The copy names its comment, so the
     * erasure asks for the removal of that comment, also after the edited feedback is gone.
     */
    @ParameterizedTest(name = "the provider applied the edit: {0}")
    @ValueSource(booleans = {false, true})
    void shouldNotHoldAnErasureForAnEditThatNoReadCanProve(boolean applied) {
        prepare(false);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        String comment = Objects.requireNonNull(children().getFirst().getExternalUrl());
        UUID revision = leaveAnEditUnproven(transport, applied);

        assertThatCode(() -> custody.requireAcknowledged(workspace.getId(), List.of(feedbackId, revision)))
                .doesNotThrowAnyException();
        assertThat(feedback.expiredIds(workspace.getId(), tomorrow(), new UUID(0, 0), 100))
                .as("retention reads the same rule")
                .contains(feedbackId, revision);
        assertThat(commentsToRemove()).as("the comment of both feedback, once").containsExactly(comment);

        jdbc.update("DELETE FROM feedback WHERE workspace_id = ? AND id = ?", workspace.getId(), feedbackId);

        assertThat(commentsToRemove())
                .as("the edit names the comment without the edited feedback")
                .containsExactly(comment);
    }

    @Test
    void shouldReleaseTheWorkWhenRetentionDeletesAnEditThatNoReadCanProve() {
        prepare(false);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        UUID revision = leaveAnEditUnproven(transport, false);
        assertThat(resolutionOfTheNewestSend(revision)).isNull();

        retentionService.purgeWorkspace(workspace.getId(), tomorrow());

        assertThat(feedback.findById(revision)).isEmpty();
        assertThat(resolutionOfTheNewestSend(revision)).isEqualTo("ERASED");
    }

    @Test
    void shouldPurgeAWorkspaceWithAnEditThatNoReadCanProve() {
        prepare(false);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        UUID revision = leaveAnEditUnproven(transport, false);

        inTransaction(() -> workspacePurge.deleteWorkspaceData(workspace.getId()));

        assertThat(feedback.findById(revision)).isEmpty();
        assertThat(resolutionOfTheNewestSend(revision)).isEqualTo("ERASED");
    }

    @Test
    void shouldListTheCommentOfEachCopyOfAnEditThatNoReadCanProve() {
        prepare(true);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        var comments = new HashMap<Integer, String>();
        children().forEach(copy -> comments.put(copy.getPosition(), copy.getExternalUrl()));
        assertThat(comments.values()).hasSize(2).doesNotContainNull().doesNotHaveDuplicates();
        UUID revision = endUnproven(transport, edit("never-proven", true), false);
        // A send stops at its first uncertain write, so the later copy never started and names no comment.
        var started = copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision).stream()
                .filter(copy -> copy.getState() == FeedbackCopyState.WRITE_STARTED)
                .toList();
        assertThat(started).isNotEmpty();
        assertThat(started)
                .as("each started copy names the comment at its own position")
                .allSatisfy(copy -> assertThat(copy.getEditedUrl()).isEqualTo(comments.get(copy.getPosition())));

        jdbc.update("DELETE FROM feedback WHERE workspace_id = ? AND id = ?", workspace.getId(), feedbackId);

        assertThat(commentsToRemove())
                .containsExactlyInAnyOrderElementsOf(started.stream()
                        .map(copy -> comments.get(copy.getPosition()))
                        .toList());
    }

    /** The comment is gone at the provider, so there is nothing to remove. */
    @Test
    void shouldNotListTheCommentOfAnEditThatAReadProvedAbsent() {
        prepare(false);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        UUID revision = edit("comment-gone");
        provider.updateFailure = Failure.BEFORE_CREATE;
        transport.sender().send(workspace.getId(), revision);
        provider.updateFailure = Failure.NONE;
        provider.physical.clear();
        ActionTestSupport.due(jdbc, executionLane(revision));
        transport.sender().send(workspace.getId(), revision);
        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision))
                .singleElement()
                .satisfies(copy -> {
                    assertThat(copy.getReadback()).isEqualTo(FeedbackCopyReadback.ABSENT);
                    assertThat(copy.getEditedRef()).isNotNull();
                });

        jdbc.update("DELETE FROM feedback WHERE workspace_id = ? AND id = ?", workspace.getId(), feedbackId);

        assertThat(commentsToRemove()).isEmpty();
    }

    /** During an upgrade, the previous release starts an edit without the place of its comment. */
    @Test
    void shouldNameTheCommentOfAnEditThatThePreviousReleaseStarted() {
        prepare(false);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        var posted = children().getFirst();
        UUID revision = edit("previous-release");
        provider.updateFailure = Failure.BEFORE_CREATE;
        transport.sender().send(workspace.getId(), revision);
        provider.updateFailure = Failure.NONE;
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE comment_placement SET edited_ref = NULL, edited_url = NULL WHERE workspace_id = ? AND owner_id = ?",
                        workspace.getId(),
                        revision);
        assertThatThrownBy(() -> custody.requireAcknowledged(workspace.getId(), List.of(revision)))
                .isInstanceOf(PersonDataCopyUnresolved.class);

        ActionTestSupport.due(jdbc, executionLane(revision));
        transport.sender().send(workspace.getId(), revision);

        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision))
                .singleElement()
                .satisfies(copy -> {
                    assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
                    assertThat(copy.getEditedRef()).isEqualTo(posted.getExternalRef());
                    assertThat(copy.getEditedUrl()).isEqualTo(posted.getExternalUrl());
                });
        assertThatCode(() -> custody.requireAcknowledged(workspace.getId(), List.of(revision)))
                .doesNotThrowAnyException();
        assertThat(provider.updates).as("the provider is written once").isEqualTo(1);
    }

    /** The attempt of the edit stops after its write started. The feedback is deleted before the action ends. */
    @Test
    void shouldReleaseTheWorkWhenTheFeedbackOfARunningEditIsDeleted() {
        prepare(false);
        transport(false).sender().send(workspace.getId(), feedbackId);
        UUID revision = edit("cut-attempt");
        var owner = startTheWriteOf(revision);

        inTransaction(() -> {
            custody.release(workspace.getId(), List.of(revision));
            copies.erase(workspace.getId(), List.of(revision), false);
        });
        assertThat(resolutionOfTheNewestSend(revision))
                .as("the action still runs, so it has no uncertain write yet")
                .isNull();
        endUncertain(owner);

        assertThat(resolutionOfTheNewestSend(revision)).isEqualTo("ERASED");
    }

    /**
     * The action ends while a deletion holds the feedback. Retention and the purge release the writes before they
     * delete the feedback, and a person's erasure releases them after.
     */
    @ParameterizedTest(name = "the deletion releases the writes first: {0}")
    @ValueSource(booleans = {true, false})
    void shouldReleaseTheWorkWhenAnEditEndsWhileItsFeedbackIsDeleted(boolean releasesFirst) throws Exception {
        prepare(false);
        transport(false).sender().send(workspace.getId(), feedbackId);
        UUID revision = edit("cut-attempt");
        var owner = startTheWriteOf(revision);
        var ids = new UUID[] {revision};

        var deletion = HeldTransaction.holdIn(new TransactionTemplate(transactionManager), jdbc, () -> {
            if (releasesFirst) custody.release(workspace.getId(), List.of(ids));
            copies.erase(workspace.getId(), List.of(ids), false);
            if (!releasesFirst) ErasedFeedbackWrites.release(actions, workspace.getId(), List.of(ids));
        });
        var end = CompletableFuture.runAsync(() -> endUncertain(owner));
        deletion.commitAfter(
                end,
                () -> assertThat(deletion.blockedStatements())
                        .as("the end of the send waits for the deletion")
                        .isNotEmpty());
        end.get(20, TimeUnit.SECONDS);

        assertThat(resolutionOfTheNewestSend(revision)).isEqualTo("ERASED");
    }

    private void inTransaction(Runnable work) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> work.run());
    }

    /** Claims the send of an edit and commits the start of its write, as an attempt that then stops. */
    private ActionAttempt startTheWriteOf(UUID revision) {
        var posted = children().getFirst();
        var owner = claimSend(revision);
        UUID copy = copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision)
                .getFirst()
                .getId();
        var comment = new FeedbackSendTransactions.EditedComment(
                Objects.requireNonNull(posted.getExternalRef()), posted.getExternalUrl());
        assertThat(owner.fence()
                        .beginWrite(() -> transactions.fenceEdit(workspace.getId(), revision, owner, copy, comment)))
                .isTrue();
        return owner;
    }

    /** Ends a send on its last attempt while its write has no proof. */
    private void endUncertain(ActionAttempt owner) {
        jdbc.update("UPDATE agent_action SET attempts = max_attempts WHERE id = ?", owner.id());
        ActionTestSupport.record(context, owner, new ActionResult.Reread(Duration.ofSeconds(30)));
    }

    private UUID edit(String key) {
        return edit(key, false);
    }

    private UUID edit(String key, boolean note) {
        return repairs.prepare(changed("Cover the exception path.", note), feedbackId, key)
                .pieces()
                .getFirst()
                .feedbackId();
    }

    /** Ends the send of an edit whose response was lost and that no later read confirms. */
    private UUID leaveAnEditUnproven(Transport transport, boolean applied) {
        return endUnproven(transport, edit("never-proven"), applied);
    }

    private UUID endUnproven(Transport transport, UUID revision, boolean applied) {
        provider.updateFailure = applied ? Failure.AFTER_CREATE : Failure.BEFORE_CREATE;
        transport.sender().send(workspace.getId(), revision);
        // Without an answer, not even the new words on the comment prove the edit.
        readbackUnavailable = applied;
        for (int read = 0;
                read < 50 && sends.findById(revision).orElseThrow().getState() != FeedbackSendState.DONE;
                read++) {
            ActionTestSupport.due(jdbc, executionLane(revision));
            transport.sender().send(workspace.getId(), revision);
        }
        provider.updateFailure = Failure.NONE;
        assertThat(sends.findById(revision).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision))
                .as("the edit that no read proved")
                .filteredOn(copy -> copy.getState() == FeedbackCopyState.WRITE_STARTED)
                .isNotEmpty()
                .allSatisfy(copy -> assertThat(copy.getExternalRef()).isNull());
        return revision;
    }

    private static Instant tomorrow() {
        return Instant.now().plus(Duration.ofDays(1));
    }

    private @Nullable String resolutionOfTheNewestSend(UUID id) {
        return jdbc.queryForObject(
                "SELECT uncertainty_resolution FROM agent_action WHERE workspace_id = ?"
                        + " AND starts_with(idempotency_key, ?) ORDER BY created_at DESC, id DESC LIMIT 1",
                String.class,
                workspace.getId(),
                "feedback:" + id + ":");
    }

    /** What the developer's erasure asks an administrator to remove from the work. */
    private List<String> commentsToRemove() {
        var developer = new PersonScope(developerId, List.of(), List.of());
        var store = personData.contributors().stream()
                .filter(contributor -> contributor.store().equals("feedback_copy"))
                .findFirst()
                .orElseThrow();
        return store.externalDeliveries(store.select(developer)).stream()
                .map(PersonDataContributor.ExternalDelivery::locator)
                .toList();
    }

    @Test
    void shouldWithdrawAndRestoreOnlyTheLatestWordsOnTheSameProviderObject() {
        prepare(false);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        String ref = Objects.requireNonNull(children().getFirst().getExternalRef());
        UUID revision = repairs.prepare(changed("Cover the exception path."), feedbackId, "visibility-edit")
                .pieces()
                .getFirst()
                .feedbackId();
        transport.sender().send(workspace.getId(), revision);
        assertThat(current().getState()).isEqualTo(FeedbackState.REPLACED);
        EarlierDecisions.withdraw(context, workspace.getId(), revision, developerId);
        transport.sender().send(workspace.getId(), revision);
        assertThat(provider.physical.get(UUID.fromString(ref))).contains("withdrawn");
        EarlierDecisions.restore(context, workspace.getId(), revision, developerId);
        transport.sender().send(workspace.getId(), revision);
        assertThat(provider.physical.get(UUID.fromString(ref))).isEqualTo("Cover the exception path.");
        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision)
                        .getFirst()
                        .getExternalRef())
                .isEqualTo(ref);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(visibility.withdrawn(workspace.getId(), revision)).isFalse();
    }

    @Test
    void shouldPreserveAnEarlierWithdrawalThatArrivesWhileTheQuietEditWaits() {
        prepare(false);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        UUID revision = repairs.prepare(changed("Cover the exception path."), feedbackId, "pending-withdrawal")
                .pieces()
                .getFirst()
                .feedbackId();
        withdraw();
        assertThat(visibility.withdrawn(workspace.getId(), revision)).isTrue();
        transport.sender().send(workspace.getId(), revision);
        assertThat(provider.updates).isZero();
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision)
                        .getFirst()
                        .getWriteStartedAt())
                .isNull();
    }

    /**
     * ADR 0184 rule 5: once the first version of a note is past the retention period, a review no longer edits it. The
     * edit check refuses, so the composer posts new feedback, and the posted note stays as it was.
     */
    @Test
    void shouldRefuseANewQuietEditOnceTheLineageIsPastRetention() {
        prepare(false);
        transport(false).sender().send(workspace.getId(), feedbackId);
        pastRetention(feedbackId);

        assertThatThrownBy(() -> repairs.check(changed("Cover the exception path."), feedbackId, "closed"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("past the retention period");
        assertThatThrownBy(() -> repairs.prepare(changed("Cover the exception path."), feedbackId, "closed"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("past the retention period");
        assertThat(provider.updates).isZero();
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.POSTED);
    }

    /**
     * An edit decided before the lineage closed and sent after it (approve-first) is not sent. It records its own
     * reason, not a delivery failure, and the provider keeps the posted words.
     */
    @Test
    void shouldWithholdAnEditSentAfterTheLineageClosed() {
        prepare(false);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        UUID revision = repairs.prepare(changed("Cover the exception path."), feedbackId, "late-send")
                .pieces()
                .getFirst()
                .feedbackId();
        pastRetention(feedbackId);

        transport.sender().send(workspace.getId(), revision);

        assertThat(provider.updates).isZero();
        assertThat(feedback.findById(revision).orElseThrow().getStopReason())
                .isEqualTo(FeedbackStopReason.LINEAGE_CLOSED);
        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision))
                .allSatisfy(copy -> assertThat(copy.getWriteStartedAt()).isNull());
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.POSTED);
    }

    /**
     * A write that started before the lineage closed may already be on the provider. Its retry and receipt record it,
     * so no post is lost track of; the bound counts this confirm time.
     */
    @Test
    void shouldRecordAnEditWhoseWriteStartedBeforeTheLineageClosed() {
        prepare(false);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        UUID revision = repairs.prepare(changed("Cover the exception path."), feedbackId, "started-write")
                .pieces()
                .getFirst()
                .feedbackId();
        provider.updateFailure = Failure.AFTER_CREATE;
        transport.sender().send(workspace.getId(), revision);
        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision)
                        .getFirst()
                        .getState())
                .isEqualTo(FeedbackCopyState.WRITE_STARTED);
        pastRetention(feedbackId);
        ActionTestSupport.due(jdbc, executionLane(revision));
        provider.updateFailure = Failure.NONE;

        transport.sender().send(workspace.getId(), revision);

        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision)
                        .getFirst()
                        .getState())
                .isEqualTo(FeedbackCopyState.POSTED);
        assertThat(feedback.findById(revision).orElseThrow().getStopReason())
                .isNotEqualTo(FeedbackStopReason.LINEAGE_CLOSED);
    }

    /**
     * ADR 0184 rule 4: while a started edit waits for its receipt, retention keeps the original that it edits, so the
     * receipt still settles. Without its original, the edit would lose the provider comment that it writes.
     */
    @Test
    void shouldSettleAStartedEditAfterItsOriginalPassedTheRetention() {
        prepare(false);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        UUID revision = repairs.prepare(changed("Cover the exception path."), feedbackId, "settles")
                .pieces()
                .getFirst()
                .feedbackId();
        provider.updateFailure = Failure.AFTER_CREATE;
        transport.sender().send(workspace.getId(), revision);
        pastRetention(feedbackId);
        pastRetention(revision);

        deleteExpired();

        assertThat(feedback.findAllById(List.of(feedbackId, revision))).hasSize(2);
        ActionTestSupport.due(jdbc, executionLane(revision));
        provider.updateFailure = Failure.NONE;
        transport.sender().send(workspace.getId(), revision);
        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision)
                        .getFirst()
                        .getState())
                .isEqualTo(FeedbackCopyState.POSTED);
        pastRetention(revision);
        deleteExpired();
        assertThat(feedback.findAllById(List.of(feedbackId, revision))).isEmpty();
    }

    /**
     * ADR 0184: a withdrawal of the original hides its edit, so retention keeps the original for as long as the edit
     * (#5263). The correction that the withdrawal queued also holds both until it ended.
     */
    @Test
    void shouldKeepAWithdrawnEditHiddenUntilItsWholeLineageGoes() {
        prepare(false);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        UUID revision = repairs.prepare(changed("Cover the exception path."), feedbackId, "hidden")
                .pieces()
                .getFirst()
                .feedbackId();
        withdraw();
        pastRetention(feedbackId);

        deleteExpired();

        assertThat(visibility.withdrawn(workspace.getId(), revision)).isTrue();

        pastRetention(revision);
        deleteExpired();
        assertThat(feedback.findAllById(List.of(feedbackId, revision)))
                .as("the sends have not ended")
                .hasSize(2);
        transport.sender().send(workspace.getId(), revision);
        transport.sender().send(workspace.getId(), feedbackId);
        deleteExpired();
        assertThat(feedback.findAllById(List.of(feedbackId, revision))).isEmpty();
    }

    /** A replay of an edit that was accepted before the lineage closed is no new edit, and the check returns it again. */
    @Test
    void shouldReplayAnAcceptedEditAfterTheLineageClosed() {
        prepare(false);
        transport(false).sender().send(workspace.getId(), feedbackId);
        var proposal = changed("Cover the exception path.");
        var receipt = repairs.prepare(proposal, feedbackId, "accepted");
        pastRetention(feedbackId);

        assertThat(repairs.prepare(proposal, feedbackId, "accepted")).isEqualTo(receipt);
    }

    /**
     * The cutoff passes between two writes of one edit. The summary, already fenced, is written and recorded; the line
     * note is not written into the closed lineage, and records why.
     */
    @Test
    void shouldWriteNoFurtherCopyOnceTheLineageClosesDuringAnEdit() {
        prepare(true);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        UUID note = children().get(1).getId();
        String posted = provider.physical.get(note);
        UUID revision = repairs.prepare(changed("Cover the exception path.", true), feedbackId, "two-copies")
                .pieces()
                .getFirst()
                .feedbackId();
        provider.duringWrite = () -> pastRetention(feedbackId);

        transport.sender().send(workspace.getId(), revision);

        var edited = copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision);
        assertThat(edited.getFirst().getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(edited.get(1).getState()).isEqualTo(FeedbackCopyState.WITHHELD);
        assertThat(edited.get(1).getStopReason()).isEqualTo(FeedbackStopReason.LINEAGE_CLOSED);
        assertThat(edited.get(1).getWriteStartedAt()).isNull();
        assertThat(provider.physical.get(note)).isEqualTo(posted);
        // The edited summary is on the work, so the row is delivered; the withheld note carries the reason.
        assertThat(feedback.findById(revision).orElseThrow().getState()).isEqualTo(FeedbackState.DELIVERED);
    }

    /**
     * The provider limits the edit after its first comment. The other comment waits, and until it is written the
     * feedback is not delivered. No comment is written twice.
     */
    @Test
    void shouldWriteTheOtherCommentsOfAnEditWhenALimitEnds() {
        prepare(true);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        UUID note = children().get(1).getId();
        String posted = provider.markers.get(note);
        UUID revision = editBothComments("limit-after-first");
        notesLimited = true;

        transport.sender().send(workspace.getId(), revision);

        var waiting = copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision);
        assertThat(waiting)
                .extracting(FeedbackCopy::getState)
                .containsExactly(FeedbackCopyState.POSTED, FeedbackCopyState.PLANNED);
        assertThat(provider.markers.get(note)).isEqualTo(posted);
        assertThat(feedback.findById(revision).orElseThrow().getState()).isEqualTo(FeedbackState.UNCONFIRMED);
        assertThat(sends.findById(revision).orElseThrow().getState()).isNotEqualTo(FeedbackSendState.DONE);

        notesLimited = false;
        ActionTestSupport.due(jdbc, executionLane(revision));
        transport.sender().send(workspace.getId(), revision);

        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision))
                .extracting(FeedbackCopy::getState)
                .containsOnly(FeedbackCopyState.POSTED);
        assertThat(provider.markers.get(note)).isNotEqualTo(posted);
        assertThat(provider.updates).isEqualTo(1);
        assertThat(feedback.findById(revision).orElseThrow().getState()).isEqualTo(FeedbackState.DELIVERED);
    }

    /**
     * The limit outlasts the attempts. The feedback is not delivered, and an admin can retry the other comment, because
     * the ended send does not hold back the next one of the work.
     */
    @Test
    void shouldFailTheOtherCommentsOfAnEditWhenItsAttemptsEndDuringALimit() {
        prepare(true);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        UUID revision = editBothComments("limit-to-the-end");
        notesLimited = true;
        transport.sender().send(workspace.getId(), revision);
        jdbc.update(
                "UPDATE agent_action SET attempts = max_attempts - 1 WHERE lane_key = ? AND state = 'EXECUTING'",
                executionLane(revision));
        ActionTestSupport.due(jdbc, executionLane(revision));

        transport.sender().send(workspace.getId(), revision);

        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision))
                .extracting(FeedbackCopy::getState)
                .containsExactly(FeedbackCopyState.POSTED, FeedbackCopyState.FAILED);
        assertThat(feedback.findById(revision).orElseThrow().getState()).isEqualTo(FeedbackState.FAILED);
        // Each write is known, so the action does not end uncertain, which would raise an alert.
        assertThat(jdbc.queryForList(
                        "SELECT state FROM agent_action WHERE lane_key = ?", String.class, executionLane(revision)))
                .containsOnly("DONE");

        notesLimited = false;
        store.retry(workspace.getId(), revision, developerId);
        transport.sender().send(workspace.getId(), revision);

        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision))
                .extracting(FeedbackCopy::getState)
                .containsOnly(FeedbackCopyState.POSTED);
        assertThat(provider.updates).isEqualTo(1);
    }

    /** The comment that the refused write named still has its earlier words, so the edit writes it when the limit ends. */
    @Test
    void shouldWriteACommentAgainWhenALimitRefusedItsChange() {
        prepare(true);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        UUID revision = editBothComments("limited-change");
        provider.updateFailure = Failure.LIMITED;

        transport.sender().send(workspace.getId(), revision);

        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision))
                .allSatisfy(copy -> {
                    assertThat(copy.getState()).isEqualTo(FeedbackCopyState.PLANNED);
                    assertThat(copy.getWriteStartedAt()).isNull();
                });
        // The limit ends the pass, so only the write of the first comment was tried.
        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision))
                .extracting(copy -> copy.getEditedRef() != null)
                .containsExactly(true, false);
        assertThat(feedback.findById(revision).orElseThrow().getState()).isEqualTo(FeedbackState.UNCONFIRMED);

        provider.updateFailure = Failure.NONE;
        ActionTestSupport.due(jdbc, executionLane(revision));
        transport.sender().send(workspace.getId(), revision);

        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision))
                .extracting(FeedbackCopy::getState)
                .containsOnly(FeedbackCopyState.POSTED);
        assertThat(feedback.findById(revision).orElseThrow().getState()).isEqualTo(FeedbackState.DELIVERED);
    }

    /** The edit rests only on results of the later review, so only the comment that it names leads to the first copies. */
    @Test
    void shouldRemoveTheCommentWhenALimitRefusedTheChangeOfALaterReview() {
        prepare(true);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        UUID prior = feedbackId;
        createReviewOn(itemId);
        supportingResult = negativeResult();
        UUID revision = submitCorrection(prior, supportingResult);
        provider.updateFailure = Failure.LIMITED;
        transport.sender().send(workspace.getId(), revision);

        askToRemove(revision);
        provider.updateFailure = Failure.NONE;
        transport.sender().send(workspace.getId(), prior);

        assertThat(provider.physical).isEmpty();
        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), prior))
                .extracting(FeedbackCopy::getState)
                .containsOnly(FeedbackCopyState.RETRACTED);
    }

    /** The edit has written nothing, so only the feedback that it edits names the comment. */
    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void shouldRemoveTheCommentWhileItsEditWaitsForItsFirstAttempt(int edits) {
        prepare(true);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        var lineage = new ArrayList<>(List.of(feedbackId));
        for (int edit = 1; edit <= edits; edit++) {
            if (edit > 1) transport.sender().send(workspace.getId(), lineage.getLast());
            createReviewOn(itemId);
            supportingResult = negativeResult();
            lineage.add(submitCorrection(lineage.getLast(), supportingResult));
        }

        askToRemove(lineage.getLast());
        for (UUID revision : lineage.reversed()) transport.sender().send(workspace.getId(), revision);

        assertThat(provider.physical).isEmpty();
        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), lineage.getLast()))
                .as("the edit that waited")
                .extracting(FeedbackCopy::getState)
                .containsOnly(FeedbackCopyState.WITHHELD);
    }

    @Test
    void shouldOfferRemovalAgainOnTheNewResultWhenTheEditWaitedAndTheDeleteWasNotConfirmed() {
        prepare(true);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        UUID prior = feedbackId;
        createReviewOn(itemId);
        supportingResult = negativeResult();
        UUID edit = submitCorrection(prior, supportingResult);
        var card = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.DELIVERED, Instant.now());
        bind(card, supportingResult);

        askToRemove(card.getId());
        transport.sender().send(workspace.getId(), edit);
        jdbc.update(
                "UPDATE agent_action SET attempts = max_attempts - 1 WHERE workspace_id = ? AND operation = 'RETRACT' AND state = 'ADMITTED'",
                workspace.getId());
        provider.deletion = CopyUpdateKind.TRANSIENT;
        transport.sender().send(workspace.getId(), prior);

        assertThat(sends.findById(prior).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), prior))
                .extracting(FeedbackCopy::getReadback)
                .contains(FeedbackCopyReadback.TRANSIENT);
        assertThat(removable(card.getId())).isTrue();

        provider.deletion = CopyUpdateKind.GONE;
        askToRemove(card.getId());
        transport.sender().send(workspace.getId(), prior);
        assertThat(provider.physical).isEmpty();
        assertThat(removable(card.getId())).isFalse();
    }

    private boolean removable(UUID card) {
        return Objects.requireNonNull(cards.copies(workspace.getId(), developerId, List.of(card), false)
                        .summaries()
                        .get(card))
                .removable();
    }

    @Test
    void shouldKeepTheOtherCommentOfTheEditedFeedback() {
        prepare(true);
        transport(false).sender().send(workspace.getId(), feedbackId);
        UUID prior = feedbackId;
        createReviewOn(itemId);
        Result other = negativeResult();
        supportingResult = negativeResult();
        submitCorrection(prior, other);

        var card = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.DELIVERED, Instant.now());
        bind(card, supportingResult);
        askToRemove(card.getId());

        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), prior))
                .filteredOn(copy -> copy.getRemovalAskedAt() != null)
                .extracting(FeedbackCopy::getKind)
                .containsExactly(FeedbackCopyKind.LINE_NOTE);
    }

    private UUID submitCorrection(UUID prior, Result summary) {
        feedbackId = FeedbackIds.onWork(workspace.getId(), reviewId, developerId);
        var edit = correctionOf(summary);
        repairs.check(edit, prior, "checked");
        return repairs.prepare(edit, prior, "checked").pieces().getFirst().feedbackId();
    }

    private void askToRemove(UUID id) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            removal.lock(workspace.getId(), id, developerId);
            removal.ask(workspace.getId(), id, developerId);
        });
    }

    private UUID editBothComments(String draftId) {
        return repairs.prepare(changed("Cover the exception path.", true), feedbackId, draftId)
                .pieces()
                .getFirst()
                .feedbackId();
    }

    /** The comment is gone, so the edit changed nothing. There is no comment to edit again either. */
    @Test
    void shouldNotRetryAnEditWhoseCommentIsGone() {
        prepare(false);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        UUID original = children().getFirst().getId();
        UUID revision = edit("gone-during-the-edit");
        provider.duringWrite = () -> provider.physical.remove(original);

        transport.sender().send(workspace.getId(), revision);

        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision))
                .singleElement()
                .satisfies(copy -> {
                    assertThat(copy.getWriteStartedAt()).isNotNull();
                    assertThat(copy.getReadback()).isEqualTo(FeedbackCopyReadback.ABSENT);
                });
        assertThat(feedback.findById(revision).orElseThrow().getState()).isEqualTo(FeedbackState.FAILED);
        refuseRetry(revision);
    }

    /**
     * A write that the provider refused may be sent again. Once the lineage closed, that retry is a new write, so it is
     * not sent. The cutoff passes after the editor's own check, so the write fence decides.
     */
    @Test
    void shouldNotRetryAnEditOnceTheLineageClosed() {
        prepare(false);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        var posted = Map.copyOf(provider.physical);
        UUID revision = edit("retry-after-the-lineage");
        provider.updateFailure = Failure.LIMITED;
        transport.sender().send(workspace.getId(), revision);
        jdbc.update(
                "UPDATE agent_action SET attempts = max_attempts - 1 WHERE lane_key = ? AND state = 'EXECUTING'",
                executionLane(revision));
        ActionTestSupport.due(jdbc, executionLane(revision));
        transport.sender().send(workspace.getId(), revision);
        assertThat(feedback.findById(revision).orElseThrow().getState()).isEqualTo(FeedbackState.FAILED);
        int refused = provider.updates;
        provider.updateFailure = Failure.NONE;
        store.retry(workspace.getId(), revision, developerId);
        duringRead = () -> pastRetention(feedbackId);

        transport.sender().send(workspace.getId(), revision);

        assertThat(provider.updates).isEqualTo(refused);
        assertThat(provider.physical).isEqualTo(posted);
        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision))
                .singleElement()
                .satisfies(copy -> assertThat(copy.getStopReason()).isEqualTo(FeedbackStopReason.LINEAGE_CLOSED));
        assertThat(feedback.findById(revision).orElseThrow().getStopReason())
                .isEqualTo(FeedbackStopReason.LINEAGE_CLOSED);
    }

    /**
     * The closed lineage decides before the provider is read. A comment that is gone would otherwise withhold the edit
     * as unconfirmed delivery, which is not why it stops.
     */
    @Test
    void shouldRecordTheClosedLineageBeforeTheProviderIsRead() {
        prepare(false);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        UUID revision = repairs.prepare(changed("Cover the exception path."), feedbackId, "preflight")
                .pieces()
                .getFirst()
                .feedbackId();
        provider.physical.clear();
        pastRetention(feedbackId);

        transport.sender().send(workspace.getId(), revision);

        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision))
                .singleElement()
                .satisfies(copy -> assertThat(copy.getStopReason()).isEqualTo(FeedbackStopReason.LINEAGE_CLOSED));
        assertThat(feedback.findById(revision).orElseThrow().getStopReason())
                .isEqualTo(FeedbackStopReason.LINEAGE_CLOSED);
    }

    /**
     * The lineage closes by its oldest revision, not by the one the edit targets: a recent revision whose first version
     * is past retention is closed too.
     */
    @Test
    void shouldCloseALineageByItsOldestRevision() {
        prepare(false);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        UUID first = repairs.prepare(changed("Cover the exception path."), feedbackId, "first")
                .pieces()
                .getFirst()
                .feedbackId();
        transport.sender().send(workspace.getId(), first);
        UUID second = repairs.prepare(changed("Cover the timeout path."), first, "second")
                .pieces()
                .getFirst()
                .feedbackId();
        assertThat(visibility.closedToEdits(workspace.getId(), second)).isFalse();
        pastRetention(feedbackId);

        assertThat(visibility.closedToEdits(workspace.getId(), first)).isTrue();
        assertThatThrownBy(() -> repairs.check(changed("Cover the null path."), first, "third"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("past the retention period");
        transport.sender().send(workspace.getId(), second);
        assertThat(feedback.findById(second).orElseThrow().getStopReason())
                .isEqualTo(FeedbackStopReason.LINEAGE_CLOSED);
        assertThat(provider.updates).isEqualTo(1);
    }

    /**
     * Only a quiet edit continues a lineage. A row that replaces an old one without editing it starts its own, so the
     * old date does not close it.
     */
    @Test
    void shouldNotCloseARowThatReplacesWithoutEditing() {
        prepare(false);
        transport(false).sender().send(workspace.getId(), feedbackId);
        UUID revision = repairs.prepare(changed("Cover the exception path."), feedbackId, "not-an-edit")
                .pieces()
                .getFirst()
                .feedbackId();
        jdbc.update(
                "UPDATE feedback SET composition = composition - 'editOf' WHERE workspace_id = ? AND id = ?",
                workspace.getId(),
                revision);
        pastRetention(feedbackId);

        assertThat(visibility.closedToEdits(workspace.getId(), revision)).isFalse();
        assertThat(visibility.closedToEdits(workspace.getId(), feedbackId)).isTrue();
    }

    /**
     * Retention or a person's erasure can delete a revision's predecessor. The revision keeps its {@code editOf}, but
     * the foreign key clears {@code replaces_id}, so the lineage start is lost. The lineage then counts as closed, also
     * while the revision itself is recent.
     */
    @Test
    void shouldCloseALineageWhosePredecessorWasDeleted() {
        prepare(false);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        UUID revision = repairs.prepare(changed("Cover the exception path."), feedbackId, "cut")
                .pieces()
                .getFirst()
                .feedbackId();
        transport.sender().send(workspace.getId(), revision);
        assertThat(visibility.closedToEdits(workspace.getId(), revision)).isFalse();

        // As retention or an erasure does: the predecessor's own rows go with it, and the foreign key cuts the chain.
        jdbc.update("DELETE FROM feedback WHERE workspace_id = ? AND id = ?", workspace.getId(), feedbackId);
        assertThat(jdbc.queryForObject(
                        "SELECT replaces_id FROM feedback WHERE workspace_id = ? AND id = ?",
                        UUID.class,
                        workspace.getId(),
                        revision))
                .isNull();

        assertThat(visibility.closedToEdits(workspace.getId(), revision)).isTrue();
        assertThatThrownBy(() -> repairs.check(changed("Cover the timeout path."), revision, "after-cut"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("past the retention period");
    }

    /**
     * The summary's write is proven absent, then the cutoff passes before the line note's fence. Neither copy is on the
     * provider, so the edit ends withheld for the closed lineage, not failed: a retry would be a new write.
     */
    @Test
    void shouldWithholdAnAbsentCopyOnceTheLineageClosesDuringAnEdit() {
        prepare(true);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        UUID summary = children().getFirst().getId();
        UUID revision = repairs.prepare(changed("Cover the exception path.", true), feedbackId, "absent-then-closed")
                .pieces()
                .getFirst()
                .feedbackId();
        provider.duringWrite = () -> {
            provider.physical.remove(summary);
            duringRead = () -> pastRetention(feedbackId);
        };

        transport.sender().send(workspace.getId(), revision);

        var edited = copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision);
        assertThat(edited).allSatisfy(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WITHHELD);
            assertThat(copy.getStopReason()).isEqualTo(FeedbackStopReason.LINEAGE_CLOSED);
        });
        assertThat(edited.getFirst().getReadback()).isEqualTo(FeedbackCopyReadback.ABSENT);
        assertThat(edited.get(1).getWriteStartedAt()).isNull();
        var row = feedback.findById(revision).orElseThrow();
        assertThat(row.getState()).isEqualTo(FeedbackState.WITHHELD);
        assertThat(row.getStopReason()).isEqualTo(FeedbackStopReason.LINEAGE_CLOSED);
    }

    /**
     * The cutoff passes while the summary is written, and the line note is gone from the provider. The note stops
     * because the lineage closed, which the editor checks again before it reads the note.
     */
    @Test
    void shouldCheckTheLineageAgainForEachCopyOfAnEdit() {
        prepare(true);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        UUID note = children().get(1).getId();
        UUID revision = repairs.prepare(changed("Cover the exception path.", true), feedbackId, "gone-note")
                .pieces()
                .getFirst()
                .feedbackId();
        provider.duringWrite = () -> {
            pastRetention(feedbackId);
            provider.physical.remove(note);
        };

        transport.sender().send(workspace.getId(), revision);

        var edited = copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision);
        assertThat(edited.getFirst().getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(edited.get(1).getState()).isEqualTo(FeedbackCopyState.WITHHELD);
        assertThat(edited.get(1).getStopReason()).isEqualTo(FeedbackStopReason.LINEAGE_CLOSED);
    }

    /**
     * The cutoff passes while the provider is read, and the comment is gone. No edit follows because the lineage
     * closed, so that is the recorded reason, not unconfirmed delivery.
     */
    @Test
    void shouldRecordTheClosedLineageWhenTheCutoffPassesDuringTheRead() {
        prepare(false);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        UUID revision = repairs.prepare(changed("Cover the exception path."), feedbackId, "closed-during-read")
                .pieces()
                .getFirst()
                .feedbackId();
        duringRead = () -> {
            pastRetention(feedbackId);
            provider.physical.clear();
        };

        transport.sender().send(workspace.getId(), revision);

        assertThat(provider.updates).isZero();
        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision))
                .singleElement()
                .satisfies(copy -> {
                    assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WITHHELD);
                    assertThat(copy.getStopReason()).isEqualTo(FeedbackStopReason.LINEAGE_CLOSED);
                });
        assertThat(feedback.findById(revision).orElseThrow().getStopReason())
                .isEqualTo(FeedbackStopReason.LINEAGE_CLOSED);
    }

    @Test
    void shouldEditAndWithdrawAnOutdatedNoteWithAConfirmedProviderMoveWithoutPostingAgain() {
        prepare(true);
        movedByProvider = true;
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        var posted = children().get(1);
        var readback = repairs.status(workspace.getId(), reviewId).copies().get(1);
        assertThat(readback.status()).isEqualTo(CopyReadback.Status.MOVED_BY_PROVIDER);
        assertThat(readback.outdated()).isTrue();

        UUID revision = repairs.prepare(changed("Cover the exception path.", true), feedbackId, "moved-note")
                .pieces()
                .getFirst()
                .feedbackId();
        transport.sender().send(workspace.getId(), revision);
        var edited = copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision)
                .get(1);
        assertThat(edited.getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(edited.getExternalRef()).isEqualTo(posted.getExternalRef());

        EarlierDecisions.withdraw(context, workspace.getId(), revision, developerId);
        transport.sender().send(workspace.getId(), revision);
        assertThat(provider.retracted).contains(edited.getId());
        assertThat(provider.noteCreates).isEqualTo(1);
    }

    /** The provider shows the note's range from another first line. The edit would change a note that moved. */
    @Test
    void shouldNotEditANoteWhoseRangeStartsOnAnotherLine() {
        prepare(true);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        var posted = children().get(1);
        UUID revision = repairs.prepare(changed("Cover the exception path.", true), feedbackId, "moved-start")
                .pieces()
                .getFirst()
                .feedbackId();
        movedTo = new CommentAnchor(
                Objects.requireNonNull(posted.getPath()),
                Objects.requireNonNull(posted.getStartLine()) - 1,
                posted.getEndLine(),
                CommentSides.forComment(posted.getSide()));

        transport.sender().send(workspace.getId(), revision);

        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision)
                        .get(1))
                .satisfies(copy -> {
                    assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WITHHELD);
                    assertThat(copy.getStopReason()).isEqualTo(FeedbackStopReason.DELIVERY_UNCONFIRMED);
                    assertThat(copy.getWriteStartedAt()).isNull();
                });
    }

    /** The account can change before the edit reads the comment, or between that read and the write. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldWithholdAnEditOfACopyThatAnotherAccountWrote(boolean read) {
        prepare(true);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        var onWork = Map.copyOf(provider.physical);
        UUID revision = repairs.prepare(changed("Cover the exception path.", true), feedbackId, "other-account")
                .pieces()
                .getFirst()
                .feedbackId();
        provider.otherAccount = true;
        authorRead = read;

        transport.sender().send(workspace.getId(), revision);

        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision))
                .hasSize(2)
                .allSatisfy(copy -> {
                    assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WITHHELD);
                    assertThat(copy.getStopReason()).isEqualTo(FeedbackStopReason.WRITTEN_BY_ANOTHER_ACCOUNT);
                });
        var row = feedback.findById(revision).orElseThrow();
        assertThat(row.getState()).isEqualTo(FeedbackState.WITHHELD);
        assertThat(row.getStopReason()).isEqualTo(FeedbackStopReason.WRITTEN_BY_ANOTHER_ACCOUNT);
        assertThat(provider.physical).isEqualTo(onWork);
    }

    /**
     * Retention deletes the predecessor before the edit's first write. The edit writes nothing and ends withheld for
     * the closed lineage, not failed.
     */
    @Test
    void shouldWithholdAnEditWhosePredecessorWasDeletedBeforeItsWrite() {
        prepare(false);
        var transport = transport(false);
        transport.sender().send(workspace.getId(), feedbackId);
        UUID revision = repairs.prepare(changed("Cover the exception path."), feedbackId, "deleted-before-write")
                .pieces()
                .getFirst()
                .feedbackId();
        jdbc.update("DELETE FROM feedback WHERE workspace_id = ? AND id = ?", workspace.getId(), feedbackId);

        transport.sender().send(workspace.getId(), revision);

        assertThat(provider.updates).isZero();
        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), revision))
                .singleElement()
                .satisfies(copy -> {
                    assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WITHHELD);
                    assertThat(copy.getStopReason()).isEqualTo(FeedbackStopReason.LINEAGE_CLOSED);
                    assertThat(copy.getWriteStartedAt()).isNull();
                });
        var row = feedback.findById(revision).orElseThrow();
        assertThat(row.getState()).isEqualTo(FeedbackState.WITHHELD);
        assertThat(row.getStopReason()).isEqualTo(FeedbackStopReason.LINEAGE_CLOSED);
    }

    private void deleteExpired() {
        lineages.deleteExpired(workspace.getId(), Instant.now().minus(retention.feedbackRetention()));
    }

    /** Moves the revision's dates one day past the retention cutoff that deletes feedback. */
    private void pastRetention(UUID id) {
        jdbc.update(
                "UPDATE feedback SET created_at = now() - CAST(? AS interval), delivered_at = now() - CAST(? AS interval)"
                        + " WHERE workspace_id = ? AND id = ?",
                retention.feedbackRetention().plusDays(1).toString(),
                retention.feedbackRetention().plusDays(1).toString(),
                workspace.getId(),
                id);
    }

    private FeedbackDraft changed(String words) {
        return changed(words, false);
    }

    private FeedbackDraft changed(String words, boolean note) {
        var draft = draft(note);
        return new FeedbackDraft(
                draft.id(),
                draft.workspaceId(),
                draft.reviewId(),
                draft.itemId(),
                draft.developerId(),
                draft.destination(),
                draft.state(),
                draft.stopReason(),
                words,
                draft.basis(),
                draft.copies(),
                draft.checks(),
                draft.composition(),
                draft.page());
    }

    private record Transport(Sender sender, FeedbackProviderReadback readback) {}

    private Transport transport(boolean humanEdited) {
        var reader = mock(CommentCopyReader.class);
        when(reader.kind()).thenReturn(IntegrationKind.GITHUB);
        when(reader.read(any(), any())).thenAnswer(call -> {
            List<CopyReadRequest> requested = call.getArgument(1);
            var hook = duringRead;
            duringRead = null;
            if (hook != null) hook.run();
            if (notesLimited && requested.getFirst().anchor() != null)
                throw new ProviderReply.ThrottleException(Instant.now().plusSeconds(600));
            return requested.stream()
                    .map(copy -> {
                        if (readbackUnavailable) throw new IllegalStateException("Provider unavailable");
                        if (humanEdited) return CopyReadback.refused(copy.copyId(), CopyReadback.Status.HUMAN_EDITED);
                        UUID external = UUID.fromString(copy.externalRef());
                        String body = provider.physical.get(external);
                        if (missingFromListing || body == null)
                            return CopyReadback.refused(copy.copyId(), CopyReadback.Status.GONE);
                        if (provider.otherAccount && authorRead)
                            return CopyReadback.refused(copy.copyId(), CopyReadback.Status.WRITTEN_BY_ANOTHER_ACCOUNT);
                        if (!copy.writeMarker().equals(provider.markers.get(external)))
                            return CopyReadback.refused(copy.copyId(), CopyReadback.Status.NOT_OWNED);
                        boolean moved = movedByProvider && copy.anchor() != null;
                        return new CopyReadback(
                                copy.copyId(),
                                moved ? CopyReadback.Status.MOVED_BY_PROVIDER : CopyReadback.Status.FOUND,
                                body + "\n" + provider.markers.get(external),
                                "<p>Provider rendered: " + body + "</p>",
                                copy.anchor() == null || movedTo == null ? copy.anchor() : movedTo,
                                false,
                                moved);
                    })
                    .toList();
        });
        var targets = FeedbackTargetResolverMocks.unmoved();
        when(targets.resolve(any())).thenReturn(target);
        when(targets.resolveExisting(any())).thenReturn(target);
        var readback = new FeedbackProviderReadback(
                feedback,
                copies,
                targets,
                List.of(reader),
                new TransactionTemplate(transactionManager),
                mapper,
                Clock.systemUTC(),
                mock(ApplicationEventPublisher.class),
                removals,
                actions);
        var editor = new FeedbackOwnCopyEditor(
                copies,
                feedback,
                List.of(reader),
                List.of(provider),
                List.of(provider),
                transactions,
                visibility,
                targets,
                Clock.systemUTC());
        var sender = new FeedbackSendService(
                transactions,
                targets,
                List.of(provider),
                new PostedCopyCorrector(copies, visibility, List.of(provider), List.of(provider), corrections, targets),
                new FeedbackReadbackMeters(new SimpleMeterRegistry()),
                readback,
                editor,
                gate,
                mock(SilentModeQuery.class),
                Clock.systemUTC());
        return new Transport(sender(sender), readback);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldFinishAnEditWhenItsCommentDisappears(boolean started) {
        prepare(false);
        var transport = transport(false);
        long ws = workspace.getId();
        transport.sender().send(ws, feedbackId);
        UUID revision = edit("lost-comment");
        if (started) {
            provider.updateFailure = Failure.AFTER_CREATE;
            transport.sender().send(ws, revision);
            assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(ws, revision)
                            .getFirst()
                            .getState())
                    .isEqualTo(FeedbackCopyState.WRITE_STARTED);
            PostgreSQLTestContainer.ownerJdbc()
                    .update(
                            "UPDATE comment_placement SET readback='TRANSIENT',last_error='Lost reply',stop_reason='DELIVERY_UNCONFIRMED' WHERE owner_id=?",
                            revision);
            ActionTestSupport.due(jdbc, executionLane(revision));
            provider.updateFailure = Failure.NONE;
        }

        deletedOnWork(children().getFirst());
        if (started) {
            assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(ws, revision)
                            .getFirst())
                    .extracting(
                            FeedbackCopy::getState,
                            FeedbackCopy::getSeen,
                            FeedbackCopy::getReadback,
                            FeedbackCopy::getLastError,
                            FeedbackCopy::getStopReason)
                    .containsExactly(
                            FeedbackCopyState.WRITE_STARTED,
                            "GONE",
                            FeedbackCopyReadback.TRANSIENT,
                            "Lost reply",
                            FeedbackStopReason.DELIVERY_UNCONFIRMED);
        }
        transport.sender().send(ws, revision);

        var copy = copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(ws, revision)
                .getFirst();
        if (started) assertThat(copy.getReadback()).isEqualTo(FeedbackCopyReadback.ABSENT);
        else assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WITHHELD);
        assertThat(sends.findById(revision).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
        refuseRetry(revision);
        assertThat(provider.updates).isEqualTo(started ? 1 : 0);
        assertThat(provider.physical).isEmpty();
    }

    @Test
    void shouldExplainWhyTheCommentCannotBeEdited() {
        prepare(false);
        transport(false).sender().send(workspace.getId(), feedbackId);
        deletedOnWork(children().getFirst());
        assertThatThrownBy(() -> edit("missing-comment")).hasMessageContaining("The comment is no longer on the work.");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldEraseTheReceiptOfADeletedComment(boolean eraseAccount) {
        developerId = anotherMember("departing-author", "879" + workspace.getId());
        prepareDelivery();
        prepare(false);
        sender.send(workspace.getId(), feedbackId);
        var original = children().getFirst();
        String url = Objects.requireNonNull(original.getExternalUrl());
        deletedOnWork(original);
        assertThat(commentsToRemove()).containsExactly(url);

        if (eraseAccount) {
            assertThatThrownBy(() -> context.getBean(AccountPurger.class).purge(developerId))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Account erasure has not completed");
            UUID request = Objects.requireNonNull(jdbc.queryForObject(
                    "SELECT id FROM person_data_request WHERE (scope_json::jsonb)->>'accountId'=?",
                    UUID.class,
                    Long.toString(developerId)));
            var erasure = context.getBean(PersonDataService.class);
            var stopped = erasure.get(request);
            assertThat(stopped.request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
            assertThat(stopped.request().getFailureCode()).isEqualTo("EXTERNAL_COPIES_REQUIRE_REMOVAL");
            assertThat(stopped.externalDeliveries())
                    .containsExactly(new PersonDataContributor.ExternalDelivery(workspace.getId(), url));
            assertThat(children()).extracting(FeedbackCopy::getId).containsExactly(original.getId());

            long admin =
                    Objects.requireNonNull(persistInstanceAdmin("Administrator").getId());
            erasure.requestErasure(request, admin, true, false);
            erasure.run(request);
            assertThat(erasure.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
            assertThat(context.getBean(AccountRepository.class)
                            .findById(developerId)
                            .orElseThrow()
                            .getStatus())
                    .isEqualTo(Account.Status.DELETED);
        } else {
            retentionService.purgeWorkspace(workspace.getId(), tomorrow());
            assertThat(feedback.findById(feedbackId)).isEmpty();
        }
        assertThat(children()).isEmpty();
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForList(
                                "SELECT copy_id FROM comment_placement WHERE workspace_id=? AND copy_id=?",
                                UUID.class,
                                workspace.getId(),
                                original.getId()))
                .isEmpty();
    }
}
