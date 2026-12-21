package de.tum.cit.aet.hephaestus.mentor.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceReceipts.OriginalCopy;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.ReviewAttemptCustody;
import de.tum.cit.aet.hephaestus.reviews.handler.EvidenceSnapshotFixtures;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewCompositionBasis;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewCompositionBasisRepository;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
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
        var continuation = new ReviewCompositionContinuation(bases, receipts, new JsonMapper());
        assertThatThrownBy(() -> continuation.retained(job))
                .isInstanceOfSatisfying(
                        ReviewCompositionContinuation.InputsUnavailableException.class,
                        unavailable -> assertThat(unavailable.erased()).isFalse());
    }

    @Test
    void shouldRefuseErasedInputsBeforeReopeningOrVerifyingTheirCitations() {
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
        // The migration removed a cited file. Custody wins over its stale manifest and digest.
        basis.setBasisDigest("before-erasure");
        var payload = new JsonMapper().createObjectNode();
        payload.putObject("files").put(SandboxLayout.MANIFEST_PATH, "still present");
        basis.setPayload(payload);
        when(bases.findByWorkspaceIdAndJobId(1, job.getId())).thenReturn(Optional.of(basis));
        when(receipts.originalCopy(basis.getCopyId(), job.getId(), 1, 0)).thenReturn(OriginalCopy.ERASED);
        var continuation = new ReviewCompositionContinuation(bases, receipts, new JsonMapper());
        assertThatThrownBy(() -> continuation.retained(job))
                .isInstanceOfSatisfying(
                        ReviewCompositionContinuation.InputsUnavailableException.class,
                        unavailable -> assertThat(unavailable.erased()).isTrue());
        assertThatThrownBy(() -> continuation.retained(job))
                .isInstanceOfSatisfying(
                        ReviewCompositionContinuation.InputsUnavailableException.class,
                        unavailable -> assertThat(unavailable.erased()).isTrue());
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
        var continuation = new ReviewCompositionContinuation(bases, receipts, mapper);
        var noHold = new ReviewAttemptCustody(mock(AgentRuns.class));
        var attempt = new ResultAdmissionService.AdmissionIdentity(job.getId(), 1, 1, UUID.randomUUID());

        assertThatThrownBy(() -> noHold.retained(attempt, basis.getBasisDigest(), () -> continuation.retained(job)))
                .isInstanceOfSatisfying(
                        ReviewCompositionContinuation.InputsUnavailableException.class,
                        unavailable -> assertThat(unavailable.erased()).isTrue());
        verify(receipts, times(2)).originalCopy(basis.getCopyId(), job.getId(), 1, 0);
    }
}
