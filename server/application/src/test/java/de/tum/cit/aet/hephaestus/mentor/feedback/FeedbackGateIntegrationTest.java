package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheck;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultAdmissionPolicy;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import java.sql.Timestamp;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.node.JsonNodeFactory;

class FeedbackGateIntegrationTest extends AbstractFeedbackIntegrationTest {
    @Autowired
    FeedbackGate gate;

    @Autowired
    FeedbackDeliveryPolicy delivery;

    @Autowired
    ResultAdmissionPolicy admissionPolicy;

    @Autowired
    ReviewRepository reviews;

    @Autowired
    WebTestClient webTestClient;

    @Autowired
    SqlStatementCounter statements;

    @MockitoBean(name = "scmItemService", enforceOverride = true)
    ScmItemService source;

    @MockitoBean
    EvidenceAuthorization authorization;

    @Nullable
    Feedback supportedFeedback;

    ItemRef supportedItem;
    long supportedPracticeId;

    Feedback piece;

    @BeforeEach
    void admitPolicyRevision() {
        // A workspace that stored no default has no copy on the work, so the checks of a work copy store one.
        jdbc.update("""
            UPDATE workspace SET practices_enabled=true,practice_rollout_revision=4,
                practice_default_feedback_mode='AUTOMATIC',work_copy_enabled=true WHERE id=?
            """, workspace.getId());
        jdbc.update("UPDATE review SET rollout_revision=4 WHERE workspace_id=? AND id=?", workspace.getId(), reviewId);
        piece = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        supportedItem = new ItemRef(workspace.getId(), itemId, new ItemKind("scm.pull_request"), 42L, null, null);
    }

    private void supportOnWorkFeedback() {
        supportOnWorkFeedback(resultWithStateFilter("state", "open"));
    }

