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
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.work.spi.CapturedCheckouts;
import de.tum.cit.aet.hephaestus.work.spi.CheckoutUnverifiedException;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Answers;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.json.JsonMapper;

class EvidenceFileReadsTest extends BaseUnitTest {
    private static final UUID LEASE = UUID.fromString("fafb277e-9c90-58ff-9167-1f1b3b0dce88");

    private static final String WITNESS = "repository/HEAD";
    private static final byte[] BYTES = "Captured text\n".getBytes(StandardCharsets.UTF_8);
    private static final String DIGEST = ProvenanceDigest.sha256Hex(BYTES);

    @TempDir
    Path root;

    private final ReviewAttemptInputRepository rows = mock(ReviewAttemptInputRepository.class);

    private final AttemptInputs inputs =
            new AttemptInputs(rows, mock(CapturedCheckouts.class), mock(PlatformTransactionManager.class));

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
                inputs);
    }

    private EvidenceFileReads reads(JobEvidenceFiles files) {
        return new EvidenceFileReads(files, new FabricLayout(root.toString()), inputs);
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

    private static final String CHANGE = "context/change.json";
    private static final long LIMIT = 32 * 1024 * 1024L;

    private void listChange(ReviewJob job, int size) {
        var row = mock(ReviewAttemptInputRepository.File.class);
        when(row.getPath()).thenReturn(CHANGE);
        when(row.getSha256()).thenReturn(DIGEST);
        when(row.getPermissions()).thenReturn("r--------");
        when(row.getListDigest())
                .thenReturn(AttemptInputs.digest(List.of(new AttemptInputs.RecordedFile(CHANGE, DIGEST, "r--------"))));
        when(row.getBytes()).thenReturn(size);
        when(rows.findFiles(job.getWorkspaceId(), job.getId())).thenReturn(List.of(row));
    }

    @Test
    void shouldReadOnlyThePinnedChangeForInlineFeedback() {
        var job = job();
        var reader = reads(files());
        assertThat(reader.pinnedChange(job)).isEmpty();
        listChange(job, BYTES.length);
        when(rows.findContent(job.getWorkspaceId(), job.getId(), CHANGE, LIMIT)).thenReturn(BYTES);
        assertThat(reader.pinnedChange(job)).contains("Captured text\n");
    }

    @Test
    void shouldLeaveAnOversizedChangeUnreadWhenPlacingFeedback() {
        var job = job();
        listChange(job, (int) LIMIT + 1);
        assertThat(reads(files()).pinnedChange(job)).isEmpty();
        verify(rows, never()).findContent(job.getWorkspaceId(), job.getId(), CHANGE, LIMIT);
    }

    @Test
    void shouldRefuseAChangeThatDisappearedAfterItWasListed() {
        var job = job();
        listChange(job, BYTES.length);
        assertThatThrownBy(() -> reads(files()).pinnedChange(job)).isInstanceOf(CheckoutUnverifiedException.class);
    }

    private byte[] index() {
        var json = new JsonMapper();
        var capture = EvidenceSnapshotFixtures.snapshot(json);
        var source = EvidenceSnapshotFixtures.availableSource(capture, "scm.pull-request.core", null);
        EvidenceSnapshotFixtures.file(capture, source, RECORD, DIGEST);
        return json.writeValueAsBytes(capture.path("manifest"));
    }

    @Test
    void shouldSearchTheWholeChangeOrLeaveAMovedQuoteUndecided() throws IOException {
        var json = new JsonMapper();
        var capture = EvidenceSnapshotFixtures.snapshot(json);
        var source = "scm.pull-request.diff";
        var change = EvidenceSnapshotFixtures.availableSource(capture, source, null);
        EvidenceSnapshotFixtures.file(capture, change, RECORD, DIGEST);
        var manifest = capture.withObject("manifest");
        for (var side : CitationSide.values()) {
            var path = side == CitationSide.OLD ? "before" : "after";
            manifest.withArray("citableTexts")
                    .addObject()
                    .put("source", source)
                    .put("path", path)
                    .put("side", side.name())
                    .put("commit", path)
                    .put("stagedPath", "context/" + path)
                    .put("sha256", DIGEST);
        }
        byte[] bytes = json.writeValueAsBytes(manifest);
        var file = Files.write(root.resolve("INDEX.json"), bytes);
        String digest = ProvenanceDigest.sha256Hex(bytes);
        var partial = EvidenceFolders.readManifest(file, digest, Set.of("before"), null);
        assertThat(partial.incompleteChanges()).containsExactly(source);
        assertThat(partial.index().citableTexts()).hasSize(1);
        var complete = EvidenceFolders.readManifest(file, digest, Set.of("before"), new SourceKind(source));
        assertThat(complete.incompleteChanges()).isEmpty();
        assertThat(complete.index().citableTexts()).hasSize(2);
    }

    @Test
    void shouldRejectAnIntactIndexOnlyWhenItExceedsTheByteLimit() throws IOException {
        var bytes = index();
        var index = Files.write(root.resolve("INDEX.json"), bytes);
        var digest = ProvenanceDigest.sha256Hex(bytes);
        assertThat(EvidenceFolders.readManifest(index, digest, Set.of(), null, bytes.length)
                        .index())
                .isNotNull();
        assertThatThrownBy(() -> EvidenceFolders.readManifest(index, digest, Set.of(), null, bytes.length - 1))
                .isInstanceOf(CheckoutUnverifiedException.class);
    }

    @Test
    void shouldRejectATruncatedIndex() throws IOException {
        var bytes = index();
        var file = Files.write(root.resolve("INDEX.json"), Arrays.copyOf(bytes, bytes.length - 1));
        assertThatThrownBy(() -> EvidenceFolders.readManifest(file, ProvenanceDigest.sha256Hex(bytes), Set.of(), null))
                .isInstanceOf(CheckoutUnverifiedException.class);
    }

    @Test
    void shouldRetryAnInterruptedIndexReadWithoutEndingTheAttempt() throws IOException {
        var unavailable = InputStream.nullInputStream();
        unavailable.close();
        assertThatThrownBy(() -> RecordedManifest.read(unavailable, DIGEST, Set.of(), null))
                .isInstanceOf(UncheckedIOException.class);
    }

    @Test
    void shouldRefuseAMissingIndexOrAChangeAfterTheSelectedEntry() throws IOException {
        var bytes = index();
        var file = root.resolve("INDEX.json");
        var digest = ProvenanceDigest.sha256Hex(bytes);
        assertThatThrownBy(() -> EvidenceFolders.readManifest(file, digest, Set.of(RECORD), null))
                .isInstanceOf(CheckoutUnverifiedException.class);
        Files.writeString(file, new String(bytes, StandardCharsets.UTF_8) + " ");
        assertThatThrownBy(() -> EvidenceFolders.readManifest(file, digest, Set.of(RECORD), null))
                .isInstanceOf(CheckoutUnverifiedException.class);
    }
}
