package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.evidence.WorkDeclarations;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.MentoringSwitchFixtures;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingUse;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.review.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.runs.PracticeReviewCoverageService;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewSettingsFixtures;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.RestoreRows;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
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

/** What stops a comment on the work for its author, read from the rows of a real workspace. */
class FeedbackGateIntegrationTest extends AbstractFeedbackIntegrationTest {
    private static final Map<String, String> OPEN = Map.of("state", "OPEN", "draftStatus", "NOT_DRAFT");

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

    @Autowired
    List<Integration<?, ?, ?, ?>> integrations;

    @MockitoBean
    WorkDeclarations declarations;

    ItemRef supportedItem;

    /** Everything lets the comment through. Each test takes one thing away. */
    @BeforeEach
    void letTheCommentThrough() {
        fixtureRows.update("UPDATE workspace SET practices_enabled=true WHERE id=?", workspace.getId());
        fixtureRows.update("UPDATE account SET feedback_delivery_enabled=true WHERE id=?", developerId);
        ReviewSettingsFixtures.row(PostgreSQLTestContainer.ownerJdbc(), workspace.getId());
        MentoringSwitchFixtures.sharedTimesOff(workspace.getId(), 4);
        fixtureRows.update(
                "UPDATE review SET rollout_revision=4 WHERE workspace_id=? AND id=?", workspace.getId(), reviewId);
        RestoreRows.turnOff(fixtureSql);
        supportedItem = OrganizationJobs.workspace(workspace.getId())
                .call(() -> productItems.find(workspace.getId(), itemId))
                .orElseThrow();
        var selected = declaration(supportedItem.kind());
        when(declarations.commentsOn(supportedItem.kind())).thenReturn(true);
        when(declarations.selected(eq(workspace.getId()), any())).thenReturn(Map.of(itemId, selected));
        when(source.supports(supportedItem)).thenReturn(true);
        workState(OPEN);
        version(Currentness.CURRENT);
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

    private static ItemSnapshot snapshot(ItemRef item, Map<String, String> state) {
        return ItemFixtures.snapshot(item, state)
                .version(new ItemVersion("v1", null))
                .integration(new WorkspaceConnectionRef(IntegrationKind.GITHUB, 1, null, 1L))
                .label(ItemFixtures.label()
                        .itemId(item.itemId())
                        .title("Change")
                        .noun("pull request")
                        .integration(IntegrationKind.GITHUB)
                        .build())
                .build();
    }

    private void workState(Map<String, String> state) {
        when(source.pin(supportedItem, null)).thenReturn(snapshot(supportedItem, state));
    }

    private void version(Currentness currentness) {
        doReturn(currentness).when(productItems).compareRevision(eq(supportedItem), any());
    }

    private @Nullable FeedbackStopReason refusal() {
        return refusal(reviewId);
    }

    private @Nullable FeedbackStopReason refusal(UUID review) {
        return OrganizationJobs.workspace(workspace.getId())
                .call(() ->
                        gate.refusal(new FeedbackGate.Question(workspace.getId(), review, itemId, "v1", developerId)));
    }

    @Test
    void shouldLetTheCommentThroughAndReadTheReviewWithTheWorkspaceInTheQuery() {
        var byIdOnly = Pattern.compile("from review \\w+ where \\w+\\.id in");
        var inWorkspace = Pattern.compile("from review \\w+ where \\w+\\.workspace_id=\\? and \\w+\\.id in");

        var measured = statements.measure(() -> Optional.ofNullable(refusal()));

        assertThat(measured.value()).isEmpty();
        assertThat(measured.sql()).noneMatch(sql -> byIdOnly.matcher(sql).find());
        assertThat(measured.sql()).anyMatch(sql -> inWorkspace.matcher(sql).find());
    }

    @Test
    void shouldNameWorkThatItsToolRefusesNowInsteadOfAMissingVersion() {
        version(Currentness.UNVERIFIABLE);
        assertThat(refusal()).isEqualTo(FeedbackStopReason.UNCORROBORATED);

        when(source.refusedForNow(supportedItem)).thenReturn(true);

        assertThat(refusal()).isEqualTo(FeedbackStopReason.ITEM_NOT_VISIBLE);
    }

    @Test
    void shouldRefuseWorkThatChangedSinceTheReview() {
        version(Currentness.STALE);

        assertThat(refusal()).isEqualTo(FeedbackStopReason.WORK_CHANGED);
    }

    @ParameterizedTest
    @CsvSource({
        "ITEM_REMOVED,ITEM_GONE",
        "ITEM_NOT_VISIBLE,ITEM_NOT_VISIBLE",
        "CONSENT_WITHHELD,CONSENT_WITHHELD",
        "SOURCE_NOT_READY,ITEM_NOT_VISIBLE"
    })
    void shouldNameUnreadableWorkInsteadOfItsUnverifiableVersion(ItemCaptureCode code, FeedbackStopReason reason) {
        version(Currentness.UNVERIFIABLE);
        when(source.pin(supportedItem, null)).thenThrow(new ItemCaptureException(code, "Unavailable"));

        assertThat(refusal()).isEqualTo(reason);
    }

    @ParameterizedTest
    @CsvSource({
        "MERGED,NOT_DRAFT,ITEM_MERGED",
        "CLOSED,NOT_DRAFT,ITEM_CLOSED",
        "OPEN,DRAFT,ITEM_STATE_INELIGIBLE",
        "OPEN,NOT_DRAFT,"
    })
    void shouldCommentOnlyOnOpenWorkThatIsNoDraft(String state, String draft, @Nullable FeedbackStopReason reason) {
        workState(Map.of("state", state, "draftStatus", draft));

        assertThat(refusal()).isEqualTo(reason);
    }

    @Test
    void shouldStayQuietAboutEarlierWork() {
        fixtureRows.update(
                "UPDATE review SET origin='BACKFILL' WHERE workspace_id=? AND id=?", workspace.getId(), reviewId);

        assertThat(refusal()).isEqualTo(FeedbackStopReason.BACKFILL_QUIET);
    }

    @Test
    void shouldRefuseAnAuthorWhoWantsNoCommentsOnTheirWork() {
        fixtureRows.update("UPDATE account SET feedback_delivery_enabled=false WHERE id=?", developerId);

        assertThat(refusal()).isEqualTo(FeedbackStopReason.DELIVERY_OFF);
    }

    @Test
    void shouldRefuseAnAuthorWhoChoseNoAi() {
        fixtureRows.update("UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=?", developerId);

        assertThat(refusal()).isEqualTo(FeedbackStopReason.NO_AI);
    }

    @Test
    void shouldRefuseAnAuthorOutsideTheSelectedPeople() {
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE review_settings SET review_scope_people='SELECTED' WHERE workspace_id=?",
                        workspace.getId());
        fixtureRows.update(
                "UPDATE membership SET review_selected=false WHERE workspace_id=? AND account_id=?",
                workspace.getId(),
                developerId);

        assertThat(refusal()).isEqualTo(FeedbackStopReason.OUTSIDE_CURRENT_SCOPE);
    }

