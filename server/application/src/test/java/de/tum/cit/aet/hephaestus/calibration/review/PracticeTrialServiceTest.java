package de.tum.cit.aet.hephaestus.calibration.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.WorkspaceAdminAssurance;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.calibration.review.dto.StartTrialRequestDTO;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.platform.web.LabelDTO;
import de.tum.cit.aet.hephaestus.platform.web.MentoringCopy;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeState;
import de.tum.cit.aet.hephaestus.practices.version.PracticeContractFixtures;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRefusal;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.review.SavedCases;
import de.tum.cit.aet.hephaestus.reviews.review.TrialReviews;
import de.tum.cit.aet.hephaestus.reviews.review.TrialReviews.Trial;
import de.tum.cit.aet.hephaestus.reviews.review.TrialReviews.TrialItem;
import de.tum.cit.aet.hephaestus.reviews.review.TrialReviews.TrialPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamAiReviewCheck;
import de.tum.cit.aet.hephaestus.work.itemevent.ItemCaptureProblemAdvice;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.work.spi.TeamItems;
import de.tum.cit.aet.hephaestus.workspaces.spi.ContentAudienceGuard;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamAiPermission;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;

/** Trial access and version checks at the time of the request and each read (ADR 0118). */
@Tag("unit")
class PracticeTrialServiceTest {
    private static final long WORKSPACE = 1;
    private static final long ITEM = 42;
    private static final UUID TRIAL = UUID.randomUUID();
    private static final long REQUESTER = 3;
    private static final ItemCaptureProblemAdvice ADVICE = new ItemCaptureProblemAdvice(new SimpleMeterRegistry());

    private final ProductItemQuery items = mock(ProductItemQuery.class);
    private final ReviewService reviews = mock(ReviewService.class);
    private final TrialTargets targets = mock(TrialTargets.class);
    private final Practices practices = mock(Practices.class);
    private final TrialReviews trials = mock(TrialReviews.class);
    private final Removals removals = mock(Removals.class);
    private final SourceSuppressions sources = mock(SourceSuppressions.class);
    private final PracticeTrialService service = serviceWith(targets);

    private PracticeTrialService serviceWith(TrialTargets trialTargets) {
        return new PracticeTrialService(
                items,
                practices,
                reviews,
                trials,
                mock(WorkspaceAdminAssurance.class),
                trialTargets,
                removals,
                sources,
                JsonMapper.builder().build(),
                mock(SavedCases.class));
    }

    @BeforeEach
    void setUp() {
        when(practices.bySlug(WORKSPACE, "cup-return", null)).thenReturn(Set.of(7L));
        when(items.require(WORKSPACE, ITEM))
                .thenReturn(new ItemRef(WORKSPACE, ITEM, new ItemKind("team.board"), 9L, null, null));
        when(trials.mayRead(eq(WORKSPACE), any(), eq(REQUESTER))).thenReturn(true);
    }

    @Test
    void shouldHideTheTrialFromAnotherAdminWithoutAccessToTheRepository() {
        when(trials.find(WORKSPACE, TRIAL)).thenReturn(Optional.of(individualWorkTrial()));

        assertThatThrownBy(() -> service.get(WORKSPACE, TRIAL, REQUESTER + 1))
                .isInstanceOf(EntityNotFoundException.class);
        assertThat(service.mayReadDetail(WORKSPACE, TRIAL, REQUESTER + 1)).isFalse();
        verify(trials, never()).practices(WORKSPACE, TRIAL);
        verify(trials, never()).items(WORKSPACE, TRIAL);
    }

    @Test
    void shouldShowTheTrialToAnotherAdminWhoMayReadTheRepository() {
        when(trials.find(WORKSPACE, TRIAL)).thenReturn(Optional.of(individualWorkTrial()));
        givenPracticeVersion();
        when(trials.mayRead(eq(WORKSPACE), any(), eq(REQUESTER + 1))).thenReturn(true);

        assertThat(service.get(WORKSPACE, TRIAL, REQUESTER + 1).id()).isEqualTo(TRIAL);
    }

    @Test
    void shouldShowARemovedOutcomeWhenErasureClearsTheReportAndMembership() {
        var trial = individualWorkTrial();
        when(trials.find(WORKSPACE, TRIAL)).thenReturn(Optional.of(trial));
        givenPracticeVersion();
        when(trials.items(WORKSPACE, TRIAL)).thenReturn(List.of());

        var loaded = service.get(WORKSPACE, TRIAL, REQUESTER);

        assertThat(loaded.outcomeRemoved()).isTrue();
        assertThat(loaded.outcome()).isNull();
        assertThat(loaded.withheldReason()).isNull();
        assertThat(loaded.practiceVersionNumber()).as("the proposed version").isEqualTo(2);
        assertThat(loaded.practiceState()).isEqualTo(PracticeState.DRAFT);
        assertThat(loaded.currentVersion()).isFalse();
        var order = inOrder(trials, practices);
        order.verify(trials).practices(WORKSPACE, TRIAL);
        order.verify(practices).versions(WORKSPACE, Set.of(11L));
        order.verify(trials).items(WORKSPACE, TRIAL);
        verify(targets, never()).readEndedVersion(WORKSPACE, trial);
    }

