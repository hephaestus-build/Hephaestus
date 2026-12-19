package de.tum.cit.aet.hephaestus.mentor.agent.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.integration.core.framework.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.mentor.agent.job.ReviewCompositionContinuation;
import de.tum.cit.aet.hephaestus.mentor.agent.job.WorkPlaceHandoffRepository;
import de.tum.cit.aet.hephaestus.mentor.agent.job.WorkPlaceHandoffRow;
import de.tum.cit.aet.hephaestus.reviews.agent.handler.FeedbackProducerSelection;
import de.tum.cit.aet.hephaestus.reviews.agent.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewCompositionBasis;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewCompositionBasisRepository;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.agent.proxy.dto.AdmittedResultDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.AdmittedResultQuery;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackProducer;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.HostCoverage;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.PracticeStagingStore;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.PracticeStagingStore.StagedPractice;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewSealed;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemVersion;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import tools.jackson.databind.json.JsonMapper;

class WorkPlaceHandoffEnrolmentTest extends BaseUnitTest {
    private final ReviewJob job = RuntimeReviewTestData.job();
    private final ReviewSealed sealed = new ReviewSealed(job.getReviewId(), 1, job.getId());
    private final ReviewJobRepository jobs = mock(ReviewJobRepository.class);
    private final ReviewJobAssignments assignments = mock(ReviewJobAssignments.class);
    private final ItemDescriptorRegistry items = mock(ItemDescriptorRegistry.class);
    private final ReviewCompositionContinuation continuation = mock(ReviewCompositionContinuation.class);
    private final ReviewCompositionBasisRepository bases = mock(ReviewCompositionBasisRepository.class);
    private final AdmittedResultQuery admitted = mock(AdmittedResultQuery.class);
    private final AdmittedResultProjectionService projection = mock(AdmittedResultProjectionService.class);
    private final PracticeStagingStore staging = mock(PracticeStagingStore.class);
    private final WorkPlaceHandoffRepository handoffs = mock(WorkPlaceHandoffRepository.class);
    private final JsonMapper mapper = new JsonMapper();
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final WorkPlaceHandoffEnrolment listener = new WorkPlaceHandoffEnrolment(
            jobs, assignments, items, continuation, bases, admitted, projection, staging, handoffs, mapper, meters);

    @Test
    void shouldLeaveAnExistingHandoffAloneWithoutReadingTheReview() {
        when(handoffs.existsByWorkspaceIdAndReviewId(1, job.getReviewId())).thenReturn(true);

        listener.on(sealed);

        skipped("already_written");
        verifyNoInteractions(jobs, assignments, continuation);
    }

    @ParameterizedTest
    @CsvSource({"SCAN, REQUEST", "ITEM, TRIAL", "ITEM, BACKFILL"})
    void shouldSkipIneligibleReviewsBeforeReadingInputs(ReviewKind kind, ReviewOrigin origin) {
        review(kind, origin);

        listener.on(sealed);

        skipped("ineligible_review");
        verifyNoInteractions(items, continuation);
    }

