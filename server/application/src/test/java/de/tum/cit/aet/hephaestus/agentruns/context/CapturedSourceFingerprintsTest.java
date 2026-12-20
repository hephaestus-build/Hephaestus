package de.tum.cit.aet.hephaestus.agentruns.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.agent.context.PreparedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.CapturedSource;
import de.tum.cit.aet.hephaestus.work.evidence.CitationCapabilities;
import de.tum.cit.aet.hephaestus.work.evidence.CitationRequirement;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCapture;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureFacts;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContentState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContractVersion;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

class CapturedSourceFingerprintsTest extends BaseUnitTest {
    private static final String CORE = "scm.pull-request.core";
    private static final String DIFF = "scm.pull-request.diff";
    private static final String METADATA = "context/metadata.json";

    @TempDir
    Path folder;

    @Test
    void shouldNameOnlyTheSourcesThatTheSessionCouldRead() {
        var absent = new SourceCapture(
                new SourceKind("scm.pull-request.checks"),
                new SourceCaptureState.NotCollected(SourceAbsenceReason.DISABLED),
                citation(),
                List.of());

        assertThat(of(new PreparedEvidence(
                        Map.of(METADATA, json("a")), manifest(source(CORE, null, METADATA), absent))))
                .containsOnlyKeys(CORE);
    }

    @Test
    void shouldGiveAFileTheSameFingerprintInMemoryAndOnDisk() throws IOException {
        var manifest = manifest(source(CORE, null, METADATA));
        var held = of(new PreparedEvidence(Map.of(METADATA, json("a")), manifest));

        assertThat(of(onDisk(Files.write(folder.resolve("same"), json("a")), manifest)))
                .isEqualTo(held);
        assertThat(of(onDisk(Files.write(folder.resolve("other"), json("b")), manifest)))
                .isNotEqualTo(held);
    }

    @Test
    void shouldLeaveTheFilesOfACheckoutOut() {
        var files = Map.of(METADATA, json("a"));

        assertThat(of(new PreparedEvidence(files, manifest(source(CORE, null, METADATA, "repos/app/Main.java")))))
                .isEqualTo(of(new PreparedEvidence(files, manifest(source(CORE, null, METADATA)))));
    }

    @Test
    void shouldNameAContentAddressedSourceByItsIdentityWithoutItsFiles() {
        assertThat(of(new PreparedEvidence(Map.of(), manifest(source(DIFF, "base..head", "context/diff.patch")))))
                .containsOnlyKeys(DIFF)
                .isNotEqualTo(
                        of(new PreparedEvidence(Map.of(), manifest(source(DIFF, "base..next", "context/diff.patch")))));
        assertThat(of(new PreparedEvidence(Map.of(), manifest(source(DIFF, null, "context/diff.patch")))))
                .as("without an identity there is nothing to compare later")
                .isEmpty();
    }

    @Test
    void shouldFailWhenACapturedFileCannotBeRead() {
        var manifest = manifest(source(CORE, null, METADATA));

        assertThatThrownBy(() -> of(new PreparedEvidence(Map.of(), manifest)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> of(onDisk(folder.resolve("gone"), manifest))).isInstanceOf(UncheckedIOException.class);
    }

    private static Map<String, String> of(PreparedEvidence evidence) {
        return CapturedSourceFingerprints.of(new JsonMapper(), evidence);
    }

    private static PreparedEvidence onDisk(Path file, JobFolderIndex manifest) {
        return new PreparedEvidence(Map.of(), Map.of(METADATA, file), List.of(), manifest);
    }

    private static byte[] json(String title) {
        return "{\"title\":\"%s\"}".formatted(title).getBytes(StandardCharsets.UTF_8);
    }

    private static JobFolderIndex manifest(SourceCapture... sources) {
        return new JobFolderIndex(
                new SourceContractVersion("1.0.0"),
                "0".repeat(64),
                "scm.pull_request",
                Instant.EPOCH,
                List.of(sources),
                List.of(),
                List.of(),
                List.of());
    }

    private static SourceCapture source(String kind, @Nullable String identity, String... paths) {
        return new SourceCapture(
                new SourceKind(kind),
                new SourceCaptureState.Available(
                        SourceContentState.NON_EMPTY,
                        SourceCompleteness.COMPLETE,
                        new SourceCaptureFacts(Instant.EPOCH, null, null, identity)),
                citation(),
                Stream.of(paths)
                        .map(path -> new CapturedSource(path, "text/plain", "0".repeat(64), 1))
                        .toList());
    }

    private static CitationCapabilities citation() {
        return new CitationCapabilities(CitationRequirement.FORBIDDEN, CitationRequirement.FORBIDDEN);
    }
}
