package de.tum.cit.aet.hephaestus.operations.productfeedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.aimodels.agent.productfeedback.drafting.ProductFeedbackDrafts;
import de.tum.cit.aet.hephaestus.aimodels.agent.proxy.drafting.ProductFeedbackDraftCalls;
import de.tum.cit.aet.hephaestus.aimodels.agent.proxy.drafting.ProductFeedbackDraftCalls.Admission;
import de.tum.cit.aet.hephaestus.delivery.notification.reports.ProductFeedbackNotificationQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ProductFeedbackPortTest extends BaseUnitTest {
    private static final Instant NOW = Instant.parse("2026-01-12T10:00:00Z");
    private final ProductFeedbackRepository reports = mock(ProductFeedbackRepository.class);
    private final ProductFeedbackFilingRepository filings = mock(ProductFeedbackFilingRepository.class);
    private final DestinationSettings destinations = mock(DestinationSettings.class);
    private final DraftingService drafting = new DraftingService(
            filings, reports, destinations, Clock.fixed(NOW, ZoneOffset.UTC), mock(ProductFeedbackMeters.class));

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
        var cleanup = new ProductFeedbackCleanup("example/repo", 1, 2, UUID.randomUUID(), 3L, false, NOW, NOW);
        var ids = List.of(cleanup.getId());
        var cleanups = mock(ProductFeedbackCleanupRepository.class);
        when(reports.existsById(id)).thenReturn(true, false);
        when(cleanups.findAllByIdInAndManualSinceNotNullOrderByRepositoryAscIssueNumberAsc(ids))
                .thenReturn(List.of(cleanup))
                .thenReturn(List.of());
        ProductFeedbackNotificationQuery notifications = new ProductFeedbackNotificationQueryService(reports, cleanups);

        assertThat(notifications.exists(id)).isTrue();
        assertThat(notifications.waitingCleanupIssues(ids)).containsExactly("https://github.com/example/repo/issues/3");
        assertThat(notifications.exists(id)).isFalse();
        assertThat(notifications.waitingCleanupIssues(ids)).isEmpty();
    }
}
