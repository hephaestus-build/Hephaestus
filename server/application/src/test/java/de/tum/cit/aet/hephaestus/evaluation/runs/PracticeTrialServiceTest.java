package de.tum.cit.aet.hephaestus.evaluation.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.signin.spi.WorkspaceAdminAssurance;
import de.tum.cit.aet.hephaestus.context.entities.events.ItemCaptureProblemAdvice;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.OpenWork;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceSuppression;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.StartTrialRequestDTO;
import de.tum.cit.aet.hephaestus.learning.contract.Practices;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeState;
import de.tum.cit.aet.hephaestus.learning.version.PracticeContractFixtures;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.web.LabelDTO;
import de.tum.cit.aet.hephaestus.platform.web.MentoringCopy;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.runs.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.SavedCases;
import de.tum.cit.aet.hephaestus.reviews.runs.TrialReviews;
import de.tum.cit.aet.hephaestus.reviews.runs.TrialReviews.Trial;
import de.tum.cit.aet.hephaestus.reviews.runs.TrialReviews.TrialItem;
import de.tum.cit.aet.hephaestus.reviews.runs.TrialReviews.TrialPractice;
import de.tum.cit.aet.hephaestus.reviews.runs.report.TrialReport;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewService;
import de.tum.cit.aet.hephaestus.testconfig.ToolManifests;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.json.JsonMapper;

/** Trial access and version checks at the time of the request and each read (ADR 0118). */
@Tag("unit")
class PracticeTrialServiceTest {
    private static final long WORKSPACE = 1;
    private static final long ITEM = 42;
    private static final UUID TRIAL = UUID.randomUUID();
    private static final long REQUESTER = 3;
    private static final ItemRef WORK = new ItemRef(WORKSPACE, ITEM, new ItemKind("github.pull_request"), 23L);
    private static final ItemCaptureProblemAdvice ADVICE = new ItemCaptureProblemAdvice(new SimpleMeterRegistry());

    private final ProductItemQuery items = mock(ProductItemQuery.class);
    private final ReviewService reviews = mock(ReviewService.class);
    private final Practices practices = mock(Practices.class);
    private final TrialReviews trials = mock(TrialReviews.class);
    private final Removals removals = mock(Removals.class);
    private final SourceSuppressions sources = mock(SourceSuppressions.class);
    private final OpenWork work = mock(OpenWork.class);
    private final PracticeTrialService service = new PracticeTrialService(
            items,
            practices,
            reviews,
            trials,
            mock(WorkspaceAdminAssurance.class),
            new ItemDescriptorRegistry(List.of(new PullRequestItemDescriptor()), ToolManifests.all()),
            removals,
            sources,
            JsonMapper.builder().build(),
            mock(SavedCases.class),
            work,
            TransactionOperations.withoutTransaction());

