package de.tum.cit.aet.hephaestus.mentoring.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.actions.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.actions.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.mentoring.settings.FeedbackSettingsFixtures;
import de.tum.cit.aet.hephaestus.mentoring.spi.FeedbackCheck;
import de.tum.cit.aet.hephaestus.mentoring.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.mentoring.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentoring.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.practice.settings.PracticeSettingsFixtures;
import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeReviewCoverageService;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSettingsFixtures;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SilentModeRows;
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
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingUse;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.node.JsonNodeFactory;

class FeedbackGateIntegrationTest extends AbstractFeedbackIntegrationTest {
    @Autowired
    FeedbackGate gate;

    @Autowired
    Members members;

    @Autowired
    FeedbackDeliveryPolicy delivery;

    @Autowired
    ApplicationContext context;

    @Autowired
    PracticeReviewCoverageService coverage;

    @Autowired
    WorkspaceQueries workspaceQueries;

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
            UPDATE workspace SET practices_enabled=true WHERE id=?
            """, workspace.getId());
        PracticeSettingsFixtures.automaticWithWorkCopy(workspace.getId());
        ReviewSettingsFixtures.row(PostgreSQLTestContainer.ownerJdbc(), workspace.getId());
        FeedbackSettingsFixtures.pauses(workspace.getId(), 4);
        jdbc.update("UPDATE review SET rollout_revision=4 WHERE workspace_id=? AND id=?", workspace.getId(), reviewId);
        piece = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        supportedItem =
                new ItemRef(workspace.getId(), itemId, new ItemKind("scm.pull_request"), 42L, null, null, "GITHUB");
    }

    private void supportOnWorkFeedback() {
        supportOnWorkFeedback(checkWithStateFilter("state", "open"));
    }

    private void supportOnWorkFeedback(ReviewCheck check) {
        SilentModeRows.turnOff(jdbc);
        supportedFeedback = piece(FeedbackDestination.ON_WORK, FeedbackState.READY, null);
        bind(supportedFeedback, check);
        supportedPracticeId = check.getPracticeId();
        jdbc.update("UPDATE account SET feedback_delivery_enabled=true WHERE id=?", developerId);
        when(source.supports(supportedItem)).thenReturn(true);
        when(source.pin(supportedItem, null)).thenReturn(snapshot(supportedItem, "open", "v1"));
        when(authorization.permitsForNewDelivery(
                        eq(workspace.getId()), any(), eq(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .thenReturn(Set.of(check.getId()));
    }

    @Test
    void shouldRecordWorkCopyOffWhenTheWorkspaceTurnedTheCopyOnTheWorkOff() {
        supportOnWorkFeedback();
        assertThat(gateDecision().allowed()).isTrue();

        PracticeSettingsFixtures.workCopyOff(workspace.getId());

        var refused = gateDecision();
        assertThat(refused.allowed()).isFalse();
        assertThat(refused.reason()).isEqualTo(FeedbackStopReason.WORK_COPY_OFF);
    }

    @Test
    void shouldRecordWorkCopyOffWhenAPracticeOverrideTurnedTheCopyOnTheWorkOff() {
        supportOnWorkFeedback();
        jdbc.update(
                "UPDATE practice SET feedback_mode='AUTOMATIC',work_copy_enabled=false WHERE id=?",
                supportedPracticeId);

        assertThat(gateDecision().reason()).isEqualTo(FeedbackStopReason.WORK_COPY_OFF);
    }

    @Test
    void shouldNotLetAnOverrideTurnOnACopyOnTheWorkThatTheWorkspaceTurnedOff() {
        supportOnWorkFeedback();
        PracticeSettingsFixtures.workCopyOff(workspace.getId());
        jdbc.update(
                "UPDATE practice SET feedback_mode='AUTOMATIC',work_copy_enabled=true WHERE id=?", supportedPracticeId);

        assertThat(gateDecision().reason()).isEqualTo(FeedbackStopReason.WORK_COPY_OFF);
    }

    @Test
    void shouldKeepThePracticePageOpenWhenTheCopyOnTheWorkIsOff() {
        supportOnWorkFeedback();
        PracticeSettingsFixtures.workCopyOff(workspace.getId());
        var page = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        bind(page, checkWithStateFilter("state", "open"));

        assertThat(gate.evaluate(page, FeedbackCheckStage.EGRESS).reason())
                .isNotEqualTo(FeedbackStopReason.WORK_COPY_OFF);
    }

    /**
     * The stop reaches the copy on the work and the practice page. The resume opens neither again for feedback whose
     * review was asked for before the stop, and what the person already got stays.
     */
    @Test
    void shouldRefuseWaitingFeedbackOfAStoppedPracticeAndKeepItUnsentAfterTheResume() {
        var stored = checkWithStateFilter("state", "open");
        supportOnWorkFeedback(stored);
        var page = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        bind(page, stored);
        var seen = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.DELIVERED, AT);
        bind(seen, stored);
        assertThat(gateDecision().allowed()).isTrue();
        assertThat(reasonOf(page)).isNull();
        assertThat(reasonOf(seen)).isNull();

        jdbc.update("UPDATE practice SET state='STOPPED',stopped_at=now() WHERE id=?", supportedPracticeId);

        assertThat(gateDecision().reason()).isEqualTo(FeedbackStopReason.PRACTICE_STOPPED);
        assertThat(reasonOf(page)).isEqualTo(FeedbackStopReason.PRACTICE_STOPPED);
        assertThat(gate.evaluate(page, FeedbackCheckStage.COMPOSITION).reason())
                .isEqualTo(FeedbackStopReason.PRACTICE_STOPPED);

        jdbc.update("UPDATE practice SET state='ACTIVE' WHERE id=?", supportedPracticeId);

        assertThat(gateDecision().reason()).isEqualTo(FeedbackStopReason.PRACTICE_STOPPED);
        assertThat(reasonOf(page)).isEqualTo(FeedbackStopReason.PRACTICE_STOPPED);
        assertThat(reasonOf(seen)).as("already delivered").isNull();
        prepare(page);
        assertThat(deliveryOf(page)).isEqualTo("WITHHELD:PRACTICE_STOPPED");
        prepare(Objects.requireNonNull(supportedFeedback));
        assertThat(deliveryOf(supportedFeedback)).isEqualTo("WITHHELD:PRACTICE_STOPPED");
        assertThat(sendsOf(supportedFeedback)).isEmpty();
    }

    /** A posted copy can still be corrected after the resume. */
    @Test
    void shouldAllowPartlyPostedFeedbackAfterItsPracticeWasStoppedAndResumed() {
        var stored = checkWithStateFilter("state", "open");
        supportOnWorkFeedback(stored);
        var partly = piece(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, AT);
        bind(partly, stored);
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

        jdbc.update("UPDATE practice SET state='STOPPED',stopped_at=now() WHERE id=?", supportedPracticeId);
        jdbc.update("UPDATE practice SET state='ACTIVE' WHERE id=?", supportedPracticeId);

        assertThat(reasonOf(partly)).isNull();
    }

    /** A review that was asked for after the stop belongs to the resumed practice, so its feedback is sent. */
    @Test
    void shouldSendTheFeedbackOfAReviewThatWasAskedForAfterTheResume() {
        supportOnWorkFeedback();
        jdbc.update(
                "UPDATE practice SET stopped_at=? WHERE id=?",
                Timestamp.from(AT.minusSeconds(60)),
                supportedPracticeId);

        assertThat(gateDecision().allowed()).isTrue();
    }

    private @Nullable FeedbackStopReason reasonOf(Feedback row) {
        return gate.evaluate(row, FeedbackCheckStage.EGRESS).reason();
    }

    @AfterEach
    void restoreInstanceDeliveryBrake() {
        SilentModeRows.turnOn(jdbc);
    }

    private FeedbackCheck gateDecision() {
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
        var piece = onWork(checkWithStateFilter("state", "open"));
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

    @ParameterizedTest
    @CsvSource({
        "true,false,false,PRACTICE_CHANGED",
        "false,true,false,WORK_CHANGED",
        "true,true,false,WORK_AND_PRACTICE_CHANGED",
        "false,false,true,REVIEWED_VERSION_CHANGED"
    })
    void shouldStoreTheChangesThatStoppedDelivery(
            boolean practice, boolean work, boolean replaced, FeedbackStopReason expected) {
        var stored = checkWithStateFilter("state", "open");
        supportOnWorkFeedback(stored);
        var piece = Objects.requireNonNull(supportedFeedback);
        summary(piece, FeedbackCopyState.PLANNED);
        assertThat(gateDecision().allowed()).isTrue();
        if (practice) changePractice();
        if (work) changeWork();
        if (replaced) replace(stored);

        assertThat(gateDecision().reason()).isEqualTo(expected);
        prepare(piece);

        assertThat(deliveryOf(piece)).isEqualTo("WITHHELD:" + expected);
        assertThat(storedCompositionCheck(piece).reason()).isEqualTo(expected);
        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), piece.getId()))
                .extracting(FeedbackCopy::getStopReason)
                .containsExactly(expected);
        assertThat(sendsOf(piece)).isEmpty();
    }

    /** Stores the same answer again on the same work, one second later, so {@code check} no longer holds. */
    private void replace(ReviewCheck check) {
        assertThat(jdbc.update("""
                INSERT INTO review_check SELECT (jsonb_populate_record(NULL::review_check, to_jsonb(r) || jsonb_build_object(
                  'id', gen_random_uuid(), 'recorded_at', r.recorded_at + interval '1 second'))).*
                FROM review_check r WHERE r.workspace_id=? AND r.id=?
                """, workspace.getId(), check.getId())).isOne();
    }

    private void changeWork() {
        doReturn(new ProductItemQuery.FingerprintRead(Map.of(CORE, "b".repeat(64)), null))
                .when(productItems)
                .read(eq(supportedItem), any(), any(), isNull());
    }

    /** Only the capture of this check differs from the work, so the other checks about the work stay current. */
    private void changeWorkSince(ReviewCheck check) {
        assertThat(jdbc.update(
                        "UPDATE review_practice SET capture_decision=?::jsonb"
                                + " WHERE workspace_id=? AND review_id=? AND practice_id=?",
                        mapper.writeValueAsString(Map.of("sourceFingerprints", Map.of(CORE.value(), "b".repeat(64)))),
                        workspace.getId(),
                        check.getReviewId(),
                        check.getPracticeId()))
                .isOne();
    }

    private void changePractice() {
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
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldCombineChangesAcrossSupportingResultsInEitherOrder(boolean workFirst) {
        var first = check();
        var second = check();
        supportOnWorkFeedback(workFirst ? second : first);
        var piece = Objects.requireNonNull(supportedFeedback);
        bind(piece, workFirst ? first : second);
        changePractice();
        changeWorkSince(workFirst ? first : second);

        assertThat(gateDecision().reason()).isEqualTo(FeedbackStopReason.WORK_AND_PRACTICE_CHANGED);
        assertThat(gate.evaluateAll(workspace.getId(), List.of(piece), FeedbackCheckStage.EGRESS)
                        .get(piece.getId()))
                .extracting(FeedbackCheck::reason)
                .isEqualTo(FeedbackStopReason.WORK_AND_PRACTICE_CHANGED);
    }

    @Test
    void shouldKeepAnIncorrectMarkAheadOfAChange() {
        var check = check();
        supportOnWorkFeedback(check);
        changePractice();
        markIncorrect(check.getId());
        assertThat(gateDecision().reason()).isEqualTo(FeedbackStopReason.CHECK_MARKED_INCORRECT);
    }

    @Test
    void shouldKeepReadableFeedbackCurrentWhenAnotherPieceNeedsUnavailableSources() {
        var readable = checkWithStateFilter("state", "open");
        supportOnWorkFeedback(readable);
        var first = Objects.requireNonNull(supportedFeedback);
        var unavailable = checkWithStateFilter("state", "open");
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
                .thenAnswer(invocation -> invocation.<Collection<ReviewCheck>>getArgument(1).stream()
                        .map(ReviewCheck::getId)
                        .collect(Collectors.toSet()));

        var together = gate.evaluateAll(workspace.getId(), List.of(first, second), FeedbackCheckStage.EGRESS);

        for (var each : List.of(first, second))
            assertThat(together.get(each.getId()))
                    .usingRecursiveComparison()
                    .ignoringFields("checkedAt")
                    .isEqualTo(gate.evaluate(each, FeedbackCheckStage.EGRESS));
        assertThat(checkOf(together, first).allowed()).isTrue();
        assertThat(checkOf(together, second).reason()).isEqualTo(FeedbackStopReason.UNCORROBORATED);
    }

    @Test
    void shouldWithholdUnavailableCurrentProofWithoutClaimingTheWorkChanged() {
        var stored = checkWithStateFilter("state", "open");
        supportOnWorkFeedback(stored);
        doReturn(new ProductItemQuery.FingerprintRead(Map.of(), null))
                .when(productItems)
                .read(eq(supportedItem), any(), any(), isNull());
        var check = gateDecision();
        assertThat(check.allowed()).isFalse();
        assertThat(check.reason()).isEqualTo(FeedbackStopReason.UNCORROBORATED);
        assertThat(check.facts().currentVersion()).isFalse();
        assertThat(feedback.findById(Objects.requireNonNull(supportedFeedback).getId())
                        .orElseThrow()
                        .getState())
                .isEqualTo(FeedbackState.READY);
    }

    /** A private piece too: a tool that refuses the server for now says nothing about the evidence. */
    @Test
    void shouldNameWorkThatItsToolRefusesNowInsteadOfMissingEvidence() {
        var stored = checkWithStateFilter("state", "open");
        supportOnWorkFeedback(stored);
        bind(piece, stored);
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
        changeWork();
        assertThat(gateDecision().reason()).isEqualTo(FeedbackStopReason.WORK_CHANGED);
        doReturn(new ProductItemQuery.FingerprintRead(CURRENT_SOURCES, null))
                .when(productItems)
                .read(eq(supportedItem), any(), any(), isNull());
        when(source.pin(supportedItem, null)).thenReturn(snapshot(supportedItem, "closed", "v1"));
        var check = gateDecision();
        assertThat(check.reason()).isEqualTo(FeedbackStopReason.ITEM_STATE_INELIGIBLE);
        assertThat(check.facts().currentVersion()).isTrue();
    }

    @Test
    void shouldDeliverOnlyToWorkWhosePublishedDraftStatusTheVersionAllows() {
        supportOnWorkFeedback(checkWithStateFilter("draftStatus", "NOT_DRAFT"));
        when(source.pin(supportedItem, null))
                .thenReturn(snapshot(supportedItem, Map.of("state", "OPEN", "draftStatus", "NOT_DRAFT"), "v1"));
        assertThat(gateDecision().allowed()).isTrue();
        when(source.pin(supportedItem, null))
                .thenReturn(snapshot(supportedItem, Map.of("state", "OPEN", "draftStatus", "DRAFT"), "v1"));
        assertThat(gateDecision().reason()).isEqualTo(FeedbackStopReason.ITEM_STATE_INELIGIBLE);
        // A snapshot without the required dimension stays refused, as before the adapter published it.
        when(source.pin(supportedItem, null))
                .thenReturn(
                        snapshot(supportedItem, Map.of("state", "OPEN", "draft", "false", "merged", "false"), "v1"));
        assertThat(gateDecision().reason()).isEqualTo(FeedbackStopReason.ITEM_STATE_INELIGIBLE);
    }

    @ParameterizedTest
    @CsvSource({
        "ITEM_REMOVED,ITEM_GONE",
        "ITEM_NOT_VISIBLE,ITEM_NOT_VISIBLE",
        "CONSENT_WITHHELD,CONSENT_WITHHELD",
        "SOURCE_NOT_READY,ITEM_NOT_VISIBLE"
    })
    void shouldWithholdUnreadableWorkWithItsOwnReason(ItemCaptureCode code, FeedbackStopReason reason) {
        supportOnWorkFeedback(check());
        changePractice();
        when(source.pin(supportedItem, null)).thenThrow(new ItemCaptureException(code, "Unavailable"));
        assertThat(gateDecision().reason()).isEqualTo(reason);
    }

    @Test
    void shouldNameUnreadableWorkInsteadOfItsUnverifiableSources() {
        supportOnWorkFeedback(checkWithStateFilter("state", "open"));
        doReturn(new ProductItemQuery.FingerprintRead(Map.of(), "ITEM_NOT_VISIBLE"))
                .when(productItems)
                .read(eq(supportedItem), any(), any(), isNull());
        when(source.pin(supportedItem, null))
                .thenThrow(new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "Unavailable"));
        assertThat(gateDecision().reason()).isEqualTo(FeedbackStopReason.ITEM_NOT_VISIBLE);
    }

    @Test
    void shouldAdmitAnyStateWhenTheVersionRequiresNone() {
        supportOnWorkFeedback(check());
        when(source.pin(supportedItem, null)).thenReturn(snapshot(supportedItem, Map.of(), "v1"));
        assertThat(gateDecision().allowed()).isTrue();
    }

    @Test
    void shouldWithholdFeedbackOnMergedOrClosedWorkAndKeepPrivateDestinations() {
        var check = check();
        supportOnWorkFeedback(check);
        var onWork = Objects.requireNonNull(supportedFeedback);
        var page = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        bind(page, check);
        var conversation = piece(FeedbackDestination.CONVERSATION, FeedbackState.READY, null);
        bind(conversation, check);

        workState(Map.of("state", "MERGED", "draftStatus", "NOT_DRAFT"));
        prepare(page);
        prepare(conversation);
        assertThat(deliveryOf(page)).isEqualTo("READY:-");
        assertThat(deliveryOf(conversation)).isEqualTo("READY:-");
        prepare(onWork);
        assertThat(deliveryOf(onWork)).isEqualTo("WITHHELD:ITEM_MERGED");
        assertThat(sendsOf(onWork)).isEmpty();

        var closed = onWork(check());
        workState(Map.of("state", "CLOSED", "draftStatus", "NOT_DRAFT"));
        prepare(closed);
        assertThat(deliveryOf(closed)).isEqualTo("WITHHELD:ITEM_CLOSED");
        assertThat(sendsOf(closed)).isEmpty();
    }

    @Test
    void shouldWithholdTheWorkCopyWhenTheReviewCanReadTheItemButHasNoDeliveryTarget() {
        supportOnWorkFeedback();
        var onWork = Objects.requireNonNull(supportedFeedback);
        summary(onWork, FeedbackCopyState.PLANNED);
        workIs(itemId, null);

        prepare(onWork);

        assertThat(deliveryOf(onWork)).isEqualTo("WITHHELD:ITEM_NOT_VISIBLE");
        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), onWork.getId()))
                .singleElement()
                .satisfies(copy -> {
                    assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WITHHELD);
                    assertThat(copy.getStopReason()).isEqualTo(FeedbackStopReason.ITEM_NOT_VISIBLE);
                    assertThat(copy.getWriteStartedAt()).isNull();
                });
        assertThat(sendsOf(onWork)).isEmpty();
    }

    @Test
    void shouldPostNoFeedbackOnMergedWork() {
        var check = check();
        supportOnWorkFeedback(check);
        var onWork = Objects.requireNonNull(supportedFeedback);

        workState(Map.of("state", "MERGED", "draftStatus", "NOT_DRAFT"));
        prepare(onWork);

        assertThat(deliveryOf(onWork)).isEqualTo("WITHHELD:ITEM_MERGED");
        assertThat(sendsOf(onWork)).isEmpty();
    }

    @Test
    void shouldWithholdFeedbackOnADraftEvenWhenThePracticeAsksForNoStateAndPostFeedbackOnceItIsNoLongerADraft() {
        var check = check();
        supportOnWorkFeedback(check);
        var draft = Objects.requireNonNull(supportedFeedback);
        var page = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        bind(page, check);

        workState(Map.of("state", "OPEN", "draftStatus", "DRAFT"));
        prepare(page);
        assertThat(deliveryOf(page)).isEqualTo("READY:-");
        prepare(draft);
        assertThat(deliveryOf(draft)).isEqualTo("WITHHELD:ITEM_STATE_INELIGIBLE");
        assertThat(sendsOf(draft)).isEmpty();

        // Feedback of a review that ends after the work left draft.
        var ready = onWork(check());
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
                "INSERT INTO item(workspace_id,kind,source_tool,source_id,created_at) VALUES (?,'scm.issue','GITHUB',42,?) RETURNING id",
                Long.class,
                workspace.getId(),
                Timestamp.from(AT))));
        jdbc.update("UPDATE review SET rollout_revision=4 WHERE workspace_id=? AND id=?", workspace.getId(), reviewId);
        jdbc.update("UPDATE account SET feedback_delivery_enabled=false WHERE id=?", developerId);
        var check = check();
        var page = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        bind(page, check);
        var conversation = piece(FeedbackDestination.CONVERSATION, FeedbackState.READY, null);
        bind(conversation, check);
        when(authorization.permitsForNewDelivery(
                        eq(workspace.getId()), any(), eq(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .thenReturn(Set.of(check.getId()));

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
        var check = check();
        supportOnWorkFeedback(check);
        var onWork = Objects.requireNonNull(supportedFeedback);
        var page = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        bind(page, check);
        var conversation = piece(FeedbackDestination.CONVERSATION, FeedbackState.READY, null);
        bind(conversation, check);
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
                .thenAnswer(call -> call.<Collection<ReviewCheck>>getArgument(1).stream()
                        .map(ReviewCheck::getId)
                        .collect(Collectors.toSet()));
    }

    @Test
    void shouldApplyTheSameLivePermissionLossToBothCardBases() {
        supportOnWorkFeedback();
        var kept = checkWithStateFilter("state", "open");
        var revoked = checkWithStateFilter("state", "open");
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
            basis.saveAndFlush(TextSource.builder()
                    .id(FeedbackIds.basis(card.getId(), revoked.getId(), null))
                    .workspaceId(ws)
                    .feedbackId(card.getId())
                    .checkId(revoked.getId())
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
        var closedOnly = onWork(checkWithStateFilter("state", "closed"));
        var incorrect = onWork(checkWithStateFilter("state", "open"));
        jdbc.update(
                "INSERT INTO check_mark(id,workspace_id,check_id,kind,reason,created_at)"
                        + " VALUES(gen_random_uuid(),?,?,'INCORRECT','This check is wrong.',now())",
                workspace.getId(),
                resultsOf(incorrect).getFirst().getId());
        var fenced = onWork(checkWithStateFilter("state", "open"));
        summary(fenced, FeedbackCopyState.WRITE_STARTED);
        var cancelledReview = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO"
                        + " review(id,workspace_id,item_id,item_kind,kind,item_version,origin,status,ordered_at,created_at,"
                        + "completed_at,stop_reason,version_kind,audience) VALUES (?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),'ITEM','v1','REQUEST','CANCELLED',?,?,?,"
                        + "'CANCELLED_BY_ADMIN','ITEM_REVISION','PERSONAL')",
                cancelledReview,
                workspace.getId(),
                itemId,
                itemId,
                workspace.getId(),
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
        var denied = onWork(checkWithStateFilter("state", "open"));
        var elsewhereOwner = persistUser("feedback-elsewhere-owner");
        var elsewhere = createWorkspace(
                "feedback-elsewhere", "Feedback elsewhere", "feedback-elsewhere-org", AccountType.ORG, elsewhereOwner);
        var foreignItem = jdbc.queryForObject(
                "INSERT INTO item(workspace_id,kind,source_tool,source_id,created_at) VALUES (?,'scm.pull_request','GITHUB',43,?) RETURNING id",
                Long.class,
                elsewhere.getId(),
                Timestamp.from(AT));
        var foreignReview = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO"
                        + " review(id,workspace_id,item_id,item_kind,kind,item_version,origin,status,ordered_at,created_at,version_kind,audience)"
                        + " VALUES (?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),'ITEM','v1','REQUEST','RUNNING',?,?,'ITEM_REVISION','PERSONAL')",
                foreignReview,
                elsewhere.getId(),
                foreignItem,
                foreignItem,
                elsewhere.getId(),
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
                .thenAnswer(i -> i.<Collection<ReviewCheck>>getArgument(1).stream()
                        .map(ReviewCheck::getId)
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
        assertThat(checkOf(together, incorrect).reason()).isEqualTo(FeedbackStopReason.CHECK_MARKED_INCORRECT);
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

    private Feedback onWork(ReviewCheck check) {
        var piece = piece(FeedbackDestination.ON_WORK, FeedbackState.READY, null);
        bind(piece, check);
        return piece;
    }

    private static Feedback copyOf(Feedback source, UUID review, long developer, long workspaceId, long item) {
        return Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspaceId)
                .reviewId(review)
                .itemKind(source.getItemKind())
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

    private List<ReviewCheck> resultsOf(Feedback feedback) {
        return checks.findByWorkspaceIdAndIdIn(
                workspace.getId(),
                basis.findByWorkspaceIdAndFeedbackIdOrderByOrdinalAscIdAsc(workspace.getId(), feedback.getId()).stream()
                        .map(TextSource::getCheckId)
                        .toList());
    }

    @Test
    void shouldRefuseFeedbackOfAReviewFromBeforeSendingWasPaused() {
        ReviewSettingsFixtures.row(PostgreSQLTestContainer.ownerJdbc(), workspace.getId());
        FeedbackSettingsFixtures.pauses(workspace.getId(), 5);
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
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE review_settings SET review_scope_people='SELECTED' WHERE workspace_id=?",
                        workspace.getId());
        jdbc.update(
                "UPDATE membership SET review_selected=false WHERE workspace_id=? AND account_id=?",
                workspace.getId(),
                developerId);
        assertThat(gate.evaluate(piece, FeedbackCheckStage.EGRESS).reason())
                .isEqualTo(FeedbackStopReason.OUTSIDE_CURRENT_SCOPE);
    }

    /** Each review setting stops only what it is about. */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "/practice-settings | {\"defaultFeedbackMode\":\"ON_REQUEST\"} | true | FEEDBACK_ON_REQUEST",
                "/practice-settings | {\"workCopyEnabled\":false} | true | WORK_COPY_OFF",
                "/feedback-settings | {\"deliveryStatus\":\"PAUSED\"} | true | WORKSPACE_DELIVERY_PAUSED",
                "/admin/review-settings | {\"reviewScope\":{\"repositories\":\"SELECTED\",\"people\":\"ALL\",\"selectedRepositories\":[],\"accountIds\":[]}}"
                        + " | false | OUTSIDE_CURRENT_SCOPE"
            })
    void shouldStopOnlyWhatTheChangedReviewSettingIsAbout(
            String settings, String change, boolean reviewGoesOn, String sending) {
        supportOnWorkFeedback();
        inARepository();
        followTheWorkspace();
        assertThat(gateDecision().reason()).isNull();

        changeSettings(settings, mapper.readTree(change));

        var scope = coverage.scope(workspaceQueries.findById(workspace.getId()).orElseThrow());
        assertThat(coverage.admitsWork(workspace.getId(), scope, itemId))
                .as("a running review goes on")
                .isEqualTo(reviewGoesOn);
        var refusal = gateDecision().reason();
        assertThat(refusal == null ? "-" : refusal.name())
                .as("waiting feedback")
                .isEqualTo(sending);
    }

    private void inARepository() {
        // An item never changes its parent, so the test sets it past the guard.
        new TransactionTemplate(transactionManager).executeWithoutResult(ignored -> {
            jdbc.execute("SET LOCAL session_replication_role = 'replica'");
            jdbc.update("""
                WITH repository AS (INSERT INTO item(workspace_id,kind,source_tool,source_id,created_at)
                  VALUES (?,'scm.repository','GITHUB',4242,now()) RETURNING id)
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
    void shouldRefuseFeedbackOfARequestFromBeforeTheDeveloperLeftAndCameBack() {
        supportOnWorkFeedback();
        leaveAndComeBack();
        assertThat(gateDecision().reason()).isEqualTo(FeedbackStopReason.OUTSIDE_CURRENT_SCOPE);

        jdbc.update("UPDATE review SET created_at=now() WHERE workspace_id=? AND id=?", workspace.getId(), reviewId);
        assertThat(gateDecision().allowed())
                .as("a request from after the return")
                .isTrue();
    }