    @Test
    void shouldRecheckTheErasureAndAudienceWhenBuildingTheClientResponse() {
        var trial = individualWorkTrial();
        when(trials.find(WORKSPACE, TRIAL)).thenReturn(Optional.of(trial));
        givenPracticeVersion();
        long person = REQUESTER + 1;
        long colleague = person + 1;
        when(trials.items(WORKSPACE, TRIAL))
                .thenReturn(Stream.of(colleague, person)
                        .map(developer -> new TrialItem(
                                ReviewItemState.TRIED,
                                null,
                                JsonNodeFactory.instance.objectNode().put("developerId", developer)))
                        .toList());
        when(items.findAlsoRemoved(WORKSPACE, ITEM))
                .thenReturn(
                        Optional.of(new ItemRef(WORKSPACE, ITEM, new ItemKind("scm.pull_request"), 9L, null, null)));
        var loaded = service.get(WORKSPACE, TRIAL, REQUESTER);
        assertThat(service.forClient(WORKSPACE, loaded, REQUESTER).mayReadDetail())
                .isTrue();

        // An erasure of the person began after the load, and has not cleared the report yet.
        when(removals.removedAccounts(Set.of(person, colleague))).thenReturn(Set.of(person));
        var restricted = service.forClient(WORKSPACE, loaded, REQUESTER);
        assertThat(restricted.mayReadDetail()).isFalse();
        assertThat(restricted.trial().outcomeRemoved()).isTrue();

        // An erasure of a person whom only the source of the work names.
        when(removals.removedAccounts(Set.of(person, colleague))).thenReturn(Set.of());
        when(sources.isSuppressed(WORKSPACE, "scm.pull_request", 9L)).thenReturn(true);
        assertThat(service.forClient(WORKSPACE, loaded, REQUESTER).mayReadDetail())
                .isFalse();

        // An erasure of a person whom only the report still names.
        when(sources.isSuppressed(WORKSPACE, "scm.pull_request", 9L)).thenReturn(false);
        when(removals.held(Removals.Held.TRIAL, Set.of(TRIAL))).thenReturn(Set.of(TRIAL));
        assertThat(service.forClient(WORKSPACE, loaded, REQUESTER).mayReadDetail())
                .isFalse();

        // The review disappears after the access check and before the audience read.
        when(trials.find(WORKSPACE, TRIAL)).thenReturn(Optional.of(trial)).thenReturn(Optional.empty());
        var gone = service.forClient(WORKSPACE, loaded, REQUESTER);
        assertThat(gone.mayReadDetail()).isFalse();
        assertThat(gone.trial().outcomeRemoved()).isFalse();
        assertThat(gone.trial().withheldReason()).isEqualTo(ReviewStopReason.RESULT_WITHHELD.name());
    }

    @Test
    void shouldSkipTheStoredReportWhenTheSubmittedVersionWasWithdrawn() {
        var team = UUID.randomUUID();
        var version = new SubmittedVersions.Ref(9L, UUID.randomUUID());
        var audience = mock(ContentAudienceGuard.class);
        var submitted = mock(SubmittedVersions.class);
        var teamAi = mock(TeamAiReviewCheck.class);
        var reader = serviceWith(new TrialTargets(
                mock(ItemDescriptorRegistry.class),
                mock(TeamItems.class),
                audience,
                submitted,
                teamAi,
                mock(TeamAiPermission.class)));
        when(audience.mayReadTeam(WORKSPACE, team, REQUESTER)).thenReturn(true);
        when(teamAi.permits(WORKSPACE, TRIAL)).thenReturn(true);
        when(submitted.itemsOf(WORKSPACE, List.of(version.versionId())))
                .thenReturn(Map.of(version.versionId(), version.teamItemId()));
        when(submitted.states(WORKSPACE, List.of(version))).thenReturn(Map.of(version, SubmittedVersions.State.ENDED));
        // The report remains until cleanup. Decoding it would fail.
        var trial = new Trial(
                TRIAL,
                ReviewOrigin.TRIAL,
                REQUESTER,
                ReviewAudience.TEAM,
                team,
                ITEM,
                version.versionId().toString(),
                ReviewVersionKind.SUBMITTED_VERSION,
                ReviewStatus.COMPLETE,
                null,
                Instant.EPOCH,
                Instant.EPOCH,
                JsonNodeFactory.instance.stringNode("invalid report"));
        when(trials.find(WORKSPACE, TRIAL)).thenReturn(Optional.of(trial));
        givenPracticeVersion();
        when(trials.items(WORKSPACE, TRIAL)).thenReturn(List.of(new TrialItem(ReviewItemState.TRIED, null, null)));

        var loaded = reader.get(WORKSPACE, TRIAL, REQUESTER);

        assertThat(loaded.outcomeRemoved()).isTrue();
        assertThat(loaded.outcome()).isNull();
        verify(submitted).states(WORKSPACE, List.of(version));
    }