    @BeforeEach
    void setUp() {
        when(practices.bySlug(WORKSPACE, "cup-return", null)).thenReturn(Set.of(7L));
        when(items.require(WORKSPACE, ITEM)).thenReturn(WORK);
        when(work.opens(eq(WORKSPACE), any(), eq(ITEM))).thenReturn(true);
        var token = Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject(Long.toString(REQUESTER))
                .jti(UUID.randomUUID().toString())
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(token));
    }

    @AfterEach
    void clearPrincipal() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldNotStartATrialOfWorkThatTheAdminCannotOpen() {
        when(work.opens(eq(WORKSPACE), any(), eq(ITEM))).thenReturn(false);
        assertThatThrownBy(() -> service.start(WORKSPACE, request(), REQUESTER, UUID.randomUUID()))
                .isInstanceOf(EntityNotFoundException.class);
        verify(reviews, never()).request(any());
    }

    @Test
    void shouldHideTheTrialFromAnotherAdminWithoutAccessToTheRepository() {
        when(trials.find(WORKSPACE, TRIAL, REQUESTER)).thenReturn(Optional.of(individualWorkTrial()));
        givenPracticeVersion();
        var stale = service.get(WORKSPACE, TRIAL, REQUESTER);
        clearInvocations(trials);
        when(trials.find(WORKSPACE, TRIAL, REQUESTER + 1)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(WORKSPACE, TRIAL, REQUESTER + 1))
                .isInstanceOf(EntityNotFoundException.class);
        assertThatThrownBy(() -> service.forClient(WORKSPACE, stale, REQUESTER + 1))
                .isInstanceOf(EntityNotFoundException.class);
        verify(trials, never()).practices(WORKSPACE, TRIAL);
        verify(trials, never()).items(WORKSPACE, TRIAL);
    }

    @Test
    void shouldShowTheTrialToAnotherAdminWhoMayReadTheRepository() {
        when(trials.find(WORKSPACE, TRIAL, REQUESTER + 1)).thenReturn(Optional.of(individualWorkTrial()));
        givenPracticeVersion();

        assertThat(service.get(WORKSPACE, TRIAL, REQUESTER + 1).id()).isEqualTo(TRIAL);
    }

    @Test
    void shouldShowARemovedOutcomeWhenErasureClearsTheReportAndMembership() {
        var trial = individualWorkTrial();
        when(trials.find(WORKSPACE, TRIAL, REQUESTER)).thenReturn(Optional.of(trial));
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
    }

    @Test
    void shouldCheckTheOriginalDocumentAgainBeforeReleasingTrialDetails() {
        when(trials.find(WORKSPACE, TRIAL, REQUESTER)).thenReturn(Optional.of(individualWorkTrial()));
        givenPracticeVersion();
        when(trials.items(WORKSPACE, TRIAL)).thenReturn(List.of(new TrialItem(ReviewItemState.TRIED, null, null)));
        var document = new ItemRef(WORKSPACE, ITEM, DocumentEvents.DOCUMENT, 21L);
        when(items.find(WORKSPACE, ITEM)).thenReturn(Optional.of(document));
        when(sources.cause(document)).thenReturn(SourceSuppression.NONE);
        var loaded = service.get(WORKSPACE, TRIAL, REQUESTER);
        when(sources.cause(document)).thenReturn(SourceSuppression.NONE, SourceSuppression.ATTRIBUTION_UNKNOWN);
        assertThat(service.forClient(WORKSPACE, loaded, REQUESTER).mayReadDetail())
                .isTrue();
        assertThat(service.forClient(WORKSPACE, loaded, REQUESTER).mayReadDetail())
                .isFalse();
    }

    @Test
    void shouldRecheckTheErasureAndAudienceWhenBuildingTheClientResponse() {
        var trial = individualWorkTrial();
        when(trials.find(WORKSPACE, TRIAL, REQUESTER)).thenReturn(Optional.of(trial));
        givenPracticeVersion();
        long person = REQUESTER + 1;
        long colleague = person + 1;
        when(trials.items(WORKSPACE, TRIAL)).thenReturn(List.of(new TrialItem(ReviewItemState.TRIED, null, null)));
        when(trials.people(WORKSPACE, TRIAL)).thenReturn(List.of(colleague, person));
        when(items.find(WORKSPACE, ITEM)).thenReturn(Optional.of(WORK));
        when(sources.cause(WORK)).thenReturn(SourceSuppression.NONE);
        var loaded = service.get(WORKSPACE, TRIAL, REQUESTER);
        assertThat(service.forClient(WORKSPACE, loaded, REQUESTER).mayReadDetail())
                .isTrue();

        // An erasure of the person began after the load, and has not cleared the report yet.
        when(removals.removedAccounts(Set.of(person, colleague))).thenReturn(Set.of(person));
        var restricted = service.forClient(WORKSPACE, loaded, REQUESTER);
        assertThat(restricted.mayReadDetail()).isFalse();
        assertThat(restricted.trial().outcomeRemoved()).isTrue();
        assertThat(loaded.itemVersion()).isEqualTo("revision");
        assertThat(restricted.trial().itemVersion()).isNull();
        assertThat(service.get(WORKSPACE, TRIAL, REQUESTER).itemVersion()).isNull();

        // An erasure of a person whom only the source of the work names.
        when(removals.removedAccounts(Set.of(person, colleague))).thenReturn(Set.of());
        when(sources.cause(WORK)).thenReturn(SourceSuppression.PERSON_RESTRICTED);
        assertThat(service.forClient(WORKSPACE, loaded, REQUESTER).mayReadDetail())
                .isFalse();

        // An erasure of a person whom only the report still names.
        when(sources.cause(WORK)).thenReturn(SourceSuppression.NONE);
        when(removals.held(Removals.Held.TRIAL, Set.of(TRIAL))).thenReturn(Set.of(TRIAL));
        assertThat(service.forClient(WORKSPACE, loaded, REQUESTER).mayReadDetail())
                .isFalse();
    }

    @Test
    void shouldReturnTheClearedReportWhenErasureFinishedAfterTheFirstRead() {
        givenPracticeVersion();
        var trial = individualWorkTrial();
        var before = new Trial(
                TRIAL,
                trial.origin(),
                REQUESTER,
                trial.audience(),
                ITEM,
                trial.itemVersion(),
                trial.versionKind(),
                trial.status(),
                null,
                trial.createdAt(),
                trial.completedAt(),
                JsonMapper.builder().build().valueToTree(TrialReport.empty()),
                null);
        when(trials.find(WORKSPACE, TRIAL, REQUESTER)).thenReturn(Optional.of(before));
        var loaded = service.get(WORKSPACE, TRIAL, REQUESTER);
        assertThat(loaded.outcomeRemoved()).isFalse();
        when(trials.find(WORKSPACE, TRIAL, REQUESTER)).thenReturn(Optional.of(trial));
        when(items.find(WORKSPACE, ITEM)).thenReturn(Optional.of(WORK));
        when(sources.cause(WORK)).thenReturn(SourceSuppression.NONE);
        var fresh = service.forClient(WORKSPACE, loaded, REQUESTER);
        assertThat(fresh.mayReadDetail()).isTrue();
        assertThat(fresh.trial().outcomeRemoved()).isTrue();
    }

    private static Trial individualWorkTrial() {
        return new Trial(
                TRIAL,
                ReviewOrigin.TRIAL,
                REQUESTER,
                ReviewAudience.OPERATIONAL,
                ITEM,
                "revision",
                ReviewVersionKind.ITEM_REVISION,
                ReviewStatus.COMPLETE,
                null,
                Instant.EPOCH,
                Instant.EPOCH,
                null,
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

    @Test
    void shouldPassOnTheCaptureFailureOfWorkThatCannotBeRead() {
        var removed = new ItemCaptureException(ItemCaptureCode.ITEM_REMOVED, "The pull request was deleted");
        when(reviews.request(any())).thenThrow(removed);

        assertThatThrownBy(() -> service.start(WORKSPACE, request(), 3, UUID.randomUUID()))
                .isSameAs(removed);
        assertWorkUnreadable(removed, "work-unreadable.item-removed");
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
        return new StartTrialRequestDTO("cup-return", Long.toString(ITEM), null, null);
    }
}
