package de.tum.cit.aet.hephaestus.reviews.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceCaptures;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceFolderPersonDataCatalog;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceReceipts;
import de.tum.cit.aet.hephaestus.reviews.handler.EvidenceSnapshotFixtures;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.context.PreparedEvidence;
import de.tum.cit.aet.hephaestus.work.fabric.FabricLayout;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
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
        return new EvidenceFileReads(files, new FabricLayout(root.toString()), new JsonMapper());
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

    @Test
    void shouldReadOnlyThePinnedChangeForInlineFeedback() {
        var job = job();
        var folders = mock(JobEvidenceFiles.class);
        recordPinnedChange(job, BYTES.length);
        when(folders.retainedFile(job, "context/change.json", 32 * 1024 * 1024L))
                .thenReturn(Optional.of(BYTES));

        assertThat(reads(folders).pinnedChange(job)).contains("Captured text\n");
        verify(folders).retainedFile(job, "context/change.json", 32 * 1024 * 1024L);
        verify(folders, never()).retainedFile(job, "repos/reviewed/uncited.txt", 32 * 1024 * 1024L);
    }

    @Test
    void shouldLeaveAnOversizedChangeUnreadWhenPlacingFeedback() {
        var job = job();
        var folders = mock(JobEvidenceFiles.class);
        recordPinnedChange(job, 32 * 1024 * 1024L + 1);

        assertThat(reads(folders).pinnedChange(job)).isEmpty();
        verify(folders, never()).retainedFile(job, "context/change.json", 32 * 1024 * 1024L);
    }

    private void recordPinnedChange(ReviewJob job, long bytes) {
        var json = new JsonMapper();
        var capture = EvidenceSnapshotFixtures.snapshot(json);
        var source = EvidenceSnapshotFixtures.availableSource(capture, "scm.pull-request.core", null);
        EvidenceSnapshotFixtures.file(capture, source, "context/change.json", DIGEST)
                .put("bytes", bytes);
        EvidenceSnapshotFixtures.file(capture, source, "repos/reviewed/uncited.txt", DIGEST)
                .put("bytes", BYTES.length);
        job.setCapture(capture);
    }
}
