package de.tum.cit.aet.hephaestus.operations.productfeedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.ai.usage.productfeedback.drafting.ProductFeedbackDraftCalls;
import de.tum.cit.aet.hephaestus.ai.usage.productfeedback.drafting.ProductFeedbackDraftCalls.Admission;
import de.tum.cit.aet.hephaestus.ai.usage.productfeedback.drafting.ProductFeedbackDrafts;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionState;
import de.tum.cit.aet.hephaestus.context.commands.action.Wanted;
import de.tum.cit.aet.hephaestus.context.commands.spi.ProductFeedbackIssues;
import de.tum.cit.aet.hephaestus.notifications.delivery.reports.ProductFeedbackNotificationQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ProductFeedbackPortTest extends BaseUnitTest {
    private static final Instant NOW = Instant.parse("2026-01-12T10:00:00Z");
    private final ProductFeedbackRepository reports = mock(ProductFeedbackRepository.class);
    private final ProductFeedbackFilingRepository filings = mock(ProductFeedbackFilingRepository.class);
    private final DestinationSettings destinations = mock(DestinationSettings.class);
    private final DraftingService drafting = new DraftingService(
            filings, reports, destinations, Clock.fixed(NOW, ZoneOffset.UTC), mock(ProductFeedbackMeters.class));

    @Test
    void shouldResolveOnlyTheReportNamedByTheCallback() {
        var id = UUID.randomUUID();
        when(reports.organization(id)).thenReturn(Optional.of(17L));
        assertThat(drafting.organization(id)).contains(17L);
        assertThat(drafting.organization(UUID.randomUUID())).isEmpty();
    }

    @Test
    void shouldRefuseModelAccessWhenTheReporterDidNotSeeTheDisclosure() {
        var report = new ProductFeedback(42L, null, ProductFeedback.Kind.BUG, "Report", null, "1.0.0");
        var id = report.getId();
        var filing = new ProductFeedbackFiling(id, FilingState.DRAFT_QUEUED, false, NOW);
        filing.setAttempt(2);
        filing.setPromptInput("Report");
        filing.setFileDisclosed(false);
        var destination = new ProductFeedbackDestination();
        destination.setLlmModelId(7L);
        when(destinations.current()).thenReturn(destination);
        when(destinations.locked()).thenReturn(destination);
        when(reports.findById(id)).thenReturn(Optional.of(report));
        when(filings.findById(id)).thenReturn(Optional.of(filing));
        when(filings.lock(id)).thenReturn(Optional.of(filing));

        ProductFeedbackDraftCalls calls = drafting;
        assertThat(calls.waiting(id, 2)).isEmpty();
        assertThat(calls.admitCall(id, 2, 7L)).isEqualTo(Admission.INELIGIBLE);
        assertThat(filing.getDraftAdmittedAt()).isNull();
    }

    @Test
    void shouldIgnoreAnOlderAnswerWhenTheFilingHasAnotherAttempt() {
        var id = UUID.randomUUID();
        var filing = new ProductFeedbackFiling(id, FilingState.DRAFTING, false, NOW);
        filing.setAttempt(2);
        when(filings.lock(id)).thenReturn(Optional.of(filing));
        ProductFeedbackDrafts drafts = drafting;

        drafts.ended(ProductFeedbackDrafts.Subject.fromKey("draft:" + id + ":1"), "old", "answered");
        assertThat(filing.getState()).isEqualTo(FilingState.DRAFTING);
        assertThat(filing.getAnswer()).isNull();
        drafts.ended(new ProductFeedbackDrafts.Subject(id, 2), "current", "answered");
        assertThat(filing.getAnswer()).isEqualTo("current");
        assertThat(filing.getState()).isEqualTo(FilingState.ANSWERED);
    }

    @Test
    void shouldRecheckErasureAndManualCleanupWhenAnEmailIsRetried() {
        var id = UUID.randomUUID();
        var actions = new InMemoryIssueActions();
        var issues = new ReportIssues(
                actions, actions, destinations, JsonMapper.builder().build());
        var marker = UUID.randomUUID();
        var place = IssuePlace.in(new ProductFeedbackIssues.Repository(1L, "R_1", "example/repo", 2L, true), NOW);
        var numbered = actions.add(
                marker,
                IssueActionKeys.key(marker),
                Wanted.GONE,
                ActionState.DONE,
                issues.stored(place.at(new ProductFeedbackIssues.Issue(3, "I_3", ""))),
                NOW);
        var unknown =
                actions.add(id, IssueActionKeys.key(id), Wanted.GONE, ActionState.CANCELLED, issues.stored(place), NOW);
        var ids = List.of(unknown.id(), numbered.id());
        when(reports.existsById(id)).thenReturn(true, false);
        ProductFeedbackNotificationQuery notifications =
                new ProductFeedbackNotificationQueryService(reports, actions, issues);

        assertThat(notifications.exists(id)).isTrue();
        assertThat(notifications.waitingCleanupIssues(ids))
                .containsExactly(
                        "https://github.com/example/repo/issues/3",
                        "example/repo: the issue whose body contains hephaestus-product-feedback:" + id);

        ids.forEach(actions::finishStep);
        assertThat(notifications.exists(id)).isFalse();
        assertThat(notifications.waitingCleanupIssues(ids)).isEmpty();
    }
}
