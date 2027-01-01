package de.tum.cit.aet.hephaestus.work.evidence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.reviews.handler.EvidenceSnapshotFixtures;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class SourceContractValueTest {

    private final JsonMapper objectMapper = JsonMapper.builder().build();

    @Test
    void shouldSerializeSourceIdentifiersAsStrings() throws Exception {
        SourceKind kind = new SourceKind("scm.pull-request.diff");

        String json = objectMapper.writeValueAsString(kind);

        assertThat(json).isEqualTo("\"scm.pull-request.diff\"");
        assertThat(objectMapper.readValue(json, SourceKind.class)).isEqualTo(kind);
    }

    @Test
    void shouldRejectInvalidIdentifiersAndVersions() {
        assertThatIllegalArgumentException().isThrownBy(() -> new SourceKind("SCM_DIFF"));
        assertThatIllegalArgumentException().isThrownBy(() -> new SourceContractVersion("1"));
    }

    @Test
    void shouldRoundTripCaptureFactsWithUnknownWatermark() throws Exception {
        Instant capturedAt = Instant.parse("2026-08-03T10:00:00Z");
        SourceCaptureFacts unknownWatermark = new SourceCaptureFacts(capturedAt, null, null, null);
        SourceCaptureFacts observedAtCapture = new SourceCaptureFacts(capturedAt, null, capturedAt, null);

        String json = objectMapper.writeValueAsString(unknownWatermark);

        assertThat(objectMapper.readValue(json, SourceCaptureFacts.class)).isEqualTo(unknownWatermark);
        assertThat(json).contains("\"sourceEffectiveAt\":null", "\"observedAt\":null", "\"immutableIdentity\":null");
        assertThat(unknownWatermark).isNotEqualTo(observedAtCapture);
    }

    @Test
    void shouldForbidArtifactsOnUnavailableCapture() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new SourceCapture(
                        new SourceKind("scm.pull-request.diff"),
                        new SourceCaptureState.Unavailable(SourceAbsenceReason.NO_WORKING_COPY),
                        EvidenceSnapshotFixtures.citation(new SourceKind("scm.pull-request.diff")),
                        List.of(new CapturedSource("context/diff.patch", "text/x-diff", "a".repeat(64), 1))));
    }

    @Test
    void shouldRejectLegacyContextIndexWhenReadAsJobFolderIndex() {
        String legacy = """
            {"schemaVersion":1,"entries":[]}
            """;

        assertThatThrownBy(() -> objectMapper.readValue(legacy, JobFolderIndex.class))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void shouldEnforceAssessmentReasonCodeSemantics() {
        Instant now = Instant.parse("2026-08-03T10:00:00Z");
        SourceKind kind = new SourceKind("scm.pull-request.diff");
        SourceContractVersion version = new SourceContractVersion("1.2.0");

        assertThatIllegalArgumentException()
                .isThrownBy(() -> new SourceReadinessCheck(
                        kind, version, now, now, true, List.of(SourceReadinessReason.SOURCE_INCOMPLETE)));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new SourceReadinessCheck(
                        kind,
                        version,
                        now,
                        now,
                        false,
                        List.of(SourceReadinessReason.SOURCE_INCOMPLETE, SourceReadinessReason.SOURCE_INCOMPLETE)));
    }

    @Test
    void shouldRejectNonCanonicalFilePaths() {
        for (String path : List.of("foo/..", "foo/../bar", "./foo", "foo\\bar")) {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> new CapturedSource(path, "application/json", "a".repeat(64), 1));
        }
    }

    @Test
    void shouldRejectDuplicateFilePathsInACapture() {
        CapturedSource first = new CapturedSource("context.json", "application/json", "a".repeat(64), 1);
        CapturedSource second = new CapturedSource("context.json", "application/json", "b".repeat(64), 2);

        assertThatIllegalArgumentException()
                .isThrownBy(() -> new SourceCapture(
                        new SourceKind("scm.pull-request.core"),
                        new SourceCaptureState.Available(
                                SourceContentState.NON_EMPTY,
                                SourceCompleteness.COMPLETE,
                                new SourceCaptureFacts(Instant.parse("2026-08-03T10:00:00Z"), null, null, null)),
                        EvidenceSnapshotFixtures.citation(new SourceKind("scm.pull-request.core")),
                        List.of(first, second)));
    }
}
