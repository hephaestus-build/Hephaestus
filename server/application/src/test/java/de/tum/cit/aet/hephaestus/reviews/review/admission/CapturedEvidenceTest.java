package de.tum.cit.aet.hephaestus.reviews.review.admission;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.reviews.handler.EvidenceSnapshotFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.CapturedSource;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCapture;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureFacts;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContentState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.capture.FolderSource;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class CapturedEvidenceTest extends BaseUnitTest {
    private final JsonMapper mapper = new JsonMapper();
    private static final SourceKind CONTENT = new SourceKind("docs.document.core");
    private static final SourceKind COMMENTS = new SourceKind("scm.pull-request.comments");

    @Test
    void readsOnlyAvailableSourcesAndTheirExactFileProof() {
        Instant now = Instant.parse("2026-10-14T00:00:00Z");
        var file = new CapturedSource("context/document.md", "text/plain", "a".repeat(64), 8);
        var manifest = new JobFolderIndex(
                ClasspathSourceCatalogRegistry.CURRENT_VERSION,
                "0".repeat(64),
                "docs.document",
                now,
                List.of(
                        new SourceCapture(
                                CONTENT,
                                new SourceCaptureState.Available(
                                        SourceContentState.NON_EMPTY,
                                        SourceCompleteness.COMPLETE,
                                        new SourceCaptureFacts(now, null, null, "opaque:version")),
                                EvidenceSnapshotFixtures.citation(CONTENT),
                                List.of(file)),
                        new SourceCapture(
                                COMMENTS,
                                new SourceCaptureState.Unavailable(SourceAbsenceReason.NOT_FOUND),
                                EvidenceSnapshotFixtures.citation(COMMENTS),
                                List.of())),
                List.of(),
                List.of(new FolderSource(CONTENT, file)),
                List.of());
        var capture = mapper.createObjectNode();
        capture.set("manifest", mapper.valueToTree(manifest));
        var evidence = CapturedEvidence.of(capture, mapper);
        assertThat(evidence.availableSources()).containsExactly(CONTENT);
        assertThat(evidence.files())
                .containsOnlyKeys(file.path())
                .containsEntry(file.path(), new CapturedEvidence.FileProof(CONTENT, file.sha256()));
        assertThat(evidence.capturedWhole(COMMENTS)).isFalse();
        assertThat(evidence.leftWordsOut(COMMENTS)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "PICTURE",
                "IMAGE",
                "DRAWING",
                "DECISION_HISTORY_INCOMPLETE",
                SourceCaptureState.Available.LINKED_WORK_NOT_PROVEN_COMPLETE
            })
    void aLimitedViewDoesNotHideMissingEntriesFromAnotherLimit(String limitation) {
        assertThat(CapturedEvidence.entriesCutOff(List.of(limitation))).isFalse();
        assertThat(CapturedEvidence.entriesCutOff(List.of(limitation, "ENTRY_LIMIT")))
                .isTrue();
    }

    @Test
    void anUnexplainedPartialCaptureCannotProveThatAllEntriesArePresent() {
        assertThat(CapturedEvidence.entriesCutOff(List.of())).isTrue();
    }

    @Test
    void refusesAnAttemptWithoutItsCapturedManifest() {
        assertThatThrownBy(() -> CapturedEvidence.of(null, mapper)).isInstanceOf(JobDeliveryException.class);
        assertThatThrownBy(() -> CapturedEvidence.of(mapper.createObjectNode().put("manifest", "invalid"), mapper))
                .isInstanceOf(JobDeliveryException.class);
    }
}
