package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.evidence.ReadVersions;
import de.tum.cit.aet.hephaestus.context.evidence.WorkDeclarations;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.learning.practice.settings.PracticeSettingsFixtures;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.MentoringSwitchFixtures;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackCheck;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingUse;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.runs.PracticeReviewCoverageService;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewSettingsFixtures;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SilentModeRows;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.sql.Timestamp;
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
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

class FeedbackGateIntegrationTest extends AbstractFeedbackIntegrationTest {
    @Autowired
    FeedbackGate gate;

    @Autowired
    Members members;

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

    @Autowired
    List<Integration<?, ?, ?, ?>> integrations;

    @MockitoBean
    WorkDeclarations declarations;

    @Nullable
    Proposal supportedFeedback;

    ItemRef supportedItem;
    long supportedPracticeId;

    Proposal piece;

    @BeforeEach
    void admitPolicyRevision() {
        // A workspace that stored no default has no copy on the work, so the checks of a work copy store one.
        fixtureRows.update("""
            UPDATE workspace SET practices_enabled=true WHERE id=?
            """, workspace.getId());
        PracticeSettingsFixtures.automaticWithWorkCopy(workspace.getId());
        ReviewSettingsFixtures.row(PostgreSQLTestContainer.ownerJdbc(), workspace.getId());
        MentoringSwitchFixtures.sharedTimesOff(workspace.getId(), 4);
        fixtureRows.update(
                "UPDATE review SET rollout_revision=4 WHERE workspace_id=? AND id=?", workspace.getId(), reviewId);
        piece = proposal(FeedbackDestination.PRACTICE_PAGE);
        supportedItem = OrganizationJobs.workspace(workspace.getId())
                .call(() -> productItems.find(workspace.getId(), itemId))
                .orElseThrow();
        var selected = declaration(supportedItem.kind());
        when(declarations.commentsOn(supportedItem.kind())).thenReturn(true);
        when(declarations.selected(eq(workspace.getId()), any())).thenReturn(Map.of(itemId, selected));
    }

    private WorkDeclarations.Declaration declaration(ItemKind kind) {
        var parts = integrations.stream()
                .flatMap(tool -> tool.read().parts().kinds().entrySet().stream())
                .filter(entry -> entry.getKey().equals(kind.value()))
                .findFirst()
                .orElseThrow()
                .getValue();
        return new WorkDeclarations.Declaration(
                "github",
                kind,
                parts,
                Set.of(CopyCapability.PRACTICE_PAGE, CopyCapability.CONVERSATION),
                Set.of(),
                Set.of());
    }

    private void supportOnWorkFeedback() {
        supportOnWorkFeedback(checkWithStateFilter("state", "open"));
    }

    private void supportOnWorkFeedback(ReviewCheck check) {
        SilentModeRows.turnOff(fixtureSql);
        supportedFeedback = onWork(check);
        supportedPracticeId = check.getPracticeId();
        fixtureRows.update("UPDATE account SET feedback_delivery_enabled=true WHERE id=?", developerId);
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
        fixtureRows.update(
                "UPDATE practice SET feedback_mode='AUTOMATIC',work_copy_enabled=false WHERE id=?",
                supportedPracticeId);

        assertThat(gateDecision().reason()).isEqualTo(FeedbackStopReason.WORK_COPY_OFF);
    }

    @Test
    void shouldNotLetAnOverrideTurnOnACopyOnTheWorkThatTheWorkspaceTurnedOff() {
        supportOnWorkFeedback();
        PracticeSettingsFixtures.workCopyOff(workspace.getId());
        fixtureRows.update(
                "UPDATE practice SET feedback_mode='AUTOMATIC',work_copy_enabled=true WHERE id=?", supportedPracticeId);

        assertThat(gateDecision().reason()).isEqualTo(FeedbackStopReason.WORK_COPY_OFF);
    }