    private void supportOnWorkFeedback(Result result) {
        jdbc.update("""
            INSERT INTO instance_settings(id,silent_mode_engaged,version) VALUES(1,false,0)
            ON CONFLICT(id) DO UPDATE SET silent_mode_engaged=false
            """);
        supportedFeedback = piece(FeedbackDestination.ON_WORK, FeedbackState.READY, null);
        bind(supportedFeedback, result);
        supportedPracticeId = result.getPracticeId();
        jdbc.update("UPDATE account SET feedback_delivery_enabled=true WHERE id=?", developerId);
        when(source.supports(supportedItem)).thenReturn(true);
        when(source.pin(supportedItem, null)).thenReturn(snapshot(supportedItem, "open", "v1"));
        when(authorization.permitsForNewDelivery(
                        eq(workspace.getId()), any(), eq(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .thenReturn(Set.of(result.getId()));
    }

    @Test
    void shouldRecordWorkCopyOffWhenTheWorkspaceTurnedTheCopyOnTheWorkOff() {
        supportOnWorkFeedback();
        assertThat(check().allowed()).isTrue();

        jdbc.update("UPDATE workspace SET work_copy_enabled=false WHERE id=?", workspace.getId());

        var refused = check();
        assertThat(refused.allowed()).isFalse();
        assertThat(refused.reason()).isEqualTo(FeedbackStopReason.WORK_COPY_OFF);
    }

    @Test
    void shouldRecordWorkCopyOffWhenAPracticeOverrideTurnedTheCopyOnTheWorkOff() {
        supportOnWorkFeedback();
        jdbc.update(
                "UPDATE practice SET feedback_mode='AUTOMATIC',work_copy_enabled=false WHERE id=?",
                supportedPracticeId);

        assertThat(check().reason()).isEqualTo(FeedbackStopReason.WORK_COPY_OFF);
    }

    @Test
    void shouldNotLetAnOverrideTurnOnACopyOnTheWorkThatTheWorkspaceTurnedOff() {
        supportOnWorkFeedback();
        jdbc.update("UPDATE workspace SET work_copy_enabled=false WHERE id=?", workspace.getId());
        jdbc.update(
                "UPDATE practice SET feedback_mode='AUTOMATIC',work_copy_enabled=true WHERE id=?", supportedPracticeId);

        assertThat(check().reason()).isEqualTo(FeedbackStopReason.WORK_COPY_OFF);
    }

    @Test
    void shouldKeepThePracticePageOpenWhenTheCopyOnTheWorkIsOff() {
        supportOnWorkFeedback();
        jdbc.update("UPDATE workspace SET work_copy_enabled=false WHERE id=?", workspace.getId());
        var page = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        bind(page, resultWithStateFilter("state", "open"));

        assertThat(gate.evaluate(page, FeedbackCheckStage.EGRESS).reason())
                .isNotEqualTo(FeedbackStopReason.WORK_COPY_OFF);
    }

    /**
     * The stop reaches the copy on the work and the practice page. The resume opens neither again for feedback whose
     * review was asked for before the stop, and what the person already got stays.
     */
    @Test
    void shouldRefuseWaitingFeedbackOfAStoppedPracticeAndKeepItUnsentAfterTheResume() {
        var result = resultWithStateFilter("state", "open");
        supportOnWorkFeedback(result);
        var page = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        bind(page, result);
        var seen = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.DELIVERED, AT);
        bind(seen, result);
        assertThat(check().allowed()).isTrue();
        assertThat(reasonOf(page)).isNull();
        assertThat(reasonOf(seen)).isNull();

        jdbc.update("UPDATE practice SET state='STOPPED',stopped_at=now() WHERE id=?", supportedPracticeId);

        assertThat(check().reason()).isEqualTo(FeedbackStopReason.PRACTICE_STOPPED);
        assertThat(reasonOf(page)).isEqualTo(FeedbackStopReason.PRACTICE_STOPPED);
        assertThat(gate.evaluate(page, FeedbackCheckStage.COMPOSITION).reason())
                .isEqualTo(FeedbackStopReason.PRACTICE_STOPPED);

        jdbc.update("UPDATE practice SET state='ACTIVE' WHERE id=?", supportedPracticeId);

        assertThat(check().reason()).isEqualTo(FeedbackStopReason.PRACTICE_STOPPED);
        assertThat(reasonOf(page)).isEqualTo(FeedbackStopReason.PRACTICE_STOPPED);
        assertThat(reasonOf(seen)).as("already delivered").isNull();
        prepare(page);
        assertThat(deliveryOf(page)).isEqualTo("WITHHELD:PRACTICE_STOPPED");
        prepare(Objects.requireNonNull(supportedFeedback));
        assertThat(deliveryOf(supportedFeedback)).isEqualTo("WITHHELD:PRACTICE_STOPPED");
        assertThat(sendsOf(supportedFeedback)).isEmpty();
    }

    /** A posted copy can still be corrected after the resume, and a copy that was never posted stays unsent. */
    @Test
    void shouldTellAPostedCopyFromTheRestOfItsFeedbackAfterItsPracticeWasStoppedAndResumed() {
        var result = resultWithStateFilter("state", "open");
        supportOnWorkFeedback(result);
        var partly = piece(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, AT);
        bind(partly, result);
        summary(partly, FeedbackCopyState.POSTED);
        UUID note = FeedbackIds.copy(partly.getId(), FeedbackCopyKind.LINE_NOTE, 1);
        copies.saveAndFlush(FeedbackCopy.builder()
                .id(note)
                .workspaceId(workspace.getId())
                .feedbackId(partly.getId())
                .kind(FeedbackCopyKind.LINE_NOTE)
                .position(1)
                .body("Cover the failure case.")
                .path("src/A.java")
                .startLine(10)
                .endLine(12)
                .side(CitationSide.NEW)
                .state(FeedbackCopyState.PLANNED)
                .writeKey(note.toString())
                .writeMarker(FeedbackTestMarkers.copyMarker(note))
                .createdAt(AT)
                .build());
        assertThat(gate.stoppedSinceReview(partly)).isFalse();

        jdbc.update("UPDATE practice SET state='STOPPED',stopped_at=now() WHERE id=?", supportedPracticeId);
        jdbc.update("UPDATE practice SET state='ACTIVE' WHERE id=?", supportedPracticeId);

        assertThat(reasonOf(partly)).isNull();
        assertThat(gate.stoppedSinceReview(partly)).isTrue();
    }

    /** A review that was asked for after the stop belongs to the resumed practice, so its feedback is sent. */
    @Test
    void shouldSendTheFeedbackOfAReviewThatWasAskedForAfterTheResume() {
        supportOnWorkFeedback();
        jdbc.update(
                "UPDATE practice SET stopped_at=? WHERE id=?",
                Timestamp.from(AT.minusSeconds(60)),
                supportedPracticeId);

        assertThat(check().allowed()).isTrue();
    }

    private @Nullable FeedbackStopReason reasonOf(Feedback row) {
        return gate.evaluate(row, FeedbackCheckStage.EGRESS).reason();
    }

    @AfterEach
    void restoreInstanceDeliveryBrake() {
        jdbc.update("UPDATE instance_settings SET silent_mode_engaged=true WHERE id=1");
    }

    private FeedbackCheck check() {
        return gate.evaluate(Objects.requireNonNull(supportedFeedback), FeedbackCheckStage.EGRESS);
    }

    private static ItemSnapshot snapshot(ItemRef item, String state, String version) {
        return snapshot(item, Map.of("state", state), version);
    }

    private static ItemSnapshot snapshot(ItemRef item, Map<String, String> state, String version) {
        return ItemFixtures.snapshot(item, state)
                .version(new ItemVersion(version, null))
                .integration(new WorkspaceConnectionRef(IntegrationKind.GITHUB, 1, null, 1L))
                .label(ItemFixtures.label()
                        .itemId(item.itemId())
                        .title("Change")
                        .noun("pull request")
                        .integration(IntegrationKind.GITHUB)
                        .build())
                .build();
    }

    /** #5291: a batch reads its pieces' reviews with the workspace in the query, never by id alone. */
    @Test
    void shouldReadTheReviewsOfABatchWithTheWorkspaceInTheQuery() {
        var piece = onWork(resultWithStateFilter("state", "open"));
        doReturn(new ProductItemQuery.FingerprintRead(Map.of(), null))
                .when(productItems)
                .read(eq(supportedItem), any(), any(), isNull());
        var byIdOnly = Pattern.compile("from review \\w+ where \\w+\\.id in");
        var inWorkspace = Pattern.compile("from review \\w+ where \\w+\\.workspace_id=\\? and \\w+\\.id in");

        var measured = statements.measure(
                () -> gate.evaluateAll(workspace.getId(), List.of(piece), FeedbackCheckStage.EGRESS));

        assertThat(measured.value()).containsKey(piece.getId());
        assertThat(measured.sql()).noneMatch(sql -> byIdOnly.matcher(sql).find());
        assertThat(measured.sql()).anyMatch(sql -> inWorkspace.matcher(sql).find());
    }

    @Test
    void shouldRefuseAnEditedPracticeAfterReadingItsPersistedCurrentVersion() {
        supportOnWorkFeedback();
        assertThat(check().allowed()).isTrue();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            Long next = jdbc.queryForObject("""
                SELECT nextval(pg_get_serial_sequence('practice_version','id'))
                """, Long.class);
            jdbc.update("""
                INSERT INTO practice_version(id,workspace_id,practice_id,number,definition)
                SELECT ?,workspace_id,practice_id,number+1,
                    jsonb_set(definition,'{criteria}','"A changed standard."'::jsonb)
                FROM practice_version
                WHERE id=(SELECT current_version_id FROM practice WHERE id=?)
                """, next, supportedPracticeId);
            jdbc.update("UPDATE practice SET current_version_id=? WHERE id=?", next, supportedPracticeId);
        });
        assertThat(check().reason()).isEqualTo(FeedbackStopReason.REVIEWED_VERSION_CHANGED);
    }

