package de.tum.cit.aet.hephaestus.mentor.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.AgentCapacityProperties;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackRepair;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceReceipts.OriginalCopy;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.JobEvidenceFiles;
import de.tum.cit.aet.hephaestus.reviews.context.ReviewAttemptCustody;
import de.tum.cit.aet.hephaestus.reviews.handler.EvidenceSnapshotFixtures;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewCompositionBasis;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewCompositionBasisRepository;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ReviewCompositionContinuationTest extends BaseUnitTest {
    @Test
    void shouldRefuseExpiredInputsAsGoneBeforeOpeningAReplacementFolder() {
        var bases = mock(ReviewCompositionBasisRepository.class);
        var files = mock(JobEvidenceFiles.class);
        var receipts = mock(AttemptCopyReceipts.class);
        var job = RuntimeReviewTestData.job();
        RuntimeJobTestData.attempt(job, 1);
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("original");
        var basis = new ReviewCompositionBasis();
        basis.setJobId(job.getId());
        basis.setWorkspaceId(1);
        basis.setBasisVersion(ReviewCompositionBasis.VERSION);
        basis.setExpiresAt(Instant.EPOCH);
        basis.setCopyId(UUID.randomUUID());
        basis.setPayload(new JsonMapper().createObjectNode());
        when(bases.findByWorkspaceIdAndJobId(1, job.getId())).thenReturn(Optional.of(basis));
        when(receipts.originalCopy(basis.getCopyId(), job.getId(), 1, 0)).thenReturn(OriginalCopy.VOUCHES);
        var continuation = new ReviewCompositionContinuation(
                bases,
                files,
                receipts,
                new JsonMapper(),
                mock(ReviewAssignmentStore.class),
                mock(FeedbackRepair.class),
                mock(AgentCapacityProperties.class),
                mock(AgentRuns.class),
                mock(ReviewCompositionResume.class));
        assertThatThrownBy(() -> continuation.restore(job))
                .isInstanceOfSatisfying(
                        ReviewCompositionContinuation.InputsUnavailableException.class,
                        unavailable -> assertThat(unavailable.erased()).isFalse());
        verify(files, never()).prepare(any(), any(), any());
    }

    @Test
    void shouldRefuseErasedInputsBeforeReopeningOrVerifyingTheirCitations() {
        var bases = mock(ReviewCompositionBasisRepository.class);
        var files = mock(JobEvidenceFiles.class);
        var receipts = mock(AttemptCopyReceipts.class);
        var job = RuntimeReviewTestData.job();
        RuntimeJobTestData.attempt(job, 1);
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("original");
        var basis = new ReviewCompositionBasis();
        basis.setJobId(job.getId());
        basis.setWorkspaceId(1);
        basis.setBasisVersion(ReviewCompositionBasis.VERSION);
        basis.setExpiresAt(Instant.now().plusSeconds(60));
        basis.setAdmissionDigest("original");
        basis.setAdmissionAttempt(0);
        basis.setCopyId(UUID.randomUUID());
        // The migration removed a cited file. Custody wins over its stale manifest and digest.
        basis.setBasisDigest("before-erasure");
        var payload = new JsonMapper().createObjectNode();
        payload.putObject("files").put(SandboxLayout.MANIFEST_PATH, "still present");
        basis.setPayload(payload);
        when(bases.findByWorkspaceIdAndJobId(1, job.getId())).thenReturn(Optional.of(basis));
        when(receipts.originalCopy(basis.getCopyId(), job.getId(), 1, 0)).thenReturn(OriginalCopy.ERASED);
        var continuation = new ReviewCompositionContinuation(
                bases,
                files,
                receipts,
                new JsonMapper(),
                mock(ReviewAssignmentStore.class),
                mock(FeedbackRepair.class),
                mock(AgentCapacityProperties.class),
                mock(AgentRuns.class),
                mock(ReviewCompositionResume.class));
        assertThatThrownBy(() -> continuation.restore(job))
                .isInstanceOfSatisfying(
                        ReviewCompositionContinuation.InputsUnavailableException.class,
                        unavailable -> assertThat(unavailable.erased()).isTrue());
        assertThatThrownBy(() -> continuation.retained(job))
                .isInstanceOfSatisfying(
                        ReviewCompositionContinuation.InputsUnavailableException.class,
                        unavailable -> assertThat(unavailable.erased()).isTrue());
        verify(files, never()).prepare(any(), any(), any());
        verify(files, never()).beginPersonCapture(any());
    }

    @Test
    void shouldStopAHeldCompositionWhenItsCaptureWasErasedWithoutReadingTheRetainedFiles() {
        var bases = mock(ReviewCompositionBasisRepository.class);
        var receipts = mock(AttemptCopyReceipts.class);
        var job = RuntimeReviewTestData.job();
        RuntimeJobTestData.attempt(job, 1);
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("original");
        var copy = UUID.randomUUID();
        var custody = mock(ReviewCompositionBasisRepository.Custody.class);
        when(custody.getCopyId()).thenReturn(copy);
        when(custody.getAdmissionAttempt()).thenReturn(0);
        when(custody.getAdmissionDigest()).thenReturn("original");
        when(custody.getBasisVersion()).thenReturn(ReviewCompositionBasis.VERSION);
        when(custody.getBasisDigest()).thenReturn("b".repeat(64));
        when(custody.getExpiresAt()).thenReturn(Instant.now().plusSeconds(60));
        when(custody.getCopies()).thenReturn("[]");
        when(bases.findCustody(1, job.getId())).thenReturn(Optional.of(custody));
        when(receipts.originalCopy(copy, job.getId(), 1, 0)).thenReturn(OriginalCopy.ERASED);
        var continuation = new ReviewCompositionContinuation(
                bases,
                mock(JobEvidenceFiles.class),
                receipts,
                new JsonMapper(),
                mock(ReviewAssignmentStore.class),
                mock(FeedbackRepair.class),
                mock(AgentCapacityProperties.class),
                mock(AgentRuns.class),
                mock(ReviewCompositionResume.class));

        assertThatThrownBy(() -> continuation.requireRetained(job))
                .isInstanceOfSatisfying(
                        ReviewCompositionContinuation.InputsUnavailableException.class,
                        unavailable -> assertThat(unavailable.erased()).isTrue());
        verify(bases, never()).findByWorkspaceIdAndJobId(anyLong(), any());
    }

    /**
     * The choice of a writer that comes between two uses stops the second one. It is no erasure, and its message names
     * no choice.
     */
    @Test
    void shouldStopAHeldCompositionAsGoneWhenAWriterOfItsCaptureRefusesAiBetweenTwoUses() {
        var bases = mock(ReviewCompositionBasisRepository.class);
        var receipts = mock(AttemptCopyReceipts.class);
        var job = RuntimeReviewTestData.job();
        RuntimeJobTestData.attempt(job, 1);
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("original");
        var copy = UUID.randomUUID();
        var custody = mock(ReviewCompositionBasisRepository.Custody.class);
        when(custody.getCopyId()).thenReturn(copy);
        when(custody.getAdmissionAttempt()).thenReturn(0);
        when(custody.getAdmissionDigest()).thenReturn("original");
        when(custody.getBasisVersion()).thenReturn(ReviewCompositionBasis.VERSION);
        when(custody.getBasisDigest()).thenReturn("b".repeat(64));
        when(custody.getExpiresAt()).thenReturn(Instant.now().plusSeconds(60));
        when(custody.getCopies()).thenReturn("[]");
        when(bases.findCustody(1, job.getId())).thenReturn(Optional.of(custody));
        when(receipts.originalCopy(copy, job.getId(), 1, 0)).thenReturn(OriginalCopy.VOUCHES);
        when(receipts.writerRefusesAi(job)).thenReturn(false, true);
        var continuation = new ReviewCompositionContinuation(
                bases,
                mock(JobEvidenceFiles.class),
                receipts,
                new JsonMapper(),
                mock(ReviewAssignmentStore.class),
                mock(FeedbackRepair.class),
                mock(AgentCapacityProperties.class),
                mock(AgentRuns.class),
                mock(ReviewCompositionResume.class));

        assertThat(continuation.requireRetained(job)).isEqualTo("b".repeat(64));
        assertThatThrownBy(() -> continuation.requireRetained(job))
                .isInstanceOfSatisfying(ReviewCompositionContinuation.InputsUnavailableException.class, unavailable -> {
                    assertThat(unavailable.erased()).isFalse();
                    assertThat(unavailable).hasMessage("The original capture can no longer be used");
                });
    }

    @Test
    void shouldStopAHeldCompositionAsGoneWhenItsReceiptStopsVouchingWithoutAnErasure() {
        var bases = mock(ReviewCompositionBasisRepository.class);
        var receipts = mock(AttemptCopyReceipts.class);
        var job = RuntimeReviewTestData.job();
        RuntimeJobTestData.attempt(job, 1);
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("original");
        var copy = UUID.randomUUID();
        var custody = mock(ReviewCompositionBasisRepository.Custody.class);
        when(custody.getCopyId()).thenReturn(copy);
        when(custody.getAdmissionAttempt()).thenReturn(0);
        when(custody.getAdmissionDigest()).thenReturn("original");
        when(custody.getBasisVersion()).thenReturn(ReviewCompositionBasis.VERSION);
        when(custody.getBasisDigest()).thenReturn("b".repeat(64));
        when(custody.getExpiresAt()).thenReturn(Instant.now().plusSeconds(60));
        when(custody.getCopies()).thenReturn("[]");
        when(bases.findCustody(1, job.getId())).thenReturn(Optional.of(custody));
        // The receipt no longer vouches, as for an incomplete copied-job lineage, and no erasure took it.
        when(receipts.originalCopy(copy, job.getId(), 1, 0)).thenReturn(OriginalCopy.GONE);
        var continuation = new ReviewCompositionContinuation(
                bases,
                mock(JobEvidenceFiles.class),
                receipts,
                new JsonMapper(),
                mock(ReviewAssignmentStore.class),
                mock(FeedbackRepair.class),
                mock(AgentCapacityProperties.class),
                mock(AgentRuns.class),
                mock(ReviewCompositionResume.class));

        assertThatThrownBy(() -> continuation.requireRetained(job))
                .isInstanceOfSatisfying(
                        ReviewCompositionContinuation.InputsUnavailableException.class,
                        unavailable -> assertThat(unavailable.erased())
                                .as("the inputs are gone, and nothing was erased")
                                .isFalse());
    }

    @Test
    void shouldRefuseInputsWhoseCaptureAnErasureRevokedWhileTheyDecodedOnAReplicaThatHoldsNoAttempt() {
        var mapper = new JsonMapper();
        var snapshot = EvidenceSnapshotFixtures.snapshot(mapper);
        var source = EvidenceSnapshotFixtures.availableSource(snapshot, "docs.document.core", null);
        byte[] change = "{\"title\":\"Retry\"}".getBytes(StandardCharsets.UTF_8);
        EvidenceSnapshotFixtures.file(snapshot, source, "context/body.txt", ProvenanceDigest.sha256Hex(change))
                .put("bytes", change.length);
        var retained = Map.of(
                SandboxLayout.MANIFEST_PATH,
                mapper.writeValueAsBytes(snapshot.path("manifest")),
                "context/body.txt",
                change);
        var bases = mock(ReviewCompositionBasisRepository.class);
        var receipts = mock(AttemptCopyReceipts.class);
        var job = RuntimeReviewTestData.job();
        RuntimeJobTestData.attempt(job, 1);
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("original");
        var basis = new ReviewCompositionBasis();
        basis.setJobId(job.getId());
        basis.setWorkspaceId(1);
        basis.setBasisVersion(ReviewCompositionBasis.VERSION);
        basis.setExpiresAt(Instant.now().plusSeconds(60));
        basis.setAdmissionDigest("original");
        basis.setAdmissionAttempt(0);
        basis.setCopyId(UUID.randomUUID());
        basis.setBasisDigest(ReviewCompositionBasis.digest(retained));
        var payload = mapper.createObjectNode();
        retained.forEach((path, bytes) ->
                payload.withObject("files").put(path, Base64.getEncoder().encodeToString(bytes)));
        basis.setPayload(payload);
        when(bases.findByWorkspaceIdAndJobId(1, job.getId())).thenReturn(Optional.of(basis));
        // The receipt vouches when the read starts; an erasure commits while the files decode.
        when(receipts.originalCopy(basis.getCopyId(), job.getId(), 1, 0))
                .thenReturn(OriginalCopy.VOUCHES, OriginalCopy.ERASED);
        var continuation = new ReviewCompositionContinuation(
                bases,
                mock(JobEvidenceFiles.class),
                receipts,
                mapper,
                mock(ReviewAssignmentStore.class),
                mock(FeedbackRepair.class),
                mock(AgentCapacityProperties.class),
                mock(AgentRuns.class),
                mock(ReviewCompositionResume.class));
        var noHold = new ReviewAttemptCustody(mock(AgentRuns.class));
        var attempt = new ResultAdmissionService.AdmissionIdentity(job.getId(), 1, 1, UUID.randomUUID());

        assertThatThrownBy(() -> noHold.retained(attempt, basis.getBasisDigest(), () -> continuation.retained(job)))
                .isInstanceOfSatisfying(
                        ReviewCompositionContinuation.InputsUnavailableException.class,
                        unavailable -> assertThat(unavailable.erased()).isTrue());
        verify(receipts, times(2)).originalCopy(basis.getCopyId(), job.getId(), 1, 0);
    }
}