    private static Trial individualWorkTrial() {
        return new Trial(
                TRIAL,
                ReviewOrigin.TRIAL,
                REQUESTER,
                ReviewAudience.OPERATIONAL,
                null,
                ITEM,
                "revision",
                ReviewVersionKind.ITEM_REVISION,
                ReviewStatus.COMPLETE,
                null,
                Instant.EPOCH,
                Instant.EPOCH,
                null);
    }

    private void givenPracticeVersion() {
        var tried = PracticeContractFixtures.version(11L, 2, "Cup return", null);
        var current = PracticeContractFixtures.version(10L, 1, "Cups", null);
        when(trials.practices(WORKSPACE, TRIAL))
                .thenReturn(List.of(new TrialPractice(7L, 11L, null), new TrialPractice(8L, 12L, null)));
        when(practices.versions(WORKSPACE, Set.of(11L))).thenReturn(Map.of(11L, tried));
        when(practices.practices(WORKSPACE, Set.of(tried.practiceId())))
                .thenReturn(Map.of(tried.practiceId(), PracticeContractFixtures.practice(current, false, null)));
    }

    private void targetTeamVersion() {
        when(targets.target(eq(WORKSPACE), eq(3L), any(), isNull(), any())).thenAnswer(call -> {
            ReviewRequest.ReviewRequestBuilder trial = call.getArgument(4);
            trial.audience(ReviewAudience.TEAM).audienceTeamId(UUID.randomUUID());
            return true;
        });
    }

    /** The team item source refuses every pin with ITEM_REMOVED, so a version that ended in between reads as ended. */
    @Test
    void shouldAnswerASubmittedVersionThatEndedBeforeItsPinAsAnEndedVersion() {
        targetTeamVersion();
        var ended = new ItemCaptureException(ItemCaptureCode.ITEM_REMOVED, "The version is no longer available");
        when(reviews.request(any())).thenThrow(ended);

        assertThatThrownBy(() -> service.start(WORKSPACE, request(), 3, UUID.randomUUID()))
                .isInstanceOfSatisfying(ReviewRequestRejected.class, rejected -> {
                    assertThat(rejected.reason()).isEqualTo(ReviewRequestRejected.Reason.ITEM_INELIGIBLE);
                    assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(rejected.getBody().getDetail())
                            .isEqualTo("This version was withdrawn or has expired, so it cannot be reviewed.");
                    assertThat(rejected.getBody().getType()).isEqualTo(ProblemType.REVIEW_REFUSED.uri());
                    assertThat(rejected.getBody().getProperties())
                            .containsEntry("label", ReviewRefusal.VERSION_ENDED.label());
                })
                .hasCause(ended);
    }

    @Test
    void shouldPassOnTheCaptureFailureOfWorkThatPinsNoSubmittedVersion() {
        when(targets.target(eq(WORKSPACE), eq(3L), any(), isNull(), any())).thenReturn(false);
        var removed = new ItemCaptureException(ItemCaptureCode.ITEM_REMOVED, "The pull request was deleted");
        when(reviews.request(any())).thenThrow(removed);

        assertThatThrownBy(() -> service.start(WORKSPACE, request(), 3, UUID.randomUUID()))
                .isSameAs(removed);
        assertWorkUnreadable(removed, "work-unreadable.item-removed");
    }

    @Test
    void shouldPassOnAnyOtherCaptureFailureOfASubmittedVersion() {
        targetTeamVersion();
        var unavailable = new ItemCaptureException(ItemCaptureCode.VERSION_UNAVAILABLE, "The pin failed");
        when(reviews.request(any())).thenThrow(unavailable);

        assertThatThrownBy(() -> service.start(WORKSPACE, request(), 3, UUID.randomUUID()))
                .isSameAs(unavailable);
        assertWorkUnreadable(unavailable, "work-unreadable.version-unavailable");
    }

    /** The client reads a capture failure that the service passes on as work that Hephaestus cannot read. */
    private static void assertWorkUnreadable(ItemCaptureException capture, String code) {
        var answer = ADVICE.handle(capture);
        var body = Objects.requireNonNull(answer.getBody());
        assertThat(answer.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(body.getType()).isEqualTo(ProblemType.WORK_UNREADABLE.uri());
        assertThat(body.getProperties()).containsEntry("label", new LabelDTO(code, null, MentoringCopy.text(code)));
    }

    private static StartTrialRequestDTO request() {
        return new StartTrialRequestDTO("cup-return", Long.toString(ITEM), null, null, null);
    }
}