    @Test
    void shouldAllowTheFeedbackOfAStartedReviewWhoseDeveloperAnAdminHides() {
        supportOnWorkFeedback();
        jdbc.update(
                "UPDATE membership SET hidden=true WHERE workspace_id=? AND account_id=?",
                workspace.getId(),
                developerId);

        assertThat(gateDecision().allowed()).isTrue();
    }

    /** The leave starts before the request and ends the membership after it. */
    @Test
    void shouldRefuseFeedbackWhenTheDeveloperLeavesInATransactionFromBeforeTheRequest() {
        supportOnWorkFeedback();

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbc.execute("SELECT now()");
            CompletableFuture.runAsync(() -> jdbc.update(
                            "UPDATE review SET created_at=clock_timestamp() WHERE workspace_id=? AND id=?",
                            workspace.getId(),
                            reviewId))
                    .orTimeout(20, TimeUnit.SECONDS)
                    .join();
            leaveAndComeBack();
        });

        assertThat(gateDecision().reason()).isEqualTo(FeedbackStopReason.OUTSIDE_CURRENT_SCOPE);
    }

    private void followTheWorkspace() {
        jdbc.update("UPDATE practice SET feedback_mode=NULL WHERE id=?", supportedPracticeId);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=%1$d",
                "UPDATE account SET status='BLOCKED' WHERE id=%1$d",
                "UPDATE membership SET left_at=now() WHERE account_id=%1$d AND workspace_id=%2$d"
            })
    void shouldGiveTheReasonOfThePausedWorkspaceForEveryDeveloper(String change) {
        jdbc.update(change.formatted(developerId, workspace.getId()));
        assertThat(gate.evaluate(piece, FeedbackCheckStage.EGRESS).reason())
                .isNotEqualTo(FeedbackStopReason.WORKSPACE_DISABLED);

        jdbc.update("UPDATE workspace SET status='SUSPENDED' WHERE id=?", workspace.getId());

        assertThat(gate.evaluate(piece, FeedbackCheckStage.EGRESS).reason())
                .isEqualTo(FeedbackStopReason.WORKSPACE_DISABLED);
    }

    /** Hiding a member writes only the membership, not the workspace or the account as a leave does. */
    @Test
    void shouldAnswerTheStartOfAReviewOnlyAfterTheChangeOfAnAdminWhoHidesTheDeveloperNow() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbc.update(
                    "UPDATE membership SET hidden=true WHERE workspace_id=? AND account_id=?",
                    workspace.getId(),
                    developerId);
            assertThat(CompletableFuture.supplyAsync(this::holdForAReview)
                            .orTimeout(20, TimeUnit.SECONDS)
                            .join())
                    .isEqualTo(new ServingAnswer.Wait(ServingAnswer.WaitReason.BUSY));
        });

        assertThat(holdForAReview()).isEqualTo(new ServingAnswer.Ended(ServingAnswer.EndReason.NOT_REVIEWED));
    }

    private ServingAnswer holdForAReview() {
        var work = new Members.Work(
                workspace.getId(), new Members.People(Set.of(developerId)), ServingUse.REVIEW, Instant.now());
        return Objects.requireNonNull(
                new TransactionTemplate(transactionManager).execute(status -> members.mayServeHeld(work)));
    }

    @Test
    void shouldRecordThatADeveloperLeftAndChoseNoAiAlsoWhenPracticesAreOff() {
        jdbc.update("UPDATE workspace SET practices_enabled=false WHERE id=?", workspace.getId());
        jdbc.update("UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=?", developerId);
        leave();

        var check = gate.evaluate(piece, FeedbackCheckStage.EGRESS);
        assertThat(check.reason()).isEqualTo(FeedbackStopReason.WORKSPACE_DISABLED);
        assertThat(check.facts().inScope()).isFalse();
        assertThat(check.facts().modelAllowed()).isFalse();
    }

    private void leave() {
        jdbc.update(
                "UPDATE membership SET left_at=now() WHERE workspace_id=? AND account_id=?",
                workspace.getId(),
                developerId);
    }

    private void leaveAndComeBack() {
        leave();
        jdbc.update(
                "UPDATE membership SET left_at=NULL WHERE workspace_id=? AND account_id=?",
                workspace.getId(),
                developerId);
    }

    @Test
    void shouldSendAfterAResumeOnlyFeedbackOfReviewsFromAfterThePause() {
        Set<UUID> permitted = new HashSet<>();
        SilentModeRows.turnOff(jdbc);
        jdbc.update("UPDATE account SET feedback_delivery_enabled=true WHERE id=?", developerId);
        when(source.supports(supportedItem)).thenReturn(true);
        when(source.pin(supportedItem, null)).thenReturn(snapshot(supportedItem, "open", "v1"));
        when(authorization.permitsForNewDelivery(
                        eq(workspace.getId()), any(), eq(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .thenAnswer(call -> {
                    Collection<ReviewCheck> asked = call.getArgument(1);
                    return asked.stream()
                            .map(ReviewCheck::getId)
                            .filter(permitted::contains)
                            .collect(Collectors.toSet());
                });
        Feedback beforePause = readyOnWorkAdmittedAt(4, permitted);

        setDeliveryStatus("PAUSED");
        assertThat(FeedbackSettingsFixtures.pauseCount(workspace.getId())).isEqualTo(5);
        Feedback duringPause = readyOnWorkAdmittedAt(5, permitted);
        Feedback notAskedDuringPause = readyOnWorkAdmittedAt(4, permitted);
        Feedback endedAfterResume = readyOnWorkAdmittedAt(5, permitted);

        prepare(beforePause);
        prepare(duringPause);
        assertThat(deliveryOf(beforePause)).isEqualTo("WITHHELD:WORKSPACE_DELIVERY_PAUSED");
        assertThat(deliveryOf(duringPause)).isEqualTo("WITHHELD:WORKSPACE_DELIVERY_PAUSED");

        setDeliveryStatus("ACTIVE");
        assertThat(FeedbackSettingsFixtures.pauseCount(workspace.getId())).isEqualTo(5);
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
                "INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,status,ordered_at,created_at,"
                        + "rollout_revision,version_kind,audience) VALUES (?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),'ITEM','v1','REQUEST','RUNNING',?,?,?,"
                        + "'ITEM_REVISION','PERSONAL')",
                reviewId,
                workspace.getId(),
                itemId,
                itemId,
                workspace.getId(),
                Timestamp.from(AT),
                Timestamp.from(AT),
                rolloutRevision);
        ReviewCheck check = checkWithStateFilter("state", "open");
        permitted.add(check.getId());
        Feedback onWork = piece(FeedbackDestination.ON_WORK, FeedbackState.READY, null);
        bind(onWork, check);
        return onWork;
    }

    /** The gate refuses a migrated check for its version, whether or not it still names a practice version. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRefuseAMigratedResultWhetherOrNotItsTextWasCleared(boolean pinned) {
        ReviewCheck check = check();
        supportOnWorkFeedback(check);
        workState(Map.of("state", "OPEN", "draftStatus", "NOT_DRAFT"));
        Feedback captured = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        bind(captured, check);
        prepare(captured);
        assertThat(deliveryOf(captured)).isEqualTo("READY:-");

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role=replica");
            jdbc.update(
                    "UPDATE review_check SET evidence_version=0, practice_version_id=CASE WHEN ? THEN practice_version_id END WHERE id=?",
                    pinned,
                    check.getId());
        });
        Feedback migrated = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        bind(migrated, check);
        prepare(migrated);
        assertThat(deliveryOf(migrated)).isEqualTo("WITHHELD:REVIEWED_VERSION_CHANGED");
    }

    private void prepare(Feedback row) {
        EarlierFeedback.prepared(
                context,
                feedback.findById(row.getId()).orElseThrow(),
                Instant.now().plus(Duration.ofHours(2)));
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

    private void setDeliveryStatus(String status) {
        changeSettings("/feedback-settings", Map.of("deliveryStatus", status));
    }

    private void changeSettings(String settings, Object change) {
        String token = "mock-jwt-sub-" + developerId;
        String etag = Objects.requireNonNull(webTestClient
                .get()
                .uri("/workspaces/{slug}" + settings, workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .returnResult(Void.class)
                .getResponseHeaders()
                .getETag());
        webTestClient
                .patch()
                .uri("/workspaces/{slug}" + settings, workspace.getWorkspaceSlug())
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