    /** Each setting stops only what it is about. */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "/mentoring-settings | {\"sharedConversations\":false} | true | WORKSPACE_DELIVERY_PAUSED",
                "/admin/review-settings | {\"reviewScope\":{\"repositories\":\"SELECTED\",\"people\":\"ALL\",\"selectedRepositories\":[],\"accountIds\":[]}}"
                        + " | false | OUTSIDE_CURRENT_SCOPE"
            })
    void shouldStopOnlyWhatTheChangedSettingIsAbout(
            String settings, String change, boolean reviewGoesOn, FeedbackStopReason sending) {
        inARepository();
        assertThat(refusal()).isNull();

        changeSettings(settings, mapper.readTree(change));

        var scope = OrganizationJobs.workspace(workspace.getId())
                .call(() -> coverage.scope(
                        workspaceQueries.findById(workspace.getId()).orElseThrow()));
        assertThat(OrganizationJobs.workspace(workspace.getId())
                        .call(() -> coverage.admitsWork(workspace.getId(), scope, itemId)))
                .as("a running review goes on")
                .isEqualTo(reviewGoesOn);
        assertThat(refusal()).as("waiting feedback").isEqualTo(sending);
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
        when(source.pin(any(), any())).thenReturn(snapshot(supportedItem, OPEN));
        doReturn(Currentness.CURRENT).when(productItems).compareRevision(any(), any());
    }

    @Test
    void shouldRefuseFeedbackOfARequestFromBeforeTheDeveloperLeftAndCameBack() {
        leaveAndComeBack();
        assertThat(refusal()).isEqualTo(FeedbackStopReason.OUTSIDE_CURRENT_SCOPE);

        fixtureRows.update(
                "UPDATE review SET created_at=now() WHERE workspace_id=? AND id=?", workspace.getId(), reviewId);
        assertThat(refusal()).as("a request from after the return").isNull();
    }

    @Test
    void shouldAllowTheFeedbackOfAStartedReviewWhoseDeveloperAnAdminHides() {
        fixtureRows.update(
                "UPDATE membership SET hidden=true WHERE workspace_id=? AND account_id=?",
                workspace.getId(),
                developerId);

        assertThat(refusal()).isNull();
    }

    /** The leave starts before the request and ends the membership after it. */
    @Test
    void shouldRefuseFeedbackWhenTheDeveloperLeavesInATransactionFromBeforeTheRequest() {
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

        assertThat(refusal()).isEqualTo(FeedbackStopReason.OUTSIDE_CURRENT_SCOPE);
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
        assertThat(refusal()).isNotNull().isNotEqualTo(FeedbackStopReason.WORKSPACE_DISABLED);

        fixtureRows.update("UPDATE workspace SET status='SUSPENDED' WHERE id=?", workspace.getId());

        assertThat(refusal()).isEqualTo(FeedbackStopReason.WORKSPACE_DISABLED);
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

    /** Turning shared conversations on again releases no comment of a review from before. */
    @Test
    void shouldBlockReviewsAdmittedBeforeSharedConversationsWentOff() {
        var before = reviewAdmittedAt(4);

        setShared(false);
        assertThat(MentoringSwitchFixtures.sharedTimesOff(workspace.getId())).isEqualTo(5);
        var whileOff = reviewAdmittedAt(5);
        assertThat(refusal(before)).isEqualTo(FeedbackStopReason.WORKSPACE_DELIVERY_PAUSED);
        assertThat(refusal(whileOff)).isEqualTo(FeedbackStopReason.WORKSPACE_DELIVERY_PAUSED);

        setShared(true);
        assertThat(MentoringSwitchFixtures.sharedTimesOff(workspace.getId())).isEqualTo(5);
        assertThat(refusal(before)).isEqualTo(FeedbackStopReason.WORKSPACE_DELIVERY_PAUSED);
        assertThat(refusal(whileOff)).isNull();
        assertThat(refusal(reviewAdmittedAt(5))).isNull();
    }

    private UUID reviewAdmittedAt(long rolloutRevision) {
        createReviewOn(itemId);
        fixtureRows.update(
                "UPDATE review SET rollout_revision=? WHERE workspace_id=? AND id=?",
                rolloutRevision,
                workspace.getId(),
                reviewId);
        return reviewId;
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