    @Test
    void shouldKeepThePracticePageOpenWhenTheCopyOnTheWorkIsOff() {
        supportOnWorkFeedback();
        PracticeSettingsFixtures.workCopyOff(workspace.getId());
        var page = proposal(FeedbackDestination.PRACTICE_PAGE, checkWithStateFilter("state", "open"));

        assertThat(evaluate(page).reason()).isNotEqualTo(FeedbackStopReason.WORK_COPY_OFF);
    }

    @Test
    void shouldRefuseWaitingFeedbackOfAStoppedPracticeAndKeepItUnsentAfterTheResume() {
        var stored = checkWithStateFilter("state", "open");
        supportOnWorkFeedback(stored);
        var page = proposal(FeedbackDestination.PRACTICE_PAGE, stored);
        assertThat(gateDecision().allowed()).isTrue();
        assertThat(reasonOf(page)).isNull();

        fixtureRows.update("UPDATE practice SET state='STOPPED',stopped_at=now() WHERE id=?", supportedPracticeId);

        assertThat(gateDecision().reason()).isEqualTo(FeedbackStopReason.PRACTICE_STOPPED);
        assertThat(reasonOf(page)).isEqualTo(FeedbackStopReason.PRACTICE_STOPPED);

        fixtureRows.update("UPDATE practice SET state='ACTIVE' WHERE id=?", supportedPracticeId);

        assertThat(gateDecision().reason()).isEqualTo(FeedbackStopReason.PRACTICE_STOPPED);
        assertThat(reasonOf(page)).isEqualTo(FeedbackStopReason.PRACTICE_STOPPED);
    }

    /** A review that was asked for after the stop belongs to the resumed practice, so its feedback is sent. */
    @Test
    void shouldSendTheFeedbackOfAReviewThatWasAskedForAfterTheResume() {
        supportOnWorkFeedback();
        fixtureRows.update(
                "UPDATE practice SET stopped_at=? WHERE id=?",
                Timestamp.from(AT.minusSeconds(60)),
                supportedPracticeId);

        assertThat(gateDecision().allowed()).isTrue();
    }

    private record Proposal(ReviewSnapshot review, FeedbackDestination destination, List<ReviewCheck> support) {}

    private Proposal proposal(FeedbackDestination destination, ReviewCheck... support) {
        return proposalAtRevision(destination, 4L, support);
    }

    private Proposal proposalAtRevision(FeedbackDestination destination, long rolloutRevision, ReviewCheck... support) {
        var item = new ItemRef(workspace.getId(), itemId, new ItemKind(itemKind), null);
        var snapshot = new ReviewSnapshot(
                reviewId,
                workspace.getId(),
                item,
                ReviewKind.ITEM,
                null,
                ReviewOrigin.REQUEST,
                rolloutRevision,
                List.of());
        return new Proposal(snapshot, destination, List.of(support));
    }

    private FeedbackCheck evaluate(Proposal proposal) {
        return OrganizationJobs.workspace(workspace.getId())
                .call(() -> gate.evaluateComposition(
                        proposal.review(), developerId, proposal.support(), proposal.destination()));
    }

    private @Nullable FeedbackStopReason reasonOf(Proposal proposal) {
        return evaluate(proposal).reason();
    }

    @AfterEach
    void restoreInstanceDeliveryBrake() {
        SilentModeRows.turnOn(fixtureSql);
    }