    @Test
    void shouldNotBuildAWorkPlaceForADocument() {
        when(jobs.findByIdAndWorkspaceId(job.getId(), 1L)).thenReturn(Optional.of(job));
        when(assignments.review(job))
                .thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, RuntimeReviewTestData.assignment(5L, null)));

        listener.on(sealed);

        skipped("ineligible_review");
        verifyNoInteractions(items, continuation);
    }

    @Test
    void shouldSkipAReviewWithoutACopyDestination() {
        review(ReviewKind.ITEM, ReviewOrigin.REQUEST);

        listener.on(sealed);

        skipped("no_copy_on_the_work");
        verifyNoInteractions(continuation, admitted);
    }

    @Test
    void shouldSkipErasedInputsBeforeReadingResults() {
        eligible();
        when(continuation.retainedInputs(job))
                .thenThrow(new ReviewCompositionContinuation.InputsUnavailableException("Erased", true));

        listener.on(sealed);

        skipped("inputs_unusable");
        verifyNoInteractions(admitted, projection);
    }

    @Test
    void shouldPropagateADatabaseFailureSoTheSealCanRollBack() {
        var failure = new DataAccessResourceFailureException("Unavailable");
        when(jobs.findByIdAndWorkspaceId(job.getId(), 1L)).thenThrow(failure);

        assertThatThrownBy(() -> listener.on(sealed)).isSameAs(failure);
        verify(handoffs, never()).insertOnce(any());
        assertThat(meters.get(AgentMetrics.AGENT_JOB_WORK_PLACE_HANDOFF).counters())
                .allSatisfy(counter -> assertThat(counter.count()).isZero());
    }

    @Test
    void shouldKeepPrivateFindingsOutOfTheHandoff() {
        findings(false);

        listener.on(sealed);

        skipped("nothing_public");
        verify(admitted).forAttempt(1, job.getReviewId(), job.getId(), 0);
    }

    @ParameterizedTest
    @CsvSource({"LEGACY, LEGACY", "WORK_PLACE, COMPOSER"})
    void shouldKeepOnlyAssignedCopiesAndRespectTheirExpiry(
            FeedbackProducer producer, WorkPlaceHandoffRow.Producer expected) {
        findings(true);
        job.setFeedbackProducer(producer);
        job.setCapture(mapper.createObjectNode());
        var assignment = RuntimeReviewTestData.assignment(5L, null);
        when(assignments.load(job)).thenReturn(List.of(assignment));
        var expiry = Instant.now().plusSeconds(600);
        var other = new ReviewAssignmentId(job.getReviewId(), 42, 2);
        when(staging.staged(1, job.getReviewId(), job.getId()))
                .thenReturn(List.of(
                        new StagedPractice(
                                new ReviewAssignmentId(job.getReviewId(), 43, 2),
                                0,
                                "a",
                                null,
                                mapper.createObjectNode(),
                                "NOT_RUN"),
                        staged(other, expiry.minusSeconds(30)),
                        staged(assignment.id(), expiry)));
        when(handoffs.insertOnce(any())).thenReturn(1);

        listener.on(sealed);

        var row = ArgumentCaptor.forClass(WorkPlaceHandoffRow.class);
        verify(handoffs).insertOnce(row.capture());
        var saved = row.getValue();
        assertThat(saved.getReviewId()).isEqualTo(job.getReviewId());
        assertThat(saved.getProducer()).isEqualTo(expected);
        assertThat(saved.getExpiresAt()).isEqualTo(expiry);
        assertThat(saved.getPayload().path("copies").size()).isEqualTo(2);
        assertThat(saved.getPayload().at("/results/0/practiceSlug").asString()).isEqualTo("clear-names");
        assertThat(meters.get(AgentMetrics.AGENT_JOB_WORK_PLACE_HANDOFF)
                        .tag("outcome", "written")
                        .counter()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void shouldCountAConcurrentInsertAsAnExistingHandoff() {
        findings(true);
        when(handoffs.insertOnce(any())).thenReturn(0);

        listener.on(sealed);

        verify(handoffs).insertOnce(any());
        assertThat(skips("already_written")).isEqualTo(1);
    }

    private void review(ReviewKind kind, ReviewOrigin origin) {
        when(jobs.findByIdAndWorkspaceId(job.getId(), 1L)).thenReturn(Optional.of(job));
        var item = new ItemRef(1, 2, FeedbackProducerSelection.PULL_REQUEST, 20L, null, null);
        when(assignments.review(job))
                .thenReturn(new ReviewSnapshot(
                        job.getReviewId(), 1, item, kind, new ItemVersion("head", null), origin, 1, List.of()));
    }

    private void eligible() {
        review(ReviewKind.ITEM, ReviewOrigin.REQUEST);
        var descriptor = mock(ItemDescriptor.class);
        when(descriptor.copyCapabilities()).thenReturn(Set.of(CopyCapability.SUMMARY));
        when(items.descriptorFor(FeedbackProducerSelection.PULL_REQUEST)).thenReturn(Optional.of(descriptor));
    }

    private void findings(boolean publicEligible) {
        eligible();
        job.setAdmissionAttempt(0);
        var basis = new ReviewCompositionBasis();
        basis.setCopyId(UUID.randomUUID());
        when(bases.findByWorkspaceIdAndJobId(1, job.getId())).thenReturn(Optional.of(basis));
        when(continuation.retainedInputs(job))
                .thenReturn(Map.of(SandboxLayout.MANIFEST_PATH, mapper.writeValueAsBytes(Map.of())));
        var result = new AdmittedResultDTO(
                "clear-names",
                "2",
                UUID.randomUUID(),
                ResultOutcome.NOT_MET,
                "Ambiguous name",
                "The name hides the unit.",
                mapper.createObjectNode(),
                null,
                new HostCoverage(true, List.of(), 0, 0, 0, List.of()),
                List.of(),
                true,
                publicEligible);
        when(projection.results(job, List.of())).thenReturn(List.of(result));
    }

    private StagedPractice staged(ReviewAssignmentId id, Instant expiry) {
        var evidence = mapper.createObjectNode()
                .put("copyId", UUID.randomUUID().toString())
                .put("expiresAt", expiry.toString());
        return new StagedPractice(id, 0, "digest", mock(ResultCandidate.class), evidence, null);
    }

    private void skipped(String reason) {
        verify(handoffs, never()).insertOnce(any());
        assertThat(skips(reason)).isEqualTo(1);
    }

    private double skips(String reason) {
        return meters.get(AgentMetrics.AGENT_JOB_WORK_PLACE_HANDOFF)
                .tag("outcome", "skipped")
                .tag("reason", reason)
                .counter()
                .count();
    }
}
