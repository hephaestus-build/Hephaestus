package de.tum.cit.aet.hephaestus.reviews.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceCaptures;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceFolderPersonDataCatalog;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceReceipts;
import de.tum.cit.aet.hephaestus.reviews.handler.EvidenceSnapshotFixtures;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationProof;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerificationStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.context.PreparedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.fabric.FabricLayout;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Answers;
import tools.jackson.databind.json.JsonMapper;

class EvidenceFileReadsTest extends BaseUnitTest {
    private static final UUID LEASE = UUID.fromString("fafb277e-9c90-58ff-9167-1f1b3b0dce88");

    private static final String WITNESS = "repository/HEAD";
    private static final byte[] BYTES = "Captured text\n".getBytes(StandardCharsets.UTF_8);
    private static final String DIGEST = ProvenanceDigest.sha256Hex(BYTES);

    @TempDir
    Path root;

    private JobEvidenceFiles files() {
        AutoCloseable released = () -> {};
        var captures = mock(
                EvidenceCaptures.class,
                invocation -> invocation.getMethod().getName().equals("finishCapture")
                        ? released
                        : Answers.RETURNS_DEFAULTS.answer(invocation));
        return new JobEvidenceFiles(
                new FabricLayout(root.toString()),
                mock(ReviewJobRepository.class),
                Clock.systemUTC(),
                mock(EvidenceFolderPersonDataCatalog.class),
                mock(EvidenceReceipts.class),
                captures,
                mock(AttemptInputs.class));
    }

    private EvidenceFileReads reads(JobEvidenceFiles files) {
        return new EvidenceFileReads(files, new FabricLayout(root.toString()), mock(ReviewJobRepository.class));
    }

    private ReviewJob job() {
        var job = RuntimeReviewTestData.job();
        job.setRunId(LEASE);
        return job;
    }

    @Test
    void shouldReadOnlyBytesWithTheCapturedDigest() throws Exception {
        var files = files();
        var job = job();
        var prepared = files.prepare(job, new PreparedEvidence(Map.of(WITNESS, BYTES), null), null);
        try {
            assertThat(reads(files).readText(job, WITNESS, DIGEST)).contains("Captured text\n");
            assertThat(reads(files).readText(job, "missing.txt", DIGEST)).isEmpty();
            assertThatThrownBy(() -> reads(files).readText(job, WITNESS, "a".repeat(64)))
                    .isInstanceOf(IllegalStateException.class);
        } finally {
            prepared.close();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"/etc/passwd", "../outside", "text/../source", " ", "context\\source"})
    void shouldRejectUnsafeNamesBeforeLookingForTheFile(String name) {
        var job = job();
        var reader = reads(files());
        assertThatThrownBy(() -> reader.readText(job, name, DIGEST))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unsafe evidence path");
    }