    @Test
    void shouldKeepReadableFeedbackCurrentWhenAnotherPieceNeedsUnavailableSources() {
        var readable = resultWithStateFilter("state", "open");
        supportOnWorkFeedback(readable);
        var first = Objects.requireNonNull(supportedFeedback);
        var unavailable = resultWithStateFilter("state", "open");
        var second = onWork(unavailable);
        var comments = new SourceKind("scm.pull-request.comments");
        jdbc.update(
                "UPDATE review_practice SET capture_decision=?::jsonb WHERE workspace_id=? AND review_id=? AND practice_id=?",
                mapper.writeValueAsString(Map.of(
                        "sourceFingerprints", Map.of(CORE.value(), "a".repeat(64), comments.value(), "b".repeat(64)))),
                workspace.getId(),
                reviewId,
                unavailable.getPracticeId());
        doReturn(new ProductItemQuery.FingerprintRead(Map.of(), null))
                .when(productItems)
                .read(eq(supportedItem), eq(Set.of(CORE, comments)), any(), isNull());
        when(authorization.permitsForNewDelivery(
                        eq(workspace.getId()), any(), eq(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .thenAnswer(invocation -> invocation.<Collection<Result>>getArgument(1).stream()
                        .map(Result::getId)
                        .collect(Collectors.toSet()));

        var together = gate.evaluateAll(workspace.getId(), List.of(first, second), FeedbackCheckStage.EGRESS);

        for (var each : List.of(first, second))
            assertThat(together.get(each.getId()))
                    .usingRecursiveComparison()
                    .ignoringFields("checkedAt")
                    .isEqualTo(gate.evaluate(each, FeedbackCheckStage.EGRESS));
        assertThat(checkOf(together, first).allowed()).isTrue();
        assertThat(checkOf(together, second).reason()).isEqualTo(FeedbackStopReason.UNCORROBORATED);
        assertThat(results.findById(unavailable.getId()).orElseThrow().getEndedAt())
                .isNull();
    }

    @Test
    void shouldWithholdUnavailableCurrentProofWithoutClaimingTheWorkChanged() {
        var result = resultWithStateFilter("state", "open");
        supportOnWorkFeedback(result);
        doReturn(new ProductItemQuery.FingerprintRead(Map.of(), null))
                .when(productItems)
                .read(eq(supportedItem), any(), any(), isNull());
        var check = check();
        assertThat(check.allowed()).isFalse();
        assertThat(check.reason()).isEqualTo(FeedbackStopReason.UNCORROBORATED);
        assertThat(check.facts().currentVersion()).isFalse();
        assertThat(results.findById(result.getId()).orElseThrow().getEndedAt()).isNull();
        assertThat(feedback.findById(Objects.requireNonNull(supportedFeedback).getId())
                        .orElseThrow()
                        .getState())
                .isEqualTo(FeedbackState.READY);
    }

    /** A private piece too: a tool that refuses the server for now says nothing about the evidence. */
    @Test
    void shouldNameWorkThatItsToolRefusesNowInsteadOfMissingEvidence() {
        var result = resultWithStateFilter("state", "open");
        supportOnWorkFeedback(result);
        bind(piece, result);
        doReturn(new ProductItemQuery.FingerprintRead(Map.of(), "SOURCE_NOT_READY"))
                .when(productItems)
                .read(eq(supportedItem), any(), any(), isNull());
        assertThat(gate.evaluate(piece, FeedbackCheckStage.COMPOSITION).reason())
                .isEqualTo(FeedbackStopReason.UNCORROBORATED);

        when(source.refusedForNow(supportedItem)).thenReturn(true);

        assertThat(gate.evaluate(piece, FeedbackCheckStage.COMPOSITION).reason())
                .isEqualTo(FeedbackStopReason.ITEM_NOT_VISIBLE);
    }

    @Test
    void shouldRefuseChangedWorkAndClosedWorkAgainstThePersistedStateFilter() {
        supportOnWorkFeedback();
        when(source.pin(supportedItem, null)).thenReturn(snapshot(supportedItem, "open", "v2"));
        doReturn(new ProductItemQuery.FingerprintRead(Map.of(CORE, "b".repeat(64)), null))
                .when(productItems)
                .read(eq(supportedItem), any(), any(), isNull());
        assertThat(check().reason()).isEqualTo(FeedbackStopReason.REVIEWED_VERSION_CHANGED);
        doReturn(new ProductItemQuery.FingerprintRead(CURRENT_SOURCES, null))
                .when(productItems)
                .read(eq(supportedItem), any(), any(), isNull());
        when(source.pin(supportedItem, null)).thenReturn(snapshot(supportedItem, "closed", "v1"));
        var check = check();
        assertThat(check.reason()).isEqualTo(FeedbackStopReason.ITEM_STATE_INELIGIBLE);
        assertThat(check.facts().currentVersion()).isTrue();
    }

    @Test
    void shouldDeliverOnlyToWorkWhosePublishedDraftStatusTheVersionAllows() {
        supportOnWorkFeedback(resultWithStateFilter("draftStatus", "NOT_DRAFT"));
        when(source.pin(supportedItem, null))
                .thenReturn(snapshot(supportedItem, Map.of("state", "OPEN", "draftStatus", "NOT_DRAFT"), "v1"));
        assertThat(check().allowed()).isTrue();
        when(source.pin(supportedItem, null))
                .thenReturn(snapshot(supportedItem, Map.of("state", "OPEN", "draftStatus", "DRAFT"), "v1"));
        assertThat(check().reason()).isEqualTo(FeedbackStopReason.ITEM_STATE_INELIGIBLE);
        // A snapshot without the required dimension stays refused, as before the adapter published it.
        when(source.pin(supportedItem, null))
                .thenReturn(
                        snapshot(supportedItem, Map.of("state", "OPEN", "draft", "false", "merged", "false"), "v1"));
        assertThat(check().reason()).isEqualTo(FeedbackStopReason.ITEM_STATE_INELIGIBLE);
    }

    @ParameterizedTest
    @CsvSource({
        "ITEM_REMOVED,ITEM_GONE",
        "ITEM_NOT_VISIBLE,ITEM_NOT_VISIBLE",
        "CONSENT_WITHHELD,CONSENT_WITHHELD",
        "SOURCE_NOT_READY,ITEM_NOT_VISIBLE"
    })
    void shouldWithholdUnreadableWorkWithItsOwnReason(ItemCaptureCode code, FeedbackStopReason reason) {
        supportOnWorkFeedback(result());
        when(source.pin(supportedItem, null)).thenThrow(new ItemCaptureException(code, "Unavailable"));
        assertThat(check().reason()).isEqualTo(reason);
    }

    @Test
    void shouldNameUnreadableWorkInsteadOfItsUnverifiableSources() {
        supportOnWorkFeedback(resultWithStateFilter("state", "open"));
        doReturn(new ProductItemQuery.FingerprintRead(Map.of(), "ITEM_NOT_VISIBLE"))
                .when(productItems)
                .read(eq(supportedItem), any(), any(), isNull());
        when(source.pin(supportedItem, null))
                .thenThrow(new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "Unavailable"));
        assertThat(check().reason()).isEqualTo(FeedbackStopReason.ITEM_NOT_VISIBLE);
    }

    @Test
    void shouldAdmitAnyStateWhenTheVersionRequiresNone() {
        supportOnWorkFeedback(result());
        when(source.pin(supportedItem, null)).thenReturn(snapshot(supportedItem, Map.of(), "v1"));
        assertThat(check().allowed()).isTrue();
    }

    @Test
    void shouldWithholdFeedbackOnMergedOrClosedWorkAndKeepPrivateDestinationsWhenTheWorkspaceDoesNotPostAfterMerge() {
        var result = result();
        supportOnWorkFeedback(result);
        var onWork = Objects.requireNonNull(supportedFeedback);
        var page = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        bind(page, result);
        var conversation = piece(FeedbackDestination.CONVERSATION, FeedbackState.READY, null);
        bind(conversation, result);

        workState(Map.of("state", "MERGED", "draftStatus", "NOT_DRAFT"));
        prepare(page);
        prepare(conversation);
        assertThat(deliveryOf(page)).isEqualTo("READY:-");
        assertThat(deliveryOf(conversation)).isEqualTo("READY:-");
        prepare(onWork);
        assertThat(deliveryOf(onWork)).isEqualTo("WITHHELD:ITEM_MERGED");
        assertThat(sendsOf(onWork)).isEmpty();

        var closed = onWork(result());
        workState(Map.of("state", "CLOSED", "draftStatus", "NOT_DRAFT"));
        prepare(closed);
        assertThat(deliveryOf(closed)).isEqualTo("WITHHELD:ITEM_CLOSED");
        assertThat(sendsOf(closed)).isEmpty();
    }

    @Test
    void shouldPostFeedbackOnMergedWorkWhenTheWorkspacePostsAfterMerge() {
        var result = result();
        supportOnWorkFeedback(result);
        var onWork = Objects.requireNonNull(supportedFeedback);
        jdbc.update("UPDATE workspace SET practice_deliver_to_merged=true WHERE id=?", workspace.getId());

        workState(Map.of("state", "MERGED", "draftStatus", "NOT_DRAFT"));
        prepare(onWork);

        assertThat(deliveryOf(onWork)).isEqualTo("READY:-");
        assertThat(sendsOf(onWork)).containsExactly("POST:PENDING");
    }

    @Test
    void shouldWithholdFeedbackOnADraftEvenWhenThePracticeAsksForNoStateAndPostFeedbackOnceItIsNoLongerADraft() {
        var result = result();
        supportOnWorkFeedback(result);
        var draft = Objects.requireNonNull(supportedFeedback);
        var page = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        bind(page, result);

        workState(Map.of("state", "OPEN", "draftStatus", "DRAFT"));
        prepare(page);
        assertThat(deliveryOf(page)).isEqualTo("READY:-");
        prepare(draft);
        assertThat(deliveryOf(draft)).isEqualTo("WITHHELD:ITEM_STATE_INELIGIBLE");
        assertThat(sendsOf(draft)).isEmpty();

        // Feedback of a review that ends after the work left draft.
        var ready = onWork(result());
        workState(Map.of("state", "OPEN", "draftStatus", "NOT_DRAFT"));
        prepare(ready);
        assertThat(deliveryOf(ready)).isEqualTo("READY:-");
        assertThat(sendsOf(ready)).containsExactly("POST:PENDING");
    }

    @Test
    void shouldAdmitThePrivateFeedbackOfAnIssueReviewWhenCommentsOnTheWorkAreOff() {
        // An item's kind is immutable, so the issue is its own item with its own review.
        itemKind = "scm.issue";
        createReviewOn(Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id,kind,source_id,created_at) VALUES (?,'scm.issue',42,?) RETURNING id",
                Long.class,
                workspace.getId(),
                Timestamp.from(AT))));
        jdbc.update("UPDATE review SET rollout_revision=4 WHERE workspace_id=? AND id=?", workspace.getId(), reviewId);
        jdbc.update("UPDATE account SET feedback_delivery_enabled=false WHERE id=?", developerId);
        var result = result();
        var page = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        bind(page, result);
        var conversation = piece(FeedbackDestination.CONVERSATION, FeedbackState.READY, null);
        bind(conversation, result);
        when(authorization.permitsForNewDelivery(
                        eq(workspace.getId()), any(), eq(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .thenReturn(Set.of(result.getId()));

        prepare(page);
        prepare(conversation);

        assertThat(deliveryOf(page)).isEqualTo("READY:-");
        assertThat(deliveryOf(conversation)).isEqualTo("READY:-");
        assertThat(storedCompositionCheck(page).allowed()).isTrue();
        assertThat(storedCompositionCheck(page).facts().deliveryEnabled()).isTrue();
        assertThat(storedCompositionCheck(conversation).allowed()).isTrue();
        assertThat(storedCompositionCheck(conversation).facts().deliveryEnabled())
                .isTrue();
    }

    @Test
    void shouldPostNoCopyOnThePullRequestAndKeepItsPrivateFeedbackWhenCommentsOnTheWorkAreOff() {
        var result = result();
        supportOnWorkFeedback(result);
        var onWork = Objects.requireNonNull(supportedFeedback);
        var page = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        bind(page, result);
        var conversation = piece(FeedbackDestination.CONVERSATION, FeedbackState.READY, null);
        bind(conversation, result);
        jdbc.update("UPDATE account SET feedback_delivery_enabled=false WHERE id=?", developerId);

        prepare(onWork);
        prepare(page);
        prepare(conversation);

        assertThat(deliveryOf(onWork)).isEqualTo("WITHHELD:DELIVERY_OFF");
        assertThat(sendsOf(onWork)).isEmpty();
        assertThat(storedCompositionCheck(onWork).facts().deliveryEnabled()).isFalse();
        assertThat(deliveryOf(page)).isEqualTo("READY:-");
        assertThat(deliveryOf(conversation)).isEqualTo("READY:-");
        assertThat(storedCompositionCheck(page).allowed()).isTrue();
        assertThat(storedCompositionCheck(conversation).allowed()).isTrue();
    }

    /** The composition check that preparation stored on the piece's row. */
    private FeedbackCheck storedCompositionCheck(Feedback row) {
        var checks = feedback.findById(row.getId()).orElseThrow().getChecks();
        return Objects.requireNonNull(checks.get(FeedbackCheckStage.COMPOSITION))
                .checks()
                .getFirst();
    }

    private void workState(Map<String, String> state) {
        when(source.pin(supportedItem, null)).thenReturn(snapshot(supportedItem, state, "v1"));
        when(authorization.permitsForNewDelivery(
                        eq(workspace.getId()), any(), eq(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .thenAnswer(call -> call.<Collection<Result>>getArgument(1).stream()
                        .map(Result::getId)
                        .collect(Collectors.toSet()));
    }

    @Test
    void shouldApplyTheSameLivePermissionLossToBothCardBases() {
        supportOnWorkFeedback();
        var kept = resultWithStateFilter("state", "open");
        var revoked = resultWithStateFilter("state", "open");
        long ws = workspace.getId();
        var unanswered = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        var answered = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        var mask = JsonNodeFactory.instance.objectNode();
        mask.putArray(FeedbackDisplayEvidence.OMITTED).add("1");
        answered.setComposition(mask);
        feedback.saveAndFlush(answered);
        var pair = List.of(unanswered, answered);
        for (var card : pair) {
            bind(card, kept);
            basis.saveAndFlush(FeedbackBasis.builder()
                    .id(FeedbackIds.basis(card.getId(), revoked.getId(), null))
                    .workspaceId(ws)
                    .feedbackId(card.getId())
                    .resultId(revoked.getId())
                    .developerId(developerId)
                    .ordinal(1)
                    .build());
        }
        when(authorization.permitsForNewDelivery(eq(ws), any(), eq(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .thenReturn(Set.of(kept.getId(), revoked.getId()));
        assertThat(gate.evaluateAll(ws, pair, FeedbackCheckStage.EGRESS).values())
                .allSatisfy(check -> assertThat(check.allowed()).isTrue());
        when(authorization.permitsForNewDelivery(eq(ws), any(), eq(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .thenReturn(Set.of(kept.getId()));
        var denied = delivery.checkAll(ws, pair, FeedbackCheckStage.EGRESS);
        assertThat(denied.values()).hasSize(2).allSatisfy(check -> {
            assertThat(check.allowed()).isFalse();
            assertThat(check.reason()).isEqualTo(FeedbackStopReason.EVIDENCE_NOT_PERMITTED);
        });
        assertThat(Objects.requireNonNull(denied.get(answered.getId())).facts())
                .isEqualTo(
                        Objects.requireNonNull(denied.get(unanswered.getId())).facts());
    }

    @Test
    void shouldDecideEveryPieceInOneReadExactlyAsItIsDecidedOnItsOwn() {
        supportOnWorkFeedback();
        var admitted = Objects.requireNonNull(supportedFeedback);
        var closedOnly = onWork(resultWithStateFilter("state", "closed"));
        var incorrect = onWork(resultWithStateFilter("state", "open"));
        jdbc.update(
                "INSERT INTO result_mark(id,workspace_id,result_id,kind,reason,created_at)"
                        + " VALUES(gen_random_uuid(),?,?,'INCORRECT','This observation is wrong.',now())",
                workspace.getId(),
                resultsOf(incorrect).getFirst().getId());
        var fenced = onWork(resultWithStateFilter("state", "open"));
        summary(fenced, FeedbackCopyState.WRITE_STARTED);
        var cancelledReview = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO"
                        + " review(id,workspace_id,item_id,kind,item_version,origin,status,ordered_at,created_at,"
                        + "completed_at,stop_reason,version_kind,audience) VALUES (?,?,?,'ITEM','v1','REQUEST','CANCELLED',?,?,?,"
                        + "'CANCELLED_BY_ADMIN','ITEM_REVISION','PERSONAL')",
                cancelledReview,
                workspace.getId(),
                itemId,
                Timestamp.from(AT),
                Timestamp.from(AT),
                Timestamp.from(AT));
        var cancelled = feedback.saveAndFlush(copyOf(piece, cancelledReview, developerId, workspace.getId(), itemId));
        var secondRecipient = Objects.requireNonNull(
                ensureMembership(workspace, persistUser("feedback-second"), Membership.WorkspaceRole.MEMBER)
                        .getAccountId());
        jdbc.update("UPDATE account SET feedback_delivery_enabled=false WHERE id=?", secondRecipient);
        var optedOut = feedback.saveAndFlush(copyOf(admitted, reviewId, secondRecipient, workspace.getId(), itemId));
        var optedOutPage = feedback.saveAndFlush(copyOf(piece, reviewId, secondRecipient, workspace.getId(), itemId));
        var denied = onWork(resultWithStateFilter("state", "open"));
        var elsewhereOwner = persistUser("feedback-elsewhere-owner");
        var elsewhere = createWorkspace(
                "feedback-elsewhere", "Feedback elsewhere", "feedback-elsewhere-org", AccountType.ORG, elsewhereOwner);
        var foreignItem = jdbc.queryForObject(
                "INSERT INTO item(workspace_id,kind,source_id,created_at) VALUES (?,'scm.pull_request',43,?) RETURNING id",
                Long.class,
                elsewhere.getId(),
                Timestamp.from(AT));
        var foreignReview = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO"
                        + " review(id,workspace_id,item_id,kind,item_version,origin,status,ordered_at,created_at,version_kind,audience)"
                        + " VALUES (?,?,?,'ITEM','v1','REQUEST','RUNNING',?,?,'ITEM_REVISION','PERSONAL')",
                foreignReview,
                elsewhere.getId(),
                foreignItem,
                Timestamp.from(AT),
                Timestamp.from(AT));
        var foreign = feedback.saveAndFlush(copyOf(
                piece,
                foreignReview,
                accountId(elsewhereOwner),
                elsewhere.getId(),
                Objects.requireNonNull(foreignItem)));
        var allowed = Stream.of(admitted, closedOnly, incorrect, fenced)
                .map(each -> resultsOf(each).getFirst().getId())
                .collect(Collectors.toSet());
        when(authorization.permitsForNewDelivery(
                        eq(workspace.getId()), any(), eq(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .thenAnswer(i -> i.<Collection<Result>>getArgument(1).stream()
                        .map(Result::getId)
                        .filter(allowed::contains)
                        .collect(Collectors.toSet()));
        var pieces = List.of(admitted, closedOnly, incorrect, fenced, denied, cancelled, optedOut, optedOutPage, piece);

        var together = gate.evaluateAll(
                workspace.getId(),
                Stream.concat(pieces.stream(), Stream.of(foreign)).toList(),
                FeedbackCheckStage.EGRESS);

        // A piece of another workspace in the batch gets no answer; every other piece gets the one it gets alone.
        assertThat(together.keySet())
                .containsExactlyElementsOf(pieces.stream().map(Feedback::getId).toList());
        for (var each : pieces) {
            var alone = gate.evaluate(each, FeedbackCheckStage.EGRESS);
            assertThat(together.get(each.getId()))
                    .usingRecursiveComparison()
                    .ignoringFields("checkedAt")
                    .isEqualTo(alone);
        }
        assertThat(checkOf(together, admitted).allowed()).isTrue();
        assertThat(checkOf(together, closedOnly).reason()).isEqualTo(FeedbackStopReason.ITEM_STATE_INELIGIBLE);
        assertThat(checkOf(together, incorrect).reason()).isEqualTo(FeedbackStopReason.RESULT_MARKED_INCORRECT);
        assertThat(checkOf(together, fenced).facts().writeStarted()).isTrue();
        assertThat(checkOf(together, admitted).facts().writeStarted()).isFalse();
        assertThat(checkOf(together, cancelled).reason()).isEqualTo(FeedbackStopReason.REVIEW_CANCELLED);
        assertThat(checkOf(together, denied).reason()).isEqualTo(FeedbackStopReason.EVIDENCE_NOT_PERMITTED);
        // Comments on the work stop only the copy on the work, never the developer's own page. The page copy has no
        // basis, so the gate passes the setting and stops it for its evidence.
        assertThat(checkOf(together, optedOut).reason()).isEqualTo(FeedbackStopReason.DELIVERY_OFF);
        assertThat(checkOf(together, optedOutPage).reason()).isEqualTo(FeedbackStopReason.EVIDENCE_NOT_PERMITTED);
        assertThat(checkOf(together, optedOutPage).facts().deliveryEnabled()).isTrue();
    }

    private Feedback onWork(Result result) {
        var piece = piece(FeedbackDestination.ON_WORK, FeedbackState.READY, null);
        bind(piece, result);
        return piece;
    }

    private static Feedback copyOf(Feedback source, UUID review, long developer, long workspaceId, long item) {
        return Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspaceId)
                .reviewId(review)
                .itemId(item)
                .developerId(developer)
                .destination(source.getDestination())
                .state(FeedbackState.READY)
                .body(source.getBody())
                .createdAt(AT)
                .build();
    }

    private static FeedbackCheck checkOf(Map<UUID, FeedbackCheck> checks, Feedback piece) {
        return Objects.requireNonNull(checks.get(piece.getId()));
    }

    private List<Result> resultsOf(Feedback feedback) {
        return results.findByWorkspaceIdAndIdIn(
                workspace.getId(),
                basis.findByWorkspaceIdAndFeedbackIdOrderByOrdinalAscIdAsc(workspace.getId(), feedback.getId()).stream()
                        .map(FeedbackBasis::getResultId)
                        .toList());
    }

    @Test
    void shouldRefuseFeedbackOfAReviewFromBeforeSendingWasPaused() {
        jdbc.update("UPDATE workspace SET practice_rollout_revision=5 WHERE id=?", workspace.getId());
        var check = gate.evaluate(piece, FeedbackCheckStage.EGRESS);
        assertThat(check.reason()).isEqualTo(FeedbackStopReason.WORKSPACE_DELIVERY_PAUSED);
        assertThat(check.facts().admittedRolloutRevision()).isEqualTo(4);
        assertThat(check.facts().evaluatedRolloutRevision()).isEqualTo(5);
    }

    @Test
    void shouldRefuseOptedOutDeveloperWhenTheNativeAccountChoiceChanges() {
        jdbc.update("UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=?", developerId);
        assertThat(gate.evaluate(piece, FeedbackCheckStage.EGRESS).reason()).isEqualTo(FeedbackStopReason.NO_AI);
    }

    @Test
    void shouldRefuseUnselectedDeveloperWhenNativeMembershipLeavesSelectedScope() {
        jdbc.update("UPDATE workspace SET review_scope_people='SELECTED' WHERE id=?", workspace.getId());
        jdbc.update(
                "UPDATE membership SET review_selected=false WHERE workspace_id=? AND account_id=?",
                workspace.getId(),
                developerId);
        assertThat(gate.evaluate(piece, FeedbackCheckStage.EGRESS).reason())
                .isEqualTo(FeedbackStopReason.OUTSIDE_CURRENT_SCOPE);
    }

    /**
     * Each review setting stops only what it is about. Generated paths need a monitored repository, so
     * {@code PracticeReviewSettingsServiceTest} covers them.
     */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "{\"deliverToMerged\":true} | - | -",
                "{\"defaultFeedbackMode\":\"ON_REQUEST\"} | - | FEEDBACK_ON_REQUEST",
                "{\"workCopyEnabled\":false} | - | WORK_COPY_OFF",
                "{\"deliveryStatus\":\"PAUSED\"} | - | WORKSPACE_DELIVERY_PAUSED",
                "{\"reviewScope\":{\"repositories\":\"SELECTED\",\"people\":\"ALL\",\"selectedRepositories\":[],\"accountIds\":[]}}"
                        + " | OUTSIDE_REVIEW_SCOPE | OUTSIDE_CURRENT_SCOPE"
            })
    void shouldStopOnlyWhatTheChangedReviewSettingIsAbout(String change, String admission, String sending) {
        supportOnWorkFeedback();
        inARepository();
        // The practice follows the workspace, so that a changed default reaches it.
        jdbc.update("UPDATE practice SET feedback_mode=NULL WHERE id=?", supportedPracticeId);
        assertThat(check().reason()).isNull();

        changeSettings(mapper.readTree(change));

        var review = reviews.findByIdAndWorkspaceId(reviewId, workspace.getId()).orElseThrow();
        assertThat(Objects.requireNonNullElse(
                        admissionPolicy
                                .assess(workspace.getId(), review, UUID.randomUUID())
                                .scopeReason(),
                        "-"))
                .as("a running review")
                .isEqualTo(admission);
        var refusal = check().reason();
        assertThat(refusal == null ? "-" : refusal.name())
                .as("waiting feedback")
                .isEqualTo(sending);
    }

    private void inARepository() {
        // An item never changes its parent, so the test sets it past the guard.
        new TransactionTemplate(transactionManager).executeWithoutResult(ignored -> {
            jdbc.execute("SET LOCAL session_replication_role = 'replica'");
            jdbc.update("""
                WITH repository AS (INSERT INTO item(workspace_id,kind,source_id,created_at)
                  VALUES (?,'scm.repository',4242,now()) RETURNING id)
                UPDATE item SET parent_id=(SELECT id FROM repository) WHERE workspace_id=? AND id=?
                """, workspace.getId(), workspace.getId(), itemId);
        });
        // The work now names its repository, so the stubs of the work without one no longer match.
        when(source.supports(any())).thenReturn(true);
        when(source.pin(any(), any())).thenReturn(snapshot(supportedItem, "open", "v1"));
        doReturn(new ProductItemQuery.FingerprintRead(CURRENT_SOURCES, null))
                .when(productItems)
                .read(any(), any(), any(), isNull());
    }

    @Test
    void shouldSendAfterAResumeOnlyFeedbackOfReviewsFromAfterThePause() {
        Set<UUID> permitted = new HashSet<>();
        jdbc.update("""
            INSERT INTO instance_settings(id,silent_mode_engaged,version) VALUES(1,false,0)
            ON CONFLICT(id) DO UPDATE SET silent_mode_engaged=false
            """);
        jdbc.update("UPDATE account SET feedback_delivery_enabled=true WHERE id=?", developerId);
        when(source.supports(supportedItem)).thenReturn(true);
        when(source.pin(supportedItem, null)).thenReturn(snapshot(supportedItem, "open", "v1"));
        when(authorization.permitsForNewDelivery(
                        eq(workspace.getId()), any(), eq(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .thenAnswer(call -> {
                    Collection<Result> asked = call.getArgument(1);
                    return asked.stream()
                            .map(Result::getId)
                            .filter(permitted::contains)
                            .collect(Collectors.toSet());
                });
        Feedback beforePause = readyOnWorkAdmittedAt(4, permitted);

        setDeliveryStatus("PAUSED");
        assertThat(workspaceRolloutRevision()).isEqualTo(5);
        Feedback duringPause = readyOnWorkAdmittedAt(5, permitted);
        Feedback notAskedDuringPause = readyOnWorkAdmittedAt(4, permitted);
        Feedback endedAfterResume = readyOnWorkAdmittedAt(5, permitted);

        prepare(beforePause);
        prepare(duringPause);
        assertThat(deliveryOf(beforePause)).isEqualTo("WITHHELD:WORKSPACE_DELIVERY_PAUSED");
        assertThat(deliveryOf(duringPause)).isEqualTo("WITHHELD:WORKSPACE_DELIVERY_PAUSED");

        setDeliveryStatus("ACTIVE");
        assertThat(workspaceRolloutRevision()).isEqualTo(5);
        Feedback afterResume = readyOnWorkAdmittedAt(5, permitted);

        prepare(beforePause);
        prepare(duringPause);
        prepare(notAskedDuringPause);
        prepare(endedAfterResume);
        prepare(afterResume);
        assertThat(deliveryOf(beforePause)).isEqualTo("WITHHELD:WORKSPACE_DELIVERY_PAUSED");
        assertThat(deliveryOf(notAskedDuringPause)).isEqualTo("WITHHELD:WORKSPACE_DELIVERY_PAUSED");
        assertThat(deliveryOf(duringPause)).isEqualTo("WITHHELD:WORKSPACE_DELIVERY_PAUSED");
        assertThat(deliveryOf(afterResume)).isEqualTo("READY:-");
        assertThat(sendsOf(beforePause)).isEmpty();
        assertThat(sendsOf(duringPause)).isEmpty();
        assertThat(sendsOf(notAskedDuringPause)).isEmpty();
        assertThat(sendsOf(endedAfterResume)).containsExactly("POST:PENDING");
        assertThat(sendsOf(afterResume)).containsExactly("POST:PENDING");
    }

    /** A ready on-work piece of its own review, admitted under the given rollout revision. */
    private Feedback readyOnWorkAdmittedAt(long rolloutRevision, Set<UUID> permitted) {
        reviewId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO review(id,workspace_id,item_id,kind,item_version,origin,status,ordered_at,created_at,"
                        + "rollout_revision,version_kind,audience) VALUES (?,?,?,'ITEM','v1','REQUEST','RUNNING',?,?,?,"
                        + "'ITEM_REVISION','PERSONAL')",
                reviewId,
                workspace.getId(),
                itemId,
                Timestamp.from(AT),
                Timestamp.from(AT),
                rolloutRevision);
        Result result = resultWithStateFilter("state", "open");
        permitted.add(result.getId());
        Feedback onWork = piece(FeedbackDestination.ON_WORK, FeedbackState.READY, null);
        bind(onWork, result);
        return onWork;
    }

    private void prepare(Feedback row) {
        delivery.prepared(feedback.findById(row.getId()).orElseThrow(), null);
    }

    private String deliveryOf(Feedback row) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT state || ':' || coalesce(stop_reason, '-') FROM feedback WHERE workspace_id=? AND id=?",
                String.class,
                workspace.getId(),
                row.getId()));
    }

    private List<@Nullable String> sendsOf(Feedback row) {
        return sends.findById(row.getId()).stream()
                .<@Nullable String>map(send -> send.getAction() + ":" + send.getState())
                .toList();
    }

    private long workspaceRolloutRevision() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT practice_rollout_revision FROM workspace WHERE id=?", Long.class, workspace.getId()));
    }

    private void setDeliveryStatus(String status) {
        changeSettings(Map.of("deliveryStatus", status));
    }

    private void changeSettings(Object change) {
        String token = "mock-jwt-sub-" + developerId;
        String etag = Objects.requireNonNull(webTestClient
                .get()
                .uri("/workspaces/{slug}/practices/review-settings", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .returnResult(Void.class)
                .getResponseHeaders()
                .getETag());
        webTestClient
                .patch()
                .uri("/workspaces/{slug}/practices/review-settings", workspace.getWorkspaceSlug())
                .headers(headers -> {
                    headers.setBearerAuth(token);
                    headers.setIfMatch(etag);
                })
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(change)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }
}