    private FeedbackCheck gateDecision() {
        return evaluate(Objects.requireNonNull(supportedFeedback));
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

    @Test
    void shouldReadTheReviewWithTheWorkspaceInTheQuery() {
        var piece = onWork(checkWithStateFilter("state", "open"));
        doReturn(Currentness.UNVERIFIABLE).when(productItems).compareRevision(eq(supportedItem), any());
        var byIdOnly = Pattern.compile("from review \\w+ where \\w+\\.id in");
        var inWorkspace = Pattern.compile("from review \\w+ where \\w+\\.workspace_id=\\? and \\w+\\.id in");

        var measured = statements.measure(() -> evaluate(piece));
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
    void shouldNameTheChangesThatStoppedDelivery(
            boolean practice, boolean work, boolean replaced, FeedbackStopReason expected) {
        var stored = checkWithStateFilter("state", "open");
        supportOnWorkFeedback(stored);
        assertThat(gateDecision().allowed()).isTrue();
        if (practice) changePractice();
        if (work) changeWork();
        if (replaced) replace(stored);

        assertThat(gateDecision().reason()).isEqualTo(expected);
    }

    /** Stores the same answer again on the same work, one second later, so {@code check} no longer holds. */
    private void replace(ReviewCheck check) {
        assertThat(fixtureRows.update("""
                INSERT INTO review_check SELECT (jsonb_populate_record(NULL::review_check, to_jsonb(r) || jsonb_build_object(
                  'id', gen_random_uuid(), 'recorded_at', r.recorded_at + interval '1 second'))).*
                FROM review_check r WHERE r.workspace_id=? AND r.id=?
                """, workspace.getId(), check.getId())).isOne();
    }

    private void changeWork() {
        doReturn(Currentness.STALE).when(productItems).compareRevision(eq(supportedItem), any());
    }

    private void changeWorkSince(ReviewCheck check) {
        doReturn(ReadVersions.State.CHANGED).when(versions).compare(any(), eq(check.getId()), anyLong(), any());
    }

    private void changePractice() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            Long next = fixtureRows.queryForObject("""
                SELECT nextval(pg_get_serial_sequence('practice_version','id'))
                """, Long.class);
            fixtureRows.update("""
                INSERT INTO practice_version(id,workspace_id,practice_id,number,definition)
                SELECT ?,workspace_id,practice_id,number+1,
                    jsonb_set(definition,'{criteria}','"A changed standard."'::jsonb)
                FROM practice_version
                WHERE id=(SELECT current_version_id FROM practice WHERE id=?)
                """, next, supportedPracticeId);
            fixtureRows.update("UPDATE practice SET current_version_id=? WHERE id=?", next, supportedPracticeId);
        });
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldCombineChangesAcrossSupportingChecksInEitherOrder(boolean workFirst) {
        var first = check();
        var second = check();
        supportOnWorkFeedback(workFirst ? second : first);
        supportedFeedback =
                proposal(FeedbackDestination.ON_WORK, workFirst ? second : first, workFirst ? first : second);
        changePractice();
        changeWorkSince(workFirst ? first : second);

        assertThat(gateDecision().reason()).isEqualTo(FeedbackStopReason.WORK_AND_PRACTICE_CHANGED);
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
        doReturn(ReadVersions.State.UNAVAILABLE)
                .when(versions)
                .compare(any(), eq(unavailable.getId()), anyLong(), any());
        when(authorization.permitsForNewDelivery(
                        eq(workspace.getId()), any(), eq(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .thenAnswer(invocation -> invocation.<Collection<ReviewCheck>>getArgument(1).stream()
                        .map(ReviewCheck::getId)
                        .collect(Collectors.toSet()));

        assertThat(evaluate(first).allowed()).isTrue();
        assertThat(reasonOf(second)).isEqualTo(FeedbackStopReason.UNCORROBORATED);
    }

    @Test
    void withdrawsACommentWhenItsReceiptHasBeenErased() {
        var stored = checkWithStateFilter("state", "open");
        supportOnWorkFeedback(stored);
        doReturn(ReadVersions.State.WITHDRAWN).when(versions).compare(any(), eq(stored.getId()), anyLong(), any());
        assertThat(gateDecision().reason()).isEqualTo(FeedbackStopReason.EVIDENCE_NOT_PERMITTED);
    }

    @Test
    void shouldWithholdUnavailableCurrentProofWithoutClaimingTheWorkChanged() {
        var stored = checkWithStateFilter("state", "open");
        supportOnWorkFeedback(stored);
        doReturn(Currentness.UNVERIFIABLE).when(productItems).compareRevision(eq(supportedItem), any());
        var check = gateDecision();
        assertThat(check.allowed()).isFalse();
        assertThat(check.reason()).isEqualTo(FeedbackStopReason.UNCORROBORATED);
        assertThat(check.facts().currentVersion()).isFalse();
    }

    /** A private piece too: a tool that refuses the server for now says nothing about the evidence. */
    @Test
    void shouldNameWorkThatItsToolRefusesNowInsteadOfMissingEvidence() {
        var stored = checkWithStateFilter("state", "open");
        supportOnWorkFeedback(stored);
        piece = proposal(FeedbackDestination.PRACTICE_PAGE, stored);
        doReturn(Currentness.UNVERIFIABLE).when(productItems).compareRevision(eq(supportedItem), any());
        assertThat(evaluate(piece).reason()).isEqualTo(FeedbackStopReason.UNCORROBORATED);

        when(source.refusedForNow(supportedItem)).thenReturn(true);

        assertThat(evaluate(piece).reason()).isEqualTo(FeedbackStopReason.ITEM_NOT_VISIBLE);
    }

    @Test
    void shouldRefuseChangedWorkAndClosedWorkAgainstThePersistedStateFilter() {
        supportOnWorkFeedback();
        when(source.pin(supportedItem, null)).thenReturn(snapshot(supportedItem, "open", "v2"));
        changeWork();
        assertThat(gateDecision().reason()).isEqualTo(FeedbackStopReason.WORK_CHANGED);
        doReturn(Currentness.CURRENT).when(productItems).compareRevision(eq(supportedItem), any());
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
        doReturn(Currentness.UNVERIFIABLE).when(productItems).compareRevision(eq(supportedItem), any());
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
        var page = proposal(FeedbackDestination.PRACTICE_PAGE, check);
        var conversation = proposal(FeedbackDestination.CONVERSATION, check);

        workState(Map.of("state", "MERGED", "draftStatus", "NOT_DRAFT"));
        assertThat(evaluate(page).allowed()).isTrue();
        assertThat(evaluate(conversation).allowed()).isTrue();
        assertThat(reasonOf(onWork)).isEqualTo(FeedbackStopReason.ITEM_MERGED);

        var closed = onWork(check());
        workState(Map.of("state", "CLOSED", "draftStatus", "NOT_DRAFT"));
        assertThat(reasonOf(closed)).isEqualTo(FeedbackStopReason.ITEM_CLOSED);
    }

    @Test
    void shouldWithholdFeedbackOnADraftEvenWhenThePracticeAsksForNoStateAndPostFeedbackOnceItIsNoLongerADraft() {
        var check = check();
        supportOnWorkFeedback(check);
        var draft = Objects.requireNonNull(supportedFeedback);
        var page = proposal(FeedbackDestination.PRACTICE_PAGE, check);

        workState(Map.of("state", "OPEN", "draftStatus", "DRAFT"));
        assertThat(evaluate(page).allowed()).isTrue();
        assertThat(reasonOf(draft)).isEqualTo(FeedbackStopReason.ITEM_STATE_INELIGIBLE);

        // Feedback of a review that ends after the work left draft.
        var ready = onWork(check());
        workState(Map.of("state", "OPEN", "draftStatus", "NOT_DRAFT"));
        assertThat(evaluate(ready).allowed()).isTrue();
    }

    @Test
    void shouldAdmitThePrivateFeedbackOfAnIssueReviewWhenCommentsOnTheWorkAreOff() {
        // An item's kind is immutable, so the issue is its own item with its own review.
        itemKind = "github.issue";
        var selectedKind = new ItemKind(ItemKind.GITHUB_ISSUE);
        createReviewOn(WorkFixtures.supply(
                        workspace.getId(),
                        WorkFixtures.active(workspace.getId(), selectedKind),
                        selectedKind,
                        "42",
                        null)
                .itemId());
        fixtureRows.update(
                "UPDATE review SET rollout_revision=4 WHERE workspace_id=? AND id=?", workspace.getId(), reviewId);
        var issue = declaration(selectedKind);
        when(declarations.selected(eq(workspace.getId()), any())).thenReturn(Map.of(itemId, issue));
        fixtureRows.update("UPDATE account SET feedback_delivery_enabled=false WHERE id=?", developerId);
        var check = check();
        var page = proposal(FeedbackDestination.PRACTICE_PAGE, check);
        var conversation = proposal(FeedbackDestination.CONVERSATION, check);
        when(authorization.permitsForNewDelivery(
                        eq(workspace.getId()), any(), eq(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .thenReturn(Set.of(check.getId()));

        assertThat(evaluate(page).allowed()).isTrue();
        assertThat(evaluate(page).facts().deliveryEnabled()).isTrue();
        assertThat(evaluate(conversation).allowed()).isTrue();
        assertThat(evaluate(conversation).facts().deliveryEnabled()).isTrue();
    }

    @Test
    void shouldBlockCommentsOnThePullRequestAndKeepItsPrivateFeedbackWhenCommentsOnTheWorkAreOff() {
        var check = check();
        supportOnWorkFeedback(check);
        var onWork = Objects.requireNonNull(supportedFeedback);
        var page = proposal(FeedbackDestination.PRACTICE_PAGE, check);
        var conversation = proposal(FeedbackDestination.CONVERSATION, check);
        fixtureRows.update("UPDATE account SET feedback_delivery_enabled=false WHERE id=?", developerId);

        assertThat(reasonOf(onWork)).isEqualTo(FeedbackStopReason.DELIVERY_OFF);
        assertThat(evaluate(onWork).facts().deliveryEnabled()).isFalse();
        assertThat(evaluate(page).allowed()).isTrue();
        assertThat(evaluate(conversation).allowed()).isTrue();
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
    void shouldRequireLivePermissionForEverySupportingCheck() {
        supportOnWorkFeedback();
        var kept = checkWithStateFilter("state", "open");
        var revoked = checkWithStateFilter("state", "open");
        long ws = workspace.getId();
        var page = proposal(FeedbackDestination.PRACTICE_PAGE, kept, revoked);
        when(authorization.permitsForNewDelivery(eq(ws), any(), eq(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .thenReturn(Set.of(kept.getId(), revoked.getId()));
        assertThat(evaluate(page).allowed()).isTrue();
        when(authorization.permitsForNewDelivery(eq(ws), any(), eq(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .thenReturn(Set.of(kept.getId()));
        assertThat(reasonOf(page)).isEqualTo(FeedbackStopReason.EVIDENCE_NOT_PERMITTED);
    }

    private Proposal onWork(ReviewCheck check) {
        return proposal(FeedbackDestination.ON_WORK, check);
    }

    @Test
    void shouldRefuseFeedbackOnTheWorkOfAReviewFromBeforeSharedConversationsWentOff() {
        supportOnWorkFeedback();
        assertThat(gateDecision().allowed()).isTrue();
        MentoringSwitchFixtures.sharedTimesOff(workspace.getId(), 5);
        var check = gateDecision();
        assertThat(check.reason()).isEqualTo(FeedbackStopReason.WORKSPACE_DELIVERY_PAUSED);
        assertThat(check.facts().admittedRolloutRevision()).isEqualTo(4);
        assertThat(check.facts().evaluatedRolloutRevision()).isEqualTo(5);
    }

    @Test
    void shouldRefuseOptedOutDeveloperWhenTheNativeAccountChoiceChanges() {
        fixtureRows.update("UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=?", developerId);
        assertThat(evaluate(piece).reason()).isEqualTo(FeedbackStopReason.NO_AI);
    }

    @Test
    void shouldRefuseUnselectedDeveloperWhenNativeMembershipLeavesSelectedScope() {
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE review_settings SET review_scope_people='SELECTED' WHERE workspace_id=?",
                        workspace.getId());
        fixtureRows.update(
                "UPDATE membership SET review_selected=false WHERE workspace_id=? AND account_id=?",
                workspace.getId(),
                developerId);
        assertThat(evaluate(piece).reason()).isEqualTo(FeedbackStopReason.OUTSIDE_CURRENT_SCOPE);
    }

    /** Each review setting stops only what it is about. */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "/practice-settings | {\"defaultFeedbackMode\":\"ON_REQUEST\"} | true | FEEDBACK_ON_REQUEST",
                "/practice-settings | {\"workCopyEnabled\":false} | true | WORK_COPY_OFF",
                "/mentoring-settings | {\"sharedConversations\":false} | true | WORKSPACE_DELIVERY_PAUSED",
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

        var scope = OrganizationJobs.workspace(workspace.getId())
                .call(() -> coverage.scope(
                        workspaceQueries.findById(workspace.getId()).orElseThrow()));
        assertThat(OrganizationJobs.workspace(workspace.getId())
                        .call(() -> coverage.admitsWork(workspace.getId(), scope, itemId)))
                .as("a running review goes on")
                .isEqualTo(reviewGoesOn);
        var refusal = gateDecision().reason();
        assertThat(refusal == null ? "-" : refusal.name())
                .as("waiting feedback")
                .isEqualTo(sending);
    }

    private void inARepository() {
        var kind = new ItemKind(ItemKind.GITHUB_REPOSITORY);
        long connection = WorkFixtures.active(workspace.getId(), kind);
        var repository = WorkFixtures.supply(workspace.getId(), connection, kind, "4242", null);
        fixtureRows.update("""
                UPDATE item_connection SET parent_item_id=?
                WHERE workspace_id=? AND connection_id=? AND item_id=?
                """, repository.itemId(), workspace.getId(), connection, itemId);
        // The work now names its repository, so the stubs of the work without one no longer match.
        when(source.supports(any())).thenReturn(true);
        when(source.pin(any(), any())).thenReturn(snapshot(supportedItem, "open", "v1"));
        doReturn(Currentness.CURRENT).when(productItems).compareRevision(any(), any());
    }

    @Test
    void shouldRefuseFeedbackOfARequestFromBeforeTheDeveloperLeftAndCameBack() {
        supportOnWorkFeedback();
        leaveAndComeBack();
        assertThat(gateDecision().reason()).isEqualTo(FeedbackStopReason.OUTSIDE_CURRENT_SCOPE);

        fixtureRows.update(
                "UPDATE review SET created_at=now() WHERE workspace_id=? AND id=?", workspace.getId(), reviewId);
        assertThat(gateDecision().allowed())
                .as("a request from after the return")
                .isTrue();
    }

    @Test
    void shouldAllowTheFeedbackOfAStartedReviewWhoseDeveloperAnAdminHides() {
        supportOnWorkFeedback();
        fixtureRows.update(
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
            fixtureRows.execute("SELECT now()");
            CompletableFuture.runAsync(() -> fixtureRows.update(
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
        fixtureRows.update("UPDATE practice SET feedback_mode=NULL WHERE id=?", supportedPracticeId);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=%1$d",
                "UPDATE account SET status='BLOCKED' WHERE id=%1$d",
                "UPDATE membership SET left_at=now() WHERE account_id=%1$d AND workspace_id=%2$d"
            })
    void shouldGiveTheReasonOfThePausedWorkspaceForEveryDeveloper(String change) {
        fixtureRows.update(change.formatted(developerId, workspace.getId()));
        assertThat(evaluate(piece).reason()).isNotEqualTo(FeedbackStopReason.WORKSPACE_DISABLED);

        fixtureRows.update("UPDATE workspace SET status='SUSPENDED' WHERE id=?", workspace.getId());

        assertThat(evaluate(piece).reason()).isEqualTo(FeedbackStopReason.WORKSPACE_DISABLED);
    }

    /** Hiding a member writes only the membership, not the workspace or the account as a leave does. */
    @Test
    void shouldAnswerTheStartOfAReviewOnlyAfterTheChangeOfAnAdminWhoHidesTheDeveloperNow() {
        var organization = OrganizationContext.current().orElseThrow();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            fixtureRows.update(
                    "UPDATE membership SET hidden=true WHERE workspace_id=? AND account_id=?",
                    workspace.getId(),
                    developerId);
            assertThat(CompletableFuture.supplyAsync(() -> organization.bind().call(this::holdForAReview))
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
        fixtureRows.update("UPDATE workspace SET practices_enabled=false WHERE id=?", workspace.getId());
        fixtureRows.update("UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=?", developerId);
        leave();

        var check = evaluate(piece);
        assertThat(check.reason()).isEqualTo(FeedbackStopReason.WORKSPACE_DISABLED);
        assertThat(check.facts().inScope()).isFalse();
        assertThat(check.facts().modelAllowed()).isFalse();
    }

    private void leave() {
        fixtureRows.update(
                "UPDATE membership SET left_at=now() WHERE workspace_id=? AND account_id=?",
                workspace.getId(),
                developerId);
    }

    private void leaveAndComeBack() {
        leave();
        fixtureRows.update(
                "UPDATE membership SET left_at=NULL WHERE workspace_id=? AND account_id=?",
                workspace.getId(),
                developerId);
    }

    @Test
    void shouldBlockReviewsAdmittedBeforeSharedConversationsWentOff() {
        Set<UUID> permitted = new HashSet<>();
        SilentModeRows.turnOff(fixtureSql);
        fixtureRows.update("UPDATE account SET feedback_delivery_enabled=true WHERE id=?", developerId);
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
        var before = readyOnWorkAdmittedAt(4, permitted);

        setShared(false);
        assertThat(MentoringSwitchFixtures.sharedTimesOff(workspace.getId())).isEqualTo(5);
        var whileOff = readyOnWorkAdmittedAt(5, permitted);
        var notAskedWhileOff = readyOnWorkAdmittedAt(4, permitted);
        var endedAfterwards = readyOnWorkAdmittedAt(5, permitted);

        assertThat(reasonOf(before)).isEqualTo(FeedbackStopReason.WORKSPACE_DELIVERY_PAUSED);
        assertThat(reasonOf(whileOff)).isEqualTo(FeedbackStopReason.WORKSPACE_DELIVERY_PAUSED);

        setShared(true);
        assertThat(MentoringSwitchFixtures.sharedTimesOff(workspace.getId())).isEqualTo(5);
        var afterwards = readyOnWorkAdmittedAt(5, permitted);

        assertThat(reasonOf(before)).isEqualTo(FeedbackStopReason.WORKSPACE_DELIVERY_PAUSED);
        assertThat(reasonOf(notAskedWhileOff)).isEqualTo(FeedbackStopReason.WORKSPACE_DELIVERY_PAUSED);
        assertThat(evaluate(endedAfterwards).allowed()).isTrue();
        assertThat(evaluate(afterwards).allowed()).isTrue();
    }

    /** A ready on-work piece of its own review, admitted under the given rollout revision. */
    private Proposal readyOnWorkAdmittedAt(long rolloutRevision, Set<UUID> permitted) {
        reviewId = UUID.randomUUID();
        fixtureRows.update(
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
        return proposalAtRevision(FeedbackDestination.ON_WORK, rolloutRevision, check);
    }

    private void setShared(boolean enabled) {
        changeSettings("/mentoring-settings", Map.of("sharedConversations", enabled));
    }

    private void changeSettings(String settings, Object change) {
        String token = "mock-jwt-sub-" + developerId;
        String etag = webTestClient
                .get()
                .uri("/workspaces/{slug}" + settings, workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .returnResult(Void.class)
                .getResponseHeaders()
                .getETag();
        webTestClient
                .patch()
                .uri("/workspaces/{slug}" + settings, workspace.getWorkspaceSlug())
                .headers(headers -> {
                    headers.setBearerAuth(token);
                    if (etag != null) headers.setIfMatch(etag);
                })
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(change)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }
}