    @Test
    void shouldRejectLinksEvenWhenTheirTargetsHaveTheCapturedDigest() throws IOException {
        var job = job();
        var folder =
                Files.createDirectories(EvidenceFolders.directory(new FabricLayout(root.toString()).jobsRoot(), job));
        var inside = Files.write(folder.resolve("source"), BYTES);
        var outside = Files.write(root.resolve("source"), BYTES);
        Files.createSymbolicLink(folder.resolve("alias"), inside);
        Files.createSymbolicLink(folder.resolve("escape"), outside);
        var reader = reads(files());
        assertThatThrownBy(() -> reader.readText(job, "alias", DIGEST)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> reader.readText(job, "escape", DIGEST)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRefuseOversizedTextBeforeReadingIt() throws IOException {
        var job = job();
        var folder =
                Files.createDirectories(EvidenceFolders.directory(new FabricLayout(root.toString()).jobsRoot(), job));
        try (var file = new RandomAccessFile(folder.resolve("large").toFile(), "rw")) {
            file.setLength(32 * 1024 * 1024L + 1);
        }
        var reader = reads(files());
        assertThatThrownBy(() -> reader.readText(job, "large", DIGEST))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("read bound");
    }

    private static final String RECORD = "context/core.json";
    private static final String CITED = "repos/reviewed/src/App.java";

    private record Composition(EvidenceFileReads reader, AdmissionIdentity identity, Path folder) {}

    private Composition composition() throws IOException {
        return composition(0);
    }

    private Composition composition(int treeFiles) throws IOException {
        var job = job();
        var json = new JsonMapper();
        var capture = EvidenceSnapshotFixtures.snapshot(json);
        var source = EvidenceSnapshotFixtures.availableSource(capture, "scm.pull-request.core", null);
        EvidenceSnapshotFixtures.file(capture, source, RECORD, DIGEST).put("bytes", BYTES.length);
        capture.withObject("manifest")
                .withArray("citableTexts")
                .addObject()
                .put("source", "scm.repository.tree")
                .put("path", "src/App.java")
                .put("side", "NEW")
                .put("stagedPath", CITED)
                .put("sha256", DIGEST);
        job.setCapture(capture);
        var jobs = mock(ReviewJobRepository.class);
        when(jobs.findByIdAndWorkspaceId(job.getId(), job.getWorkspaceId())).thenReturn(Optional.of(job));
        var layout = new FabricLayout(root.toString());
        var folder = EvidenceFolders.directory(layout.jobsRoot(), job);
        Files.createDirectories(folder.resolve(RECORD).getParent());
        Files.createDirectories(folder.resolve(CITED).getParent());
        Files.write(folder.resolve(RECORD), BYTES);
        Files.write(folder.resolve(CITED), BYTES);
        var texts = capture.withObject("manifest").withArray("citableTexts");
        var content = "unquoted line\n".repeat(1024).getBytes(StandardCharsets.UTF_8);
        var sha = ProvenanceDigest.sha256Hex(content);
        for (int i = 0; i < treeFiles; i++) {
            var path = "src/tree-" + i + ".java";
            var staged = "repos/reviewed/" + path;
            Files.write(folder.resolve(staged), content);
            texts.addObject()
                    .put("source", "scm.repository.tree")
                    .put("path", path)
                    .put("side", "NEW")
                    .put("stagedPath", staged)
                    .put("sha256", sha);
        }
        Files.write(folder.resolve("INDEX.json"), json.writeValueAsBytes(capture.path("manifest")));
        return new Composition(
                new EvidenceFileReads(files(), layout, jobs),
                new AdmissionIdentity(job.getId(), job.getWorkspaceId(), job.getAttempt(), LEASE),
                folder);
    }

    private static EvidenceCitation quote() {
        return new EvidenceCitation(
                new SourceKind("scm.repository.tree"),
                CITED,
                "src/App.java",
                CitationSide.NEW,
                null,
                1,
                1,
                "Captured text",
                new CitationProof(CitationVerificationStatus.VERIFIED, DIGEST, DIGEST),
                null);
    }

    @Test
    void shouldReadNoTreeTextWhenTheSealKeepsNoQuotes() throws IOException {
        var capture = composition(1000);
        long start = System.nanoTime();
        var retained =
                capture.reader().originalCompositionInputs(capture.identity()).orElseThrow();
        long treeBytes = retained.entrySet().stream()
                .filter(file -> file.getKey().startsWith("repos/"))
                .mapToLong(file -> file.getValue().length)
                .sum();
        assertThat(treeBytes)
                .as("tree bytes read in %d ms", (System.nanoTime() - start) / 1_000_000L)
                .isZero();
    }

    @Test
    void shouldKeepOnlyTheQuotedTextFromALargeTree() throws IOException {
        var capture = composition(1000);
        Files.delete(capture.folder().resolve("repos/reviewed/src/tree-0.java"));
        var retained = capture.reader()
                .originalCompositionInputs(capture.identity(), List.of(quote()))
                .orElseThrow();
        assertThat(retained).containsOnlyKeys("INDEX.json", RECORD, CITED);
        assertThat(retained.get(CITED)).containsExactly(BYTES);
        assertThat(new JsonMapper()
                        .readTree(retained.get("INDEX.json"))
                        .path("citableTexts")
                        .size())
                .isOne();
    }

    @Test
    void shouldRetainOnlyCitedCheckoutTextAndExcludeHistoryFromPublicInputs() throws IOException {
        var capture = composition();
        var folder = capture.folder();
        Files.writeString(folder.resolve("INDEX.md"), "Index");
        Files.writeString(folder.resolve("repos/reviewed/other"), "uncited");
        Files.writeString(
                Files.createDirectories(folder.resolve("inputs/history")).resolve("past"), "private");
        Files.writeString(
                Files.createDirectories(folder.resolve("inputs/practices")).resolve("rule"), "standard");

        var original = capture.reader()
                .originalCompositionInputs(capture.identity(), List.of(quote()))
                .orElseThrow();
        assertThat(original)
                .containsOnlyKeys(
                        "INDEX.json", "INDEX.md", RECORD, CITED, "inputs/practices/rule", "inputs/history/past");
        assertThat(new String(original.get("inputs/history/past"), StandardCharsets.UTF_8))
                .isEqualTo("private");
        var visible =
                capture.reader().publicCompositionInputs(capture.identity()).orElseThrow();
        assertThat(visible).containsOnlyKeys("INDEX.json", "INDEX.md", RECORD, "inputs/practices/rule");
        assertThat(visible.get(RECORD)).containsExactly(BYTES);
    }

    @ParameterizedTest
    @ValueSource(strings = {RECORD, CITED, "INDEX.json"})
    void shouldWithholdAllInputsWhenARequiredFileDisappears(String path) throws IOException {
        var capture = composition();
        Files.delete(capture.folder().resolve(path));
        assertThat(capture.reader().originalCompositionInputs(capture.identity(), List.of(quote())))
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {RECORD, CITED})
    void shouldWithholdAllInputsWhenBytesChangeWithoutChangingLength(String path) throws IOException {
        var capture = composition();
        Files.write(capture.folder().resolve(path), new byte[BYTES.length]);
        assertThat(capture.reader().originalCompositionInputs(capture.identity(), List.of(quote())))
                .isEmpty();
    }

    @Test
    void shouldRejectUnlistedContextEvenWhenItMatchesACitedFile() throws IOException {
        var capture = composition();
        Files.write(capture.folder().resolve("context/extra"), BYTES);
        assertThat(capture.reader().originalCompositionInputs(capture.identity()))
                .isEmpty();
    }
}
