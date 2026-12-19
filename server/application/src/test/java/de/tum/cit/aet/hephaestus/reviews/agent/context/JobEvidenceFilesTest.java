package de.tum.cit.aet.hephaestus.reviews.agent.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.adapter.EvidenceErasureNotifications;
import de.tum.cit.aet.hephaestus.agentruns.adapter.EvidenceFolderLease;
import de.tum.cit.aet.hephaestus.agentruns.context.PreparedJobInputsFixtures;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxGatewaySessions;
import de.tum.cit.aet.hephaestus.agentruns.gateway.WorkspaceBudgetExceededException;
import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.integration.scm.domain.workdir.GitRepositoryLockManager;
import de.tum.cit.aet.hephaestus.integration.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.integration.scm.domain.workdir.GitRepositoryProperties;
import de.tum.cit.aet.hephaestus.integration.scm.domain.workdir.GitTransportFixtures;
import de.tum.cit.aet.hephaestus.integration.scm.domain.workdir.GitTreeSnapshots;
import de.tum.cit.aet.hephaestus.integration.scm.domain.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.reviews.agent.adapter.EvidenceCaptures;
import de.tum.cit.aet.hephaestus.reviews.agent.adapter.EvidenceFolderPersonDataCatalog;
import de.tum.cit.aet.hephaestus.reviews.agent.adapter.EvidenceReceipts;
import de.tum.cit.aet.hephaestus.reviews.agent.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.agent.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.GitTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.work.agent.context.PreparedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.capture.EvidenceDirectory;
import de.tum.cit.aet.hephaestus.work.integration.core.fabric.EvidenceSpool;
import de.tum.cit.aet.hephaestus.work.integration.core.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.ByteArrayOutputStream;
import java.io.StringWriter;
import java.lang.ref.Reference;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermission;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.apache.commons.io.FileUtils;
import org.eclipse.jgit.api.Git;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Answers;
import org.mockito.Mockito;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import tools.jackson.databind.json.JsonMapper;

class JobEvidenceFilesTest extends BaseUnitTest {
    private static final UUID LEASE = UUID.fromString("fafb277e-9c90-58ff-9167-1f1b3b0dce88");

    private static EvidenceFolderPersonDataCatalog personCopies() {
        return Mockito.mock(
                EvidenceFolderPersonDataCatalog.class,
                invocation -> invocation.getMethod().getName().equals("removeErasedFolders")
                        ? new EvidenceFolderPersonDataCatalog.ErasedFolders(0, 0)
                        : Answers.RETURNS_DEFAULTS.answer(invocation));
    }

    private static EvidenceReceipts receipts() {
        return Mockito.mock(
                EvidenceReceipts.class,
                invocation -> invocation.getMethod().getName().equals("withLiveAttempt")
                        ? ((Supplier<?>) invocation.getArgument(1)).get()
                        : Answers.RETURNS_DEFAULTS.answer(invocation));
    }

    private static EvidenceCaptures captures() {
        AutoCloseable released = () -> {};
        return Mockito.mock(
                EvidenceCaptures.class,
                invocation -> invocation.getMethod().getName().equals("finishCapture")
                        ? released
                        : Answers.RETURNS_DEFAULTS.answer(invocation));
    }

    @TempDir
    Path root;

    private final ReviewJobRepository jobs = mock(ReviewJobRepository.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-09-11T12:00:00Z"), ZoneOffset.UTC);

    private EvidenceFileReads reads(JobEvidenceFiles files) {
        return new EvidenceFileReads(files, new FabricLayout(root.toString()), jobs);
    }

    private Optional<byte[]> read(JobEvidenceFiles files, ReviewJob job, String path, String sha) {
        return reads(files).inspect(job, path, sha, reader -> {
            var output = new StringWriter();
            reader.transferTo(output);
            return output.toString().getBytes(StandardCharsets.UTF_8);
        });
    }

    @Test
    void refusesAnOversizedDiskFolderBeforeCopyingAndReleasesRenderScratch() throws Exception {
        assertThat(JobEvidenceFiles.SEARCH_PROOF_BYTES)
                .isGreaterThanOrEqualTo(SandboxGatewaySessions.WORKSPACE_BYTE_BUDGET);
        Path oversized = root.resolve("oversized");
        try (var output = FileChannel.open(oversized, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            output.position(SandboxGatewaySessions.WORKSPACE_BYTE_BUDGET);
            output.write(ByteBuffer.wrap(new byte[] {0}));
        }
        var released = new AtomicBoolean();
        var inputs = new PreparedEvidence(
                Map.of(), Map.of("context/large.jsonl", oversized), List.of(() -> released.set(true)), null);
        var files = new JobEvidenceFiles(
                new FabricLayout(root.toString()),
                jobs,
                clock,
                personCopies(),
                receipts(),
                captures(),
                mock(AttemptInputs.class));
        assertThatThrownBy(() -> files.prepare(job(), inputs, null))
                .isInstanceOf(WorkspaceBudgetExceededException.class)
                .hasMessageContaining("WORKSPACE_BUDGET_EXCEEDED");
        assertThat(released.get()).isTrue();
        assertThat(root.resolve("jobs")).doesNotExist();
    }

    @Test
    void shouldPreserveATransientDatabaseFailureWhileRecordingInputs() {
        var inputs = mock(AttemptInputs.class);
        var unavailable = new TransientDataAccessResourceException("database unavailable");
        doThrow(unavailable).when(inputs).record(Mockito.any(), Mockito.anyLong(), Mockito.anyInt(), Mockito.anyMap());
        var files = new JobEvidenceFiles(
                new FabricLayout(root.toString()), jobs, clock, personCopies(), receipts(), captures(), inputs);
        assertThatThrownBy(() ->
                        files.prepare(job(), new PreparedEvidence(Map.of("context/item", new byte[] {1}), null), null))
                .isSameAs(unavailable);
    }

    @Test
    void shouldKeepReconcileUnsuccessfulUntilAnExpiredTranscriptCanBeRemoved() throws Exception {
        var layout = new FabricLayout(root.toString());
        var copies = personCopies();
        var inputs = mock(AttemptInputs.class);
        var files = new JobEvidenceFiles(layout, jobs, clock, copies, receipts(), captures(), inputs);
        Path trace = traceOf(layout, job(), 0);
        Files.createDirectories(trace);
        Path record = Files.writeString(trace.resolve("record.json"), "{}");
        Files.setLastModifiedTime(record, FileTime.from(clock.instant().minus(Duration.ofDays(2))));
        Path obstruction = Files.writeString(root.resolve(".person-evidence-locks"), "not a directory");
        var meters = new SimpleMeterRegistry();
        var reconcile = new EvidenceReconciler(files, copies, inputs, clock, meters);

        try {
            reconcile.reconcile();
            assertThat(trace).exists();
            assertThat(meters.get(AgentMetrics.EVIDENCE_RECONCILE_LAST_SUCCESS)
                            .gauge()
                            .value())
                    .isZero();
            assertThat(meters.get(AgentMetrics.EVIDENCE_RECONCILE_FAILURES)
                            .counter()
                            .count())
                    .isEqualTo(1);

            Files.delete(obstruction);
            reconcile.reconcile();
            assertThat(trace).doesNotExist();
            assertThat(meters.get(AgentMetrics.EVIDENCE_RECONCILE_LAST_SUCCESS)
                            .gauge()
                            .value())
                    .isEqualTo((double) clock.instant().getEpochSecond());
        } finally {
            // Micrometer holds a gauge's state by weak reference, and the reconciler owns that state.
            Reference.reachabilityFence(reconcile);
        }
    }

    @Test
    void shouldDeleteCommittedAdmissionWhileTheRuntimeIsStillRunning() {
        var files = new JobEvidenceFiles(
                new FabricLayout(root.toString()),
                jobs,
                clock,
                personCopies(),
                receipts(),
                captures(),
                mock(AttemptInputs.class));
        var job = job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        when(jobs.findByIdAndWorkspaceId(job.getId(), 1L)).thenReturn(Optional.of(job));
        byte[] bytes = "verified quote".getBytes(StandardCharsets.UTF_8);
        String sha = ProvenanceDigest.sha256Hex(bytes);
        var identity = new AdmissionIdentity(job.getId(), 1L, 0, LEASE);
        try (var prepared = PreparedJobInputsFixtures.prepare(
                files, job, PreparedJobInputsFixtures.filesOnly(Map.of("context/quote", bytes)))) {
            assertThat(PreparedJobInputsFixtures.files(prepared)).containsKey("context/quote");
            files.discardAdmittedAttempt(identity);
            assertThat(read(files, job, "context/quote", sha)).contains(bytes);

            job.setAdmissionAttempt(job.getAttempt());
            job.setAdmissionDigest("a".repeat(64));
            files.discardAdmittedAttempt(new AdmissionIdentity(job.getId(), 1L, 1, LEASE));
            assertThat(read(files, job, "context/quote", sha)).contains(bytes);
            files.discardAdmittedAttempt(identity);
            assertThat(read(files, job, "context/quote", sha)).isEmpty();
        }
    }

    @Test
    void shouldCleanUnknownAndFinishedFoldersImmediatelyAfterRestartButKeepRunningJobs() {
        var files = new JobEvidenceFiles(
                new FabricLayout(root.toString()),
                jobs,
                clock,
                personCopies(),
                receipts(),
                captures(),
                mock(AttemptInputs.class));
        byte[] bytes = "evidence".getBytes(StandardCharsets.UTF_8);
        String sha = ProvenanceDigest.sha256Hex(bytes);
        var running = job();
        ReviewJobFixtures.withStatus(running, ReviewJobStatus.RUNNING);
        var finished = job();
        ReviewJobFixtures.withStatus(finished, ReviewJobStatus.FAILED);
        var unknown = job();
        when(jobs.findByIdAndWorkspaceId(running.getId(), 1L)).thenReturn(Optional.of(running));
        when(jobs.findByIdAndWorkspaceId(finished.getId(), 1L)).thenReturn(Optional.of(finished));
        try (var active = PreparedJobInputsFixtures.prepare(
                        files, running, PreparedJobInputsFixtures.filesOnly(Map.of("context/quote", bytes)));
                var ended = PreparedJobInputsFixtures.prepare(
                        files, finished, PreparedJobInputsFixtures.filesOnly(Map.of("context/quote", bytes)));
                var orphan = PreparedJobInputsFixtures.prepare(
                        files, unknown, PreparedJobInputsFixtures.filesOnly(Map.of("context/quote", bytes)))) {
            files.cleanAfterRestart();
            assertThat(read(files, running, "context/quote", sha)).contains(bytes);
            assertThat(read(files, finished, "context/quote", sha)).isEmpty();
            assertThat(read(files, unknown, "context/quote", sha)).isEmpty();
            assertThat(PreparedJobInputsFixtures.files(active)).containsKey("context/quote");
            assertThat(ended.filesOnDisk().get("context/quote")).doesNotExist();
            assertThat(orphan.filesOnDisk().get("context/quote")).doesNotExist();
        }
    }

    @Test
    void shouldHandAStagedPracticeProgramOnAsAFileOnDisk() {
        // SandboxSpec reads this map to give a review its program side.
        String program = SandboxLayout.PRACTICE_SCRIPT_PRACTICES_PREFIX + "a-practice.ts";
        var files = new JobEvidenceFiles(
                new FabricLayout(root.resolve("evidence").toString()),
                jobs,
                clock,
                personCopies(),
                receipts(),
                captures(),
                mock(AttemptInputs.class));
        var inputs = PreparedJobInputsFixtures.inputs(
                new PreparedEvidence(
                        Map.of(program, "export default {};".getBytes(StandardCharsets.UTF_8)),
                        Map.of(),
                        List.of(),
                        null,
                        List.of()),
                null);

        try (var captured = PreparedJobInputsFixtures.prepare(files, job(), inputs)) {
            assertThat(captured.filesOnDisk()).containsKey(program);
        }
    }

    @Test
    void shouldCopyDirectoryInputsWithoutExpandingTheirFileMap() throws Exception {
        Path checkout = Files.createDirectories(root.resolve("checkout"));
        Path git = Files.createDirectories(checkout.resolve(".git"));
        Path head = Files.writeString(git.resolve("HEAD"), "a".repeat(40) + "\n");
        Path script = Files.writeString(checkout.resolve("run.sh"), "echo source\n");
        Files.setPosixFilePermissions(
                script, Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_EXECUTE));
        var files = new JobEvidenceFiles(
                new FabricLayout(root.resolve("evidence").toString()),
                jobs,
                clock,
                personCopies(),
                receipts(),
                captures(),
                mock(AttemptInputs.class));
        var inputs = PreparedJobInputsFixtures.inputs(
                new PreparedEvidence(
                        Map.of(),
                        Map.of("repo/.git/HEAD", head),
                        List.of(),
                        null,
                        List.of(new EvidenceDirectory("repo/", checkout))),
                null);
        try (var captured = PreparedJobInputsFixtures.prepare(files, job(), inputs)) {
            assertThat(captured.filesOnDisk()).hasSize(1);
            assertThat(captured.directories()).hasSize(1);
            Path canonical = captured.directories().getFirst().source();
            assertThat(captured.filesOnDisk().get("repo/.git/HEAD")).isEqualTo(canonical.resolve(".git/HEAD"));
            assertThat(Files.readString(canonical.resolve("run.sh"))).isEqualTo("echo source\n");
            assertThat(Files.getPosixFilePermissions(canonical.resolve("run.sh")))
                    .contains(PosixFilePermission.OWNER_EXECUTE)
                    .doesNotContain(PosixFilePermission.OWNER_WRITE);
            Files.writeString(head, "changed after capture");
            assertThat(Files.readString(canonical.resolve(".git/HEAD"))).isEqualTo("a".repeat(40) + "\n");
        }
    }

    @Test
    void shouldRejectSymlinksInsideDirectoryInputs() throws Exception {
        Path checkout = Files.createDirectories(root.resolve("checkout"));
        Files.createSymbolicLink(checkout.resolve("escape"), root.resolve("outside"));
        var files = new JobEvidenceFiles(
                new FabricLayout(root.resolve("evidence").toString()),
                jobs,
                clock,
                personCopies(),
                receipts(),
                captures(),
                mock(AttemptInputs.class));
        var inputs = PreparedJobInputsFixtures.inputs(
                new PreparedEvidence(
                        Map.of(), Map.of(), List.of(), null, List.of(new EvidenceDirectory("repo/", checkout))),
                null);
        assertThatThrownBy(() -> PreparedJobInputsFixtures.prepare(files, job(), inputs))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldPrepareTheNextAttemptOfAReviewWhoseRefusedAttemptLeftItsEvidence() throws Exception {
        var files = new JobEvidenceFiles(
                new FabricLayout(root.toString()),
                jobs,
                clock,
                personCopies(),
                receipts(),
                captures(),
                mock(AttemptInputs.class));
        var job = job();
        Path source = root.resolve("refused.txt");
        Files.writeString(source, "captured once\n");
        var raw = PreparedJobInputsFixtures.inputs(
                new PreparedEvidence(Map.of(), Map.of("context/refused.txt", source), List.of(), null), null);
        // The sandbox runtime had no room: the attempt ends, and its unadmitted evidence stays for an hour.
        PreparedJobInputsFixtures.prepare(files, job, raw).close();

        // The hold moved the job to the next attempt, so the same worker's next claim prepares a folder of its own.
        RuntimeJobTestData.attempt(job, job.getAttempt() + 1);
        try (var retried = PreparedJobInputsFixtures.prepare(files, job, raw)) {
            assertThat(retried.filesOnDisk().get("context/refused.txt")).hasContent("captured once\n");
        }
    }

    @Test
    void shouldRemoveUnadmittedEvidenceOnceTheOwningHandleClosesAndNoAttemptRuns() throws Exception {
        var files = new JobEvidenceFiles(
                new FabricLayout(root.toString()),
                jobs,
                clock,
                personCopies(),
                receipts(),
                captures(),
                mock(AttemptInputs.class));
        var job = job();
        Path source = root.resolve("source.txt");
        String content = "repeated quote\nwrong line\nrepeated quote\n";
        Files.writeString(source, content);
        String sha = ProvenanceDigest.sha256Hex(content.getBytes(StandardCharsets.UTF_8));
        var raw = PreparedJobInputsFixtures.inputs(
                new PreparedEvidence(Map.of(), Map.of("context/source.txt", source), List.of(), null), null);
        try (var prepared = PreparedJobInputsFixtures.prepare(files, job, raw)) {
            Files.writeString(source, "upstream changed");
            assertThat(read(files, job, "context/source.txt", sha)).contains(content.getBytes(StandardCharsets.UTF_8));
            assertThat(reads(files).containsUtf8AtLines(job, "context/source.txt", sha, "repeated quote", 2, 2))
                    .contains(false);
            assertThat(reads(files).containsUtf8AtLines(job, "context/source.txt", sha, "repeated quote", 3, 3))
                    .contains(true);
            assertThatThrownBy(() -> PreparedJobInputsFixtures.prepare(files, job, raw))
                    .isInstanceOf(IllegalStateException.class);
            RuntimeJobTestData.attempt(job, 1);
            assertThat(read(files, job, "context/source.txt", sha)).isEmpty();
            RuntimeJobTestData.attempt(job, 0);
            assertThat(prepared.filesOnDisk().get("context/source.txt")).hasContent(content);
        }
        assertThat(read(files, job, "context/source.txt", sha)).isEmpty();
    }

    @Test
    void shouldRejectEscapingPathsAndSymbolicLinksDuringPreparation() throws Exception {
        var layout = new FabricLayout(root.toString());
        var files = new JobEvidenceFiles(
                layout, jobs, clock, personCopies(), receipts(), captures(), mock(AttemptInputs.class));
        assertThatThrownBy(() -> PreparedJobInputsFixtures.prepare(
                        files, job(), PreparedJobInputsFixtures.filesOnly(Map.of("../escape", new byte[0]))))
                .isInstanceOf(IllegalStateException.class);
        Path source = root.resolve("source");
        Files.writeString(source, "private");
        Path link = root.resolve("link");
        Files.createSymbolicLink(link, source);
        var raw = PreparedJobInputsFixtures.inputs(
                new PreparedEvidence(Map.of(), Map.of("inputs/source", link), List.of(), null), null);
        assertThatThrownBy(() -> PreparedJobInputsFixtures.prepare(files, job(), raw))
                .isInstanceOf(IllegalStateException.class);
        try (var paths = Files.walk(layout.jobsRoot())) {
            assertThat(paths.filter(path -> path.getFileName().toString().contains(".preparing-")))
                    .as("a failed preparation leaves no staging directory behind")
                    .isEmpty();
        }
    }

    @Test
    void shouldVerifyDigestAfterMatchingAcrossBuffersAndRejectChangedBytes() throws Exception {
        var files = new JobEvidenceFiles(
                new FabricLayout(root.toString()),
                jobs,
                clock,
                personCopies(),
                receipts(),
                captures(),
                mock(AttemptInputs.class));
        var job = job();
        String quote = "é😀\n" + "quoted line\n".repeat(1000);
        byte[] bytes = ("x".repeat(8191) + quote).getBytes(StandardCharsets.UTF_8);
        String sha = ProvenanceDigest.sha256Hex(bytes);
        var prepared = PreparedJobInputsFixtures.prepare(
                files, job, PreparedJobInputsFixtures.filesOnly(Map.of("inputs/source", bytes)));
        try {
            assertThat(reads(files).containsUtf8AtLines(job, "inputs/source", sha, quote, 1, 1001))
                    .contains(true);
            assertThatThrownBy(() -> read(files, job, "inputs/source", "a".repeat(64)))
                    .isInstanceOf(IllegalStateException.class);
        } finally {
            prepared.close();
        }
    }

    @Test
    void shouldPreserveARunningAttemptsFolderAndRemoveItOnceTheJobEnds() {
        var files = new JobEvidenceFiles(
                new FabricLayout(root.toString()),
                jobs,
                clock,
                personCopies(),
                receipts(),
                captures(),
                mock(AttemptInputs.class));
        var job = job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        when(jobs.findByIdAndWorkspaceId(job.getId(), 1L)).thenReturn(Optional.of(job));
        byte[] bytes = "source".getBytes(StandardCharsets.UTF_8);
        String sha = ProvenanceDigest.sha256Hex(bytes);
        var prepared = PreparedJobInputsFixtures.prepare(
                files, job, PreparedJobInputsFixtures.filesOnly(Map.of("inputs/source", bytes)));
        try {
            files.cleanEndedAttempts();
            var later = new JobEvidenceFiles(
                    new FabricLayout(root.toString()),
                    jobs,
                    Clock.offset(clock, Duration.ofHours(2)),
                    personCopies(),
                    receipts(),
                    captures(),
                    mock(AttemptInputs.class));
            later.cleanEndedAttempts();
            assertThat(read(files, job, "inputs/source", sha)).contains(bytes);
            ReviewJobFixtures.withStatus(job, ReviewJobStatus.CANCELLED);
            later.cleanEndedAttempts();
            assertThat(read(files, job, "inputs/source", sha)).isEmpty();
            verify(jobs)
                    .expireCaptureInventory(job.getId(), 1L, job.getAttempt(), Objects.requireNonNull(job.getRunId()));
        } finally {
            prepared.close();
        }
    }

    @Test
    void shouldDeleteAdmittedFinalEvidenceImmediatelyWithoutDeletingAReplacementHandle() {
        var files = new JobEvidenceFiles(
                new FabricLayout(root.toString()),
                jobs,
                clock,
                personCopies(),
                receipts(),
                captures(),
                mock(AttemptInputs.class));
        var job = job();
        job.setAdmissionAttempt(job.getAttempt());
        job.setAdmissionDigest("a".repeat(64));
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.COMPLETED);

        when(jobs.findByIdAndWorkspaceId(job.getId(), 1L)).thenReturn(Optional.of(job));
        byte[] bytes = "source".getBytes(StandardCharsets.UTF_8);
        String sha = ProvenanceDigest.sha256Hex(bytes);
        var first = PreparedJobInputsFixtures.prepare(
                files, job, PreparedJobInputsFixtures.filesOnly(Map.of("inputs/source", bytes)));
        first.close();
        assertThat(read(files, job, "inputs/source", sha)).isEmpty();
        var replacement = PreparedJobInputsFixtures.prepare(
                files, job, PreparedJobInputsFixtures.filesOnly(Map.of("inputs/source", bytes)));
        try {
            first.close();
            assertThat(read(files, job, "inputs/source", sha)).contains(bytes);
        } finally {
            replacement.close();
        }
    }

    @Test
    void shouldCleanTheOrphanedPreparationOfAnEndedJob() throws Exception {
        var layout = new FabricLayout(root.toString());
        var files = new JobEvidenceFiles(
                layout, jobs, clock, personCopies(), receipts(), captures(), mock(AttemptInputs.class));
        var job = job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.FAILED);
        when(jobs.findByIdAndWorkspaceId(job.getId(), 1L)).thenReturn(Optional.of(job));
        Path parent = layout.jobsRoot().resolve("1").resolve(job.getId().toString());
        Files.createDirectories(parent);
        String identity = "0-" + ProvenanceDigest.sha256Hex(LEASE.toString().getBytes(StandardCharsets.UTF_8));
        Path staging = Files.createTempDirectory(parent, "." + identity + ".preparing-");
        Files.writeString(staging.resolve("partial"), "not published");
        files.cleanEndedAttempts();
        assertThat(staging).doesNotExist();
    }

    @Test
    void shouldRemoveTheFolderOfAJobWhoseRowIsGoneInTheNextPass() throws Exception {
        var layout = new FabricLayout(root.toString());
        var files = new JobEvidenceFiles(
                layout, jobs, clock, personCopies(), receipts(), captures(), mock(AttemptInputs.class));
        var job = job();
        Path parent = layout.jobsRoot().resolve("1").resolve(job.getId().toString());
        String identity = "0-" + ProvenanceDigest.sha256Hex(LEASE.toString().getBytes(StandardCharsets.UTF_8));
        Path attempt = Files.createDirectories(parent.resolve(identity));
        Files.writeString(attempt.resolve("record"), "a purged workspace's copy");

        files.cleanEndedAttempts();

        assertThat(attempt)
                .as("no grace: nothing can need the folder of a job without its row")
                .doesNotExist();
    }

    @Test
    void shouldPreserveOwnedGitSnapshotsBeyondTheGracePeriod() throws Exception {
        var layout = new FabricLayout(root.toString());
        var cleaner = new JobEvidenceFiles(
                layout,
                jobs,
                Clock.offset(clock, Duration.ofHours(2)),
                personCopies(),
                receipts(),
                captures(),
                mock(AttemptInputs.class));
        var key = new RepositoryKey(1L, 1L);
        Path source = Files.createDirectories(root.resolve("source"));
        String sha;
        try (Git git = Git.init()
                .setInitialBranch("main")
                .setDirectory(source.toFile())
                .call()) {
            GitTestFixtures.disableSigning(git.getRepository());
            Files.writeString(source.resolve("README.md"), "Repository\n");
            git.add().addFilepattern(".").call();
            sha = git.commit()
                    .setSign(false)
                    .setMessage("Initial commit")
                    .setAuthor("Test", "test@example.com")
                    .setCommitter("Test", "test@example.com")
                    .call()
                    .name();
        }
        var properties = new GitRepositoryProperties(true, 1, 1L << 20, 1L << 40);
        var locks = new GitRepositoryLockManager();
        var transports = GitTransportFixtures.guarded();
        var manager = new GitRepositoryManager(properties, locks, layout, transports, new SimpleMeterRegistry());
        var snapshots =
                new GitTreeSnapshots(manager, properties, locks, layout, transports, GitTransportFixtures.copyFence());
        manager.ensureRepository(key, source.toUri().toString(), null);
        Path staging;
        try (var snapshot = snapshots.readTreeSnapshot(key, sha, sha)) {
            staging = snapshot.stagingDir();
            Files.setLastModifiedTime(staging, FileTime.from(clock.instant()));
            cleaner.cleanEndedAttempts();
            assertThat(staging).isDirectory();
        }
        assertThat(staging).doesNotExist();
        try (var entries = Files.list(root)) {
            assertThat(entries.filter(entry -> entry.getFileName().toString().startsWith(EvidenceSpool.PREFIX)))
                    .isEmpty();
        }
    }

    @Test
    void shouldSweepAbandonedGitSnapshotsWithoutWaitingForTheRetentionGrace() throws Exception {
        var layout = new FabricLayout(root.toString());
        Path snapshot = Files.createDirectories(layout.root().resolve("git-snapshot-abandoned"));
        Files.writeString(snapshot.resolve("README.md"), "left behind");
        Path unrelated = Files.createDirectories(layout.root().resolve("repositories"));
        for (Path entry : List.of(snapshot, unrelated)) {
            Files.setLastModifiedTime(entry, FileTime.from(clock.instant()));
        }

        new JobEvidenceFiles(layout, jobs, clock, personCopies(), receipts(), captures(), mock(AttemptInputs.class))
                .cleanEndedAttempts();
        assertThat(snapshot).doesNotExist();
        assertThat(unrelated).as("only the Git spool is swept").exists();
    }

    @Test
    void shouldVerifyDecodableLinesWhenAnotherLineIsNotUtf8() {
        var files = new JobEvidenceFiles(
                new FabricLayout(root.toString()),
                jobs,
                clock,
                personCopies(),
                receipts(),
                captures(),
                mock(AttemptInputs.class));
        var job = job();
        byte[] bytes = concat(
                "caf".getBytes(StandardCharsets.UTF_8),
                new byte[] {(byte) 0xe9, '\n'},
                "clean line\n".getBytes(StandardCharsets.UTF_8));
        String sha = ProvenanceDigest.sha256Hex(bytes);
        var prepared = PreparedJobInputsFixtures.prepare(
                files, job, PreparedJobInputsFixtures.filesOnly(Map.of("inputs/source", bytes)));
        try {
            assertThat(reads(files).containsUtf8AtLines(job, "inputs/source", sha, "clean line", 2, 2))
                    .contains(true);
            assertThat(reads(files).containsUtf8AtLines(job, "inputs/source", sha, "caf\uFFFD", 1, 1))
                    .as("a replacement character is not the byte that was there")
                    .contains(false);
            assertThat(read(files, job, "inputs/source", sha))
                    .as("the digest is over the raw bytes, however they decode")
                    .isPresent();
        } finally {
            prepared.close();
        }
    }

    private static byte[] concat(byte[]... parts) {
        var out = new ByteArrayOutputStream();
        for (byte[] part : parts) out.writeBytes(part);
        return out.toByteArray();
    }

    @Test
    void shouldRemoveEndedAttemptsWithoutServerScheduling() {
        var layout = new FabricLayout(root.toString());
        var preparing = new JobEvidenceFiles(
                layout, jobs, clock, personCopies(), receipts(), captures(), mock(AttemptInputs.class));
        byte[] bytes = "evidence".getBytes(StandardCharsets.UTF_8);
        String sha = ProvenanceDigest.sha256Hex(bytes);
        var ended = endedAttempt(preparing, bytes);
        var running = job();
        ReviewJobFixtures.withStatus(running, ReviewJobStatus.RUNNING);
        when(jobs.findByIdAndWorkspaceId(running.getId(), 1L)).thenReturn(Optional.of(running));
        var later = new JobEvidenceFiles(
                layout,
                jobs,
                Clock.offset(clock, Duration.ofHours(1)),
                personCopies(),
                receipts(),
                captures(),
                mock(AttemptInputs.class));
        try (var active = PreparedJobInputsFixtures.prepare(
                preparing, running, PreparedJobInputsFixtures.filesOnly(Map.of("context/quote", bytes)))) {
            // The runner publishes no ApplicationReadyEvent, so only the periodic sweep can remove a folder.
            maintenance(later, personCopies()).run(context -> {
                assertThat(context).hasNotFailed();
                await().atMost(Duration.ofSeconds(3))
                        .untilAsserted(() -> assertThat(read(preparing, ended, "context/quote", sha))
                                .isEmpty());
                assertThat(read(preparing, running, "context/quote", sha)).contains(bytes);
                assertThat(PreparedJobInputsFixtures.files(active)).containsKey("context/quote");
            });
        }
    }

    @Test
    void shouldScheduleEachMaintenanceTaskOnceWithTheServerRoleAndCancelItOnClose() {
        var files = new JobEvidenceFiles(
                new FabricLayout(root.toString()),
                jobs,
                clock,
                personCopies(),
                receipts(),
                captures(),
                mock(AttemptInputs.class));
        var tasks = new ArrayList<ScheduledTask>();
        maintenance(files, personCopies())
                .withPropertyValues("hephaestus.runtime.server.enabled=true")
                .run(context -> context.getBeansOfType(ScheduledTaskHolder.class)
                        .values()
                        .forEach(holder -> tasks.addAll(holder.getScheduledTasks())));
        assertThat(tasks)
                .hasSize(1)
                .allSatisfy(task -> assertThat(task.nextExecution()).isNull());
    }

    @ParameterizedTest
    @ValueSource(strings = {"hephaestus.runtime.server.enabled=false", "hephaestus.background-work.enabled=false"})
    void shouldNotMaintainEvidenceWithoutTheServerRoleOrWithoutBackgroundWork(String setting) {
        var layout = new FabricLayout(root.toString());
        byte[] bytes = "evidence".getBytes(StandardCharsets.UTF_8);
        var preparing = new JobEvidenceFiles(
                layout, jobs, clock, personCopies(), receipts(), captures(), mock(AttemptInputs.class));
        var ended = endedAttempt(preparing, bytes);
        var personCopies = personCopies();
        var later = new JobEvidenceFiles(
                layout,
                jobs,
                Clock.offset(clock, Duration.ofHours(1)),
                personCopies,
                receipts(),
                captures(),
                mock(AttemptInputs.class));
        maintenance(later, personCopies).withPropertyValues(setting).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBeansOfType(ScheduledTaskHolder.class).values().stream()
                            .flatMap(holder -> holder.getScheduledTasks().stream()))
                    .isEmpty();
        });
        assertThat(read(preparing, ended, "context/quote", ProvenanceDigest.sha256Hex(bytes)))
                .contains(bytes);
        verify(personCopies, never()).removeErasedFolders();
    }

    private static ApplicationContextRunner maintenance(
            JobEvidenceFiles files, EvidenceFolderPersonDataCatalog personCopies) {
        return new ApplicationContextRunner()
                .withPropertyValues("spring.profiles.active=default")
                .withUserConfiguration(JobEvidenceMaintenanceConfiguration.class)
                .withBean(JobEvidenceFiles.class, () -> files)
                .withBean(EvidenceFolderPersonDataCatalog.class, () -> personCopies)
                .withBean(
                        EvidenceReconciler.class,
                        () -> new EvidenceReconciler(
                                files,
                                personCopies,
                                mock(AttemptInputs.class),
                                Clock.systemUTC(),
                                new SimpleMeterRegistry()))
                .withBean(EvidenceErasureNotifications.class, () -> mock(EvidenceErasureNotifications.class))
                .withPropertyValues("hephaestus.runtime.server.enabled=true");
    }

    /** An attempt whose job failed after its runtime released the inputs, so only a sweep removes its folder. */
    private ReviewJob endedAttempt(JobEvidenceFiles files, byte[] bytes) {
        var ended = job();
        ReviewJobFixtures.withStatus(ended, ReviewJobStatus.RUNNING);
        when(jobs.findByIdAndWorkspaceId(ended.getId(), 1L)).thenReturn(Optional.of(ended));
        PreparedJobInputsFixtures.prepare(
                        files, ended, PreparedJobInputsFixtures.filesOnly(Map.of("context/quote", bytes)))
                .close();
        ReviewJobFixtures.withStatus(ended, ReviewJobStatus.FAILED);
        assertThat(read(files, ended, "context/quote", ProvenanceDigest.sha256Hex(bytes)))
                .contains(bytes);
        return ended;
    }

    @Test
    void shouldLeaveAnAttemptWhoseJobLeaseIsHeldUntilTheHolderReleasesIt() {
        var layout = new FabricLayout(root.toString());
        byte[] bytes = "evidence".getBytes(StandardCharsets.UTF_8);
        String sha = ProvenanceDigest.sha256Hex(bytes);
        var files = new JobEvidenceFiles(
                layout, jobs, clock, personCopies(), receipts(), captures(), mock(AttemptInputs.class));
        var ended = endedAttempt(files, bytes);
        var later = new JobEvidenceFiles(
                layout,
                jobs,
                Clock.offset(clock, Duration.ofHours(1)),
                personCopies(),
                receipts(),
                captures(),
                mock(AttemptInputs.class));
        var holder =
                EvidenceFolderLease.tryAcquire(layout.root(), 1L, ended.getId()).orElseThrow();
        try (holder) {
            later.cleanAfterRestart();
            later.cleanEndedAttempts();
            assertThat(read(files, ended, "context/quote", sha)).contains(bytes);
            verify(jobs, never()).expireCaptureInventory(ended.getId(), 1L, 0, LEASE);
        }
        later.cleanEndedAttempts();
        assertThat(read(files, ended, "context/quote", sha)).isEmpty();
        verify(jobs).expireCaptureInventory(ended.getId(), 1L, 0, LEASE);
    }

    @Test
    void shouldRemoveAnUnreadFolderUnderTheRuntimesSharedLeaseAndCountOneThatItCannotRemove() {
        var layout = new FabricLayout(root.toString());
        byte[] bytes = "evidence".getBytes(StandardCharsets.UTF_8);
        String sha = ProvenanceDigest.sha256Hex(bytes);
        var files = new JobEvidenceFiles(
                layout, jobs, clock, personCopies(), receipts(), captures(), mock(AttemptInputs.class));
        var ended = endedAttempt(files, bytes);
        var runtime =
                EvidenceFolderLease.tryAcquire(layout.root(), 1L, ended.getId()).orElseThrow();
        try (runtime) {
            // An exclusive holder owns the job's folders: the sweep leaves the folder, and the pass counts it.
            assertThat(files.cleanEndedAttempts()).isEqualTo(1);
            assertThat(read(files, ended, "context/quote", sha)).contains(bytes);
            // A runtime that shares its lease with removals lets the sweep remove what no attempt reads.
            runtime.shareWithRemovals();
            assertThat(files.cleanEndedAttempts()).isZero();
            assertThat(read(files, ended, "context/quote", sha)).isEmpty();
        }
    }

    @Test
    void shouldLeaveAnAttemptToTheSweepThatOwnsItWhenAnotherSweepOverlaps() throws Exception {
        var layout = new FabricLayout(root.toString());
        byte[] bytes = "evidence".getBytes(StandardCharsets.UTF_8);
        String sha = ProvenanceDigest.sha256Hex(bytes);
        var files = new JobEvidenceFiles(
                layout, jobs, clock, personCopies(), receipts(), captures(), mock(AttemptInputs.class));
        var ended = endedAttempt(files, bytes);
        var entered = new CountDownLatch(1);
        var proceed = new CountDownLatch(1);
        var first = new AtomicBoolean(true);
        // The startup sweep stops in its ownership query, which it makes while it holds the job's lease.
        when(jobs.findByIdAndWorkspaceId(ended.getId(), 1L)).thenAnswer(query -> {
            if (first.getAndSet(false)) {
                entered.countDown();
                assertThat(proceed.await(10, TimeUnit.SECONDS)).isTrue();
            }
            return Optional.of(ended);
        });
        var periodic = new JobEvidenceFiles(
                layout,
                jobs,
                Clock.offset(clock, Duration.ofHours(1)),
                personCopies(),
                receipts(),
                captures(),
                mock(AttemptInputs.class));
        try (var pool = Executors.newSingleThreadExecutor()) {
            var startup = pool.submit(() -> {
                files.cleanAfterRestart();
                return null;
            });
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
            periodic.cleanEndedAttempts();
            assertThat(read(files, ended, "context/quote", sha)).contains(bytes);
            verify(jobs, never()).expireCaptureInventory(ended.getId(), 1L, 0, LEASE);
            proceed.countDown();
            startup.get(10, TimeUnit.SECONDS);
        }
        assertThat(read(files, ended, "context/quote", sha)).isEmpty();
        periodic.cleanEndedAttempts();
        verify(jobs, times(1)).expireCaptureInventory(ended.getId(), 1L, 0, LEASE);
    }

    @Test
    void shouldRemoveAnAdmittedAttemptWhileItsRuntimeStillHoldsTheJobLease() {
        var layout = new FabricLayout(root.toString());
        var files = new JobEvidenceFiles(
                layout, jobs, clock, personCopies(), receipts(), captures(), mock(AttemptInputs.class));
        var job = job();
        job.setAdmissionAttempt(job.getAttempt());
        job.setAdmissionDigest("a".repeat(64));
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        when(jobs.findByIdAndWorkspaceId(job.getId(), 1L)).thenReturn(Optional.of(job));
        byte[] bytes = "verified quote".getBytes(StandardCharsets.UTF_8);
        String sha = ProvenanceDigest.sha256Hex(bytes);
        var identity = new AdmissionIdentity(job.getId(), 1L, 0, LEASE);
        var later = new JobEvidenceFiles(
                layout,
                jobs,
                Clock.offset(clock, Duration.ofHours(1)),
                personCopies(),
                receipts(),
                captures(),
                mock(AttemptInputs.class));
        var prepared = PreparedJobInputsFixtures.prepare(
                files, job, PreparedJobInputsFixtures.filesOnly(Map.of("context/quote", bytes)));
        // The runtime's capture lease, held until its inputs are released after the composition.
        var runtime =
                EvidenceFolderLease.tryAcquire(layout.root(), 1L, job.getId()).orElseThrow();
        try (runtime) {

            // Before the capture shares its lease, admission cannot remove through it.
            files.discardAdmittedAttempt(identity);
            assertThat(read(files, job, "context/quote", sha)).contains(bytes);
            runtime.shareWithRemovals();
            // A sweep or an erasure needs the lease exclusively and does not borrow a shared one.
            later.cleanEndedAttempts();
            assertThat(EvidenceFolderLease.tryAcquire(layout.root(), 1L, job.getId()))
                    .isEmpty();
            assertThat(read(files, job, "context/quote", sha)).contains(bytes);
            files.discardAdmittedAttempt(identity);
            assertThat(read(files, job, "context/quote", sha)).isEmpty();
            assertThat(EvidenceFolderLease.tryAcquire(layout.root(), 1L, job.getId()))
                    .isEmpty();
            prepared.close();
        }
        later.cleanEndedAttempts();
        files.discardAdmittedAttempt(identity);
        assertThat(read(files, job, "context/quote", sha)).isEmpty();
        verify(jobs, never()).expireCaptureInventory(job.getId(), 1L, 0, LEASE);
    }

    @Test
    void shouldRemoveAnAdmittedAttemptOnceWhenAdmissionOverlapsItsRetirement() throws Exception {
        var layout = new FabricLayout(root.toString());
        var files = new JobEvidenceFiles(
                layout, jobs, clock, personCopies(), receipts(), captures(), mock(AttemptInputs.class));
        var job = job();
        job.setAdmissionAttempt(job.getAttempt());
        job.setAdmissionDigest("a".repeat(64));
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        byte[] bytes = "verified quote".getBytes(StandardCharsets.UTF_8);
        String sha = ProvenanceDigest.sha256Hex(bytes);
        var prepared = PreparedJobInputsFixtures.prepare(
                files, job, PreparedJobInputsFixtures.filesOnly(Map.of("context/quote", bytes)));

        var entered = new CountDownLatch(1);
        var proceed = new CountDownLatch(1);
        var first = new AtomicBoolean(true);
        // Retirement stops in its ownership query, which it makes under the runtime lease's lock.
        when(jobs.findByIdAndWorkspaceId(job.getId(), 1L)).thenAnswer(query -> {
            if (first.getAndSet(false)) {
                entered.countDown();
                assertThat(proceed.await(10, TimeUnit.SECONDS)).isTrue();
            }
            return Optional.of(job);
        });
        var runtime =
                EvidenceFolderLease.tryAcquire(layout.root(), 1L, job.getId()).orElseThrow();
        try (runtime) {
            runtime.shareWithRemovals();
            var retiring = new Thread(prepared::close);
            retiring.start();
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
            var identity = new AdmissionIdentity(job.getId(), 1L, 0, LEASE);
            var admitting = new Thread(() -> files.discardAdmittedAttempt(identity));
            admitting.start();
            // Waiting for the lease's lock, a ReentrantLock: the thread parks.
            await().atMost(Duration.ofSeconds(5)).until(() -> admitting.getState() == Thread.State.WAITING);
            assertThat(read(files, job, "context/quote", sha)).contains(bytes);
            proceed.countDown();
            retiring.join(10_000);
            admitting.join(10_000);
            assertThat(retiring.isAlive()).isFalse();
            assertThat(admitting.isAlive()).isFalse();
        }
        assertThat(read(files, job, "context/quote", sha)).isEmpty();
        assertThat(layout.jobsRoot().resolve("1").resolve(job.getId().toString()))
                .isEmptyDirectory();
    }

    private static final String IMAGE = "agent@sha256:pinned";

    /**
     * A manifest as a sandbox could forge it: names, paths, arguments and error text in every field, unknown keys,
     * unowned enums, and numbers that are fractional, negative or past any bound.
     */
    private static final String FORGED_MANIFEST = """
        {"schemaVersion":1,"budgetBytes":1,"model":"Jane Roe","sessions":[
          {"file":"people/jane-roe.jsonl","bytes":120,"redacted":"Jane Roe","partialLineDropped":false,
           "omitted":"Jane Roe","error":"Jane Roe <jane@example.com>",
           "summary":{"phase":"practice","practiceVersionId":"9007199254740993","practiceSlug":"jane-roe","entries":6,
             "assistantCalls":1e30,"toolErrors":-1,"compactions":1.5,
             "usage":{"input":100,"output":"Jane Roe","cacheRead":9007199254740993,"cacheWrite":5,"note":"Jane Roe"},
             "stopReasons":{"toolUse":1,"Jane Roe":2},
             "toolCalls":{"read":2,"upsert_problem":3,"remove_problem":1,"read_problem":2,"jane_roe_tool":1,"other":1},
             "modelFailures":{"HTTP_ERROR":1,"RESPONSE_FAILED":2,"Jane Roe":3,"UNKNOWN":-1},
             "lastModelFailureAt":1760000000000,
             "finalModelFailure":{"kind":"HTTP_ERROR","source":"ADAPTER","phase":"Jane Roe","status":503,"at":1.5,
               "error":"Jane Roe <jane@example.com>"},
             "unattributedModelFailures":2,
             "modelCallTiming":{"timedCalls":2,"elapsedMs":1200,"responseMs":-5,"failedElapsedMs":"Jane Roe",
               "note":"Jane Roe"},
             "arguments":{"path":"/workspace/inputs/people/7/person.json"}}},
          {"summary":{"phase":"Jane Roe","finalModelFailure":{"kind":"ABORTED","source":"Jane Roe","phase":"request",
            "status":503},"modelCallTiming":"Jane Roe"}},
          {"summary":{"finalModelFailure":{"kind":"Jane Roe","status":503}}},
          {"summary":{"finalModelFailure":{"kind":"FINISH_REASON_ERROR","phase":"response_body","at":1760000000000,
            "status":503,"error":"Jane Roe"}}}
        ]}
        """;

    /** An upload as the gateway runner sends it: the result, a native session copy and its manifest. */
    private static final Map<String, byte[]> TRACED_UPLOAD = Map.of(
            "result.json", "{\"results\":[]}".getBytes(StandardCharsets.UTF_8),
            "traces/0001.jsonl", "{\"type\":\"session\",\"cwd\":\"Jane Roe\"}\n".getBytes(StandardCharsets.UTF_8),
            "traces/manifest.json", FORGED_MANIFEST.getBytes(StandardCharsets.UTF_8));

    private static Path traceOf(FabricLayout layout, ReviewJob job, int attempt) {
        return layout.jobsRoot()
                .resolve("1")
                .resolve(job.getId().toString())
                .resolve(attempt + "-"
                        + ProvenanceDigest.sha256Hex(LEASE.toString().getBytes(StandardCharsets.UTF_8)) + ".trace");
    }

    /** A job as the executor launches it: RUNNING as attempt 0 of this worker; later changes show in both reads. */
    private ReviewJob launched() {
        var job = job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        when(jobs.findById(job.getId())).thenReturn(Optional.of(job));
        when(jobs.findByIdAndWorkspaceId(job.getId(), 1L)).thenReturn(Optional.of(job));
        return job;
    }

    /** The lease a running attempt holds once its capture published the folder. */
    private static EvidenceFolderLease runtimeLease(FabricLayout layout, ReviewJob job) {
        var lease =
                EvidenceFolderLease.tryAcquire(layout.root(), 1L, job.getId()).orElseThrow();
        lease.shareWithRemovals();
        return lease;
    }

    @ParameterizedTest
    @EnumSource(EvidenceReceipts.TraceCustody.class)
    void shouldKeepTheNativeTranscriptOnlyWhenTheReceiptIndexesEveryCopiedDependency(
            EvidenceReceipts.TraceCustody custody) throws Exception {
        var layout = new FabricLayout(root.toString());
        var copies = receipts();
        var job = launched();
        when(copies.traceCustody(job.getId(), 1L, 0)).thenReturn(custody);
        job.setConfigSnapshot(new JsonMapper().readTree("""
            {"schemaVersion":8,"model":{"upstreamModelId":"Qwen/Qwen3.8-27B"},
             "upstreamModelId":"legacy-root-model"}
            """));
        var files = new JobEvidenceFiles(
                layout, jobs, clock, personCopies(), copies, captures(), mock(AttemptInputs.class));
        var upload = files.bind(job.getId(), 0, IMAGE);
        // Cancelled while it ran: the upload that still arrived is the attempt's.
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.CANCELLED);

        var lease = runtimeLease(layout, job);
        try (lease) {
            upload.accept(TRACED_UPLOAD);
        }

        Path trace = traceOf(layout, job, 0);
        switch (custody) {
            case INDEXED -> {
                assertThat(trace.resolve("0001.jsonl")).hasContent("{\"type\":\"session\",\"cwd\":\"Jane Roe\"}\n");
                var record = new JsonMapper().readTree(Files.readString(trace.resolve("record.json")));
                assertThat(record.path("retention").asString()).isEqualTo("NATIVE_TRANSCRIPT");
                assertThat(record.path("model").asString()).isEqualTo("Qwen/Qwen3.8-27B");
                assertThat(record.has("contentUnavailable")).isFalse();
                assertThat(record.path("attempt").asInt()).isZero();
                assertThat(record.path("image").asString()).isEqualTo(IMAGE);
                assertThat(Instant.parse(record.path("expiresAt").asString()))
                        .isEqualTo(clock.instant().plus(Duration.ofHours(24)));
            }
            case UNINDEXED_DEPENDENCY -> {
                try (var kept = Files.list(trace)) {
                    assertThat(kept.map(path -> path.getFileName().toString()))
                            .as("neither a session's words nor the sandbox's own manifest")
                            .containsExactly("record.json");
                }
                String text = Files.readString(trace.resolve("record.json"));
                // The job id is random hex, so it can itself contain a forged number such as 1e30.
                String outsideJobId = text.replace(job.getId().toString(), "");
                for (String forged : List.of("Jane", "jane", "/workspace", "people/", "1e30", "note", "arguments")) {
                    assertThat(outsideJobId).doesNotContain(forged);
                }
                var record = new JsonMapper().readTree(text);
                assertThat(record.path("retention").asString()).isEqualTo("METADATA_ONLY");
                assertThat(record.path("model").asString()).isEqualTo("Qwen/Qwen3.8-27B");
                assertThat(text).doesNotContain("legacy-root-model");
                assertThat(record.path("contentUnavailable").asString()).isEqualTo("OWNERSHIP_INCOMPLETE");
                assertThat(record.path("sessions"))
                        .as("rebuilt from owned enums, flags, bounded integers and version identifiers only")
                        .isEqualTo(new JsonMapper().readTree("""
                            [{"copied":true,"bytes":120,"partialLineDropped":false,
                              "summary":{"phase":"practice","practiceVersionId":"9007199254740993","entries":6,
                                "usage":{"input":100,"cacheWrite":5},
                                "stopReasons":{"toolUse":1},
                                "toolCalls":{"read":2,"upsert_problem":3,"remove_problem":1,"read_problem":2,"other":1},
                                "modelFailures":{"HTTP_ERROR":1,"RESPONSE_FAILED":2},
                                "lastModelFailureAt":1760000000000,
                                "finalModelFailure":{"kind":"HTTP_ERROR","source":"ADAPTER","status":503},
                                "unattributedModelFailures":2,
                                "modelCallTiming":{"timedCalls":2,"elapsedMs":1200}}},
                             {"copied":false,"summary":{"usage":{},"stopReasons":{},"toolCalls":{},
                                "modelFailures":{},"finalModelFailure":{"kind":"ABORTED","phase":"request"}}},
                             {"copied":false,"summary":{"usage":{},"stopReasons":{},"toolCalls":{},
                                "modelFailures":{}}},
                             {"copied":false,"summary":{"usage":{},"stopReasons":{},"toolCalls":{},"modelFailures":{},
                               "finalModelFailure":{"kind":"FINISH_REASON_ERROR","phase":"response_body","at":1760000000000}}}]
                            """));
            }
            case NOT_HELD ->
                assertThat(trace.getParent())
                        .as("an erased or requested receipt gets nothing, not even a record")
                        .doesNotExist();
        }
        assertThat(job.getStatus()).isEqualTo(ReviewJobStatus.CANCELLED);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"practiceRevisionId\":12}",
                "{\"practiceVersionId\":null}",
                "{\"practiceVersionId\":12}",
                "{\"practiceVersionId\":\"0\"}",
                "{\"practiceVersionId\":\"01\"}",
                "{\"practiceVersionId\":\"-1\"}",
                "{\"practiceVersionId\":\"+1\"}",
                "{\"practiceVersionId\":\"1.5\"}",
                "{\"practiceVersionId\":\"1e3\"}",
                "{\"practiceVersionId\":\" 12\"}",
                "{\"practiceVersionId\":\"12\\n\"}",
                "{\"practiceVersionId\":\"9223372036854775808\"}",
                "{\"practiceVersionId\":\"100000000000000000000\"}",
                "{\"practiceVersionId\":\"Jane Roe\"}"
            })
    void shouldNotKeepAnInvalidOrLegacyVersionAsCurrentTraceMetadata(String summary) throws Exception {
        var record = metadataTrace("{\"sessions\":[{\"summary\":" + summary + "}]}", null);
        var kept = new JsonMapper().readTree(record).path("sessions").path(0).path("summary");
        assertThat(kept.has("practiceVersionId")).isFalse();
        assertThat(kept.has("practiceRevisionId")).isFalse();
        assertThat(record).doesNotContain("Jane", "jane", "people/", "/workspace");
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "9007199254740993", "9223372036854775807"})
    void shouldPreserveTheExactCurrentVersionStringInTraceMetadata(String version) throws Exception {
        var record = metadataTrace("{\"sessions\":[{\"summary\":{\"practiceVersionId\":\"" + version + "\"}}]}", null);
        var kept = new JsonMapper().readTree(record).path("sessions").path(0).path("summary");
        assertThat(kept.path("practiceVersionId").isString()).isTrue();
        assertThat(kept.path("practiceVersionId").asString()).isEqualTo(version);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"{}", "{\"model\":null}", "{\"model\":{}}", "{\"upstreamModelId\":\"legacy-root-model\"}"})
    void shouldLeaveTheTraceModelUnknownWithoutTheSelectedNestedModel(@Nullable String snapshot) throws Exception {
        var record = metadataTrace(FORGED_MANIFEST, snapshot);
        assertThat(new JsonMapper().readTree(record).path("model").isNull()).isTrue();
        assertThat(record).doesNotContain("legacy-root-model", "Jane", "jane");
    }

    private String metadataTrace(String manifest, @Nullable String snapshot) throws Exception {
        var layout = new FabricLayout(root.toString());
        var copies = receipts();
        var job = launched();
        when(copies.traceCustody(job.getId(), 1L, 0)).thenReturn(EvidenceReceipts.TraceCustody.UNINDEXED_DEPENDENCY);
        if (snapshot != null) job.setConfigSnapshot(new JsonMapper().readTree(snapshot));
        var files = new JobEvidenceFiles(
                layout, jobs, clock, personCopies(), copies, captures(), mock(AttemptInputs.class));
        var upload = files.bind(job.getId(), 0, IMAGE);
        var traced = new HashMap<>(TRACED_UPLOAD);
        traced.put("traces/manifest.json", manifest.getBytes(StandardCharsets.UTF_8));
        var lease = runtimeLease(layout, job);
        try (lease) {
            upload.accept(traced);
        }
        Path trace = traceOf(layout, job, 0);
        assertThat(trace.resolve("0001.jsonl")).doesNotExist();
        return Files.readString(trace.resolve("record.json"));
    }

    @Test
    void shouldEnforceTranscriptByteAndMemberLimitsEvenWhenTheSandboxClaimsOtherwise() throws Exception {
        var layout = new FabricLayout(root.toString());
        var copies = receipts();
        var job = launched();
        when(copies.traceCustody(job.getId(), 1L, 0)).thenReturn(EvidenceReceipts.TraceCustody.INDEXED);
        var files = new JobEvidenceFiles(
                layout, jobs, clock, personCopies(), copies, captures(), mock(AttemptInputs.class));
        var upload = files.bind(job.getId(), 0, IMAGE);
        var forged = new HashMap<>(TRACED_UPLOAD);
        forged.put("traces/0001.jsonl", new byte[2 * 1024 * 1024 + 1]);
        var lease = runtimeLease(layout, job);
        try (lease) {
            upload.accept(forged);
        }
        Path trace = traceOf(layout, job, 0);
        assertThat(trace.resolve("0001.jsonl")).doesNotExist();
        var record = new JsonMapper().readTree(Files.readString(trace.resolve("record.json")));
        assertThat(record.path("retention").asString()).isEqualTo("METADATA_ONLY");
        assertThat(record.path("contentUnavailable").asString()).isEqualTo("TRACE_OUTPUT_INVALID");
    }

    @Test
    void shouldNotAttributeADelayedUploadOfAnEarlierAttemptToItsSuccessor() throws Exception {
        var layout = new FabricLayout(root.toString());
        var copies = receipts();
        var job = launched();
        when(copies.traceCustody(eq(job.getId()), eq(1L), anyInt())).thenReturn(EvidenceReceipts.TraceCustody.INDEXED);
        var files = new JobEvidenceFiles(
                layout, jobs, clock, personCopies(), copies, captures(), mock(AttemptInputs.class));
        var earlier = files.bind(job.getId(), 0, IMAGE);
        // Requeued: the successor attempt runs on this worker and holds the job's lease.
        RuntimeJobTestData.attempt(job, 1);
        var successor = files.bind(job.getId(), 1, IMAGE);
        var notLaunched = files.bind(job.getId(), 5, IMAGE);

        var lease = runtimeLease(layout, job);
        try (lease) {
            earlier.accept(TRACED_UPLOAD);
            notLaunched.accept(TRACED_UPLOAD);
            assertThat(layout.jobsRoot())
                    .as("the late upload lands in neither attempt's folder")
                    .doesNotExist();

            successor.accept(TRACED_UPLOAD);
        }
        assertThat(traceOf(layout, job, 1).resolve("0001.jsonl")).exists();
        assertThat(traceOf(layout, job, 0)).doesNotExist();
    }

    @Test
    void shouldKeepATranscriptOnAColdReplicaAndNeverFailTheUpload() throws Exception {
        var layout = new FabricLayout(root.toString());
        var copies = receipts();
        var job = launched();
        when(copies.traceCustody(job.getId(), 1L, 0)).thenReturn(EvidenceReceipts.TraceCustody.INDEXED);
        var files = new JobEvidenceFiles(
                layout, jobs, clock, personCopies(), copies, captures(), mock(AttemptInputs.class));
        var upload = files.bind(job.getId(), 0, IMAGE);

        upload.accept(TRACED_UPLOAD);
        assertThat(traceOf(layout, job, 0).resolve("0001.jsonl")).exists();
        FileUtils.deleteDirectory(traceOf(layout, job, 0).toFile());

        when(copies.traceCustody(job.getId(), 1L, 0)).thenThrow(new IllegalStateException("receipts unavailable"));
        var lease = runtimeLease(layout, job);
        try (lease) {
            upload.accept(TRACED_UPLOAD);
        }
        assertThat(traceOf(layout, job, 0)).doesNotExist();
    }

    @Test
    void shouldKeepATranscriptThroughARestartForADayWhateverTheJobBecame() throws Exception {
        var layout = new FabricLayout(root.toString());
        var copies = receipts();
        var job = launched();
        when(copies.traceCustody(job.getId(), 1L, 0)).thenReturn(EvidenceReceipts.TraceCustody.INDEXED);
        var lease = runtimeLease(layout, job);
        try (lease) {
            new JobEvidenceFiles(layout, jobs, clock, personCopies(), copies, captures(), mock(AttemptInputs.class))
                    .bind(job.getId(), 0, IMAGE)
                    .accept(TRACED_UPLOAD);
        }
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.COMPLETED);
        Path trace = traceOf(layout, job, 0);

        new JobEvidenceFiles(
                        layout,
                        jobs,
                        Clock.offset(clock, Duration.ofHours(23)),
                        personCopies(),
                        copies,
                        captures(),
                        mock(AttemptInputs.class))
                .cleanAfterRestart();
        assertThat(trace.resolve("0001.jsonl")).exists();

        new JobEvidenceFiles(
                        layout,
                        jobs,
                        Clock.offset(clock, Duration.ofHours(24)),
                        personCopies(),
                        copies,
                        captures(),
                        mock(AttemptInputs.class))
                .cleanEndedAttempts();
        assertThat(trace).doesNotExist();
    }

    @Test
    void shouldRemoveRawTranscriptAtTheOriginalOccasionDeadline() throws Exception {
        var layout = new FabricLayout(root.toString());
        var copies = receipts();
        var job = launched();
        var deadline = clock.instant().plus(Duration.ofHours(1));
        job.setCapture(new JsonMapper().createObjectNode().put(JobEvidenceFiles.COPIES_EXPIRE_AT, deadline.toString()));
        when(copies.traceCustody(job.getId(), 1L, 0)).thenReturn(EvidenceReceipts.TraceCustody.INDEXED);
        var lease = runtimeLease(layout, job);
        try (lease) {
            new JobEvidenceFiles(layout, jobs, clock, personCopies(), copies, captures(), mock(AttemptInputs.class))
                    .bind(job.getId(), 0, IMAGE)
                    .accept(TRACED_UPLOAD);
        }
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.COMPLETED);
        Path trace = traceOf(layout, job, 0);
        var record = new JsonMapper().readTree(Files.readString(trace.resolve("record.json")));
        assertThat(record.path("retention").asString()).isEqualTo("NATIVE_TRANSCRIPT");
        assertThat(Instant.parse(record.path("expiresAt").asString())).isEqualTo(deadline);

        new JobEvidenceFiles(
                        layout,
                        jobs,
                        Clock.offset(clock, Duration.ofMinutes(59)),
                        personCopies(),
                        copies,
                        captures(),
                        mock(AttemptInputs.class))
                .cleanAfterRestart();
        assertThat(trace.resolve("0001.jsonl")).exists();
        new JobEvidenceFiles(
                        layout,
                        jobs,
                        Clock.offset(clock, Duration.ofHours(1)),
                        personCopies(),
                        copies,
                        captures(),
                        mock(AttemptInputs.class))
                .cleanEndedAttempts();
        assertThat(trace).doesNotExist();
    }

    @ParameterizedTest
    // Both timestamps are relative to this class's fixed clock; the malformed value must not grant a fresh day.
    @ValueSource(strings = {"2026-09-11T11:59:59Z", "2026-09-11T12:00:00Z", "not-a-date"})
    void shouldKeepNoRawTranscriptWithAnExpiredOrUnreadableOccasionDeadline(String deadline) throws Exception {
        var layout = new FabricLayout(root.toString());
        var copies = receipts();
        var job = launched();
        job.setCapture(new JsonMapper().createObjectNode().put(JobEvidenceFiles.COPIES_EXPIRE_AT, deadline));
        when(copies.traceCustody(job.getId(), 1L, 0)).thenReturn(EvidenceReceipts.TraceCustody.INDEXED);
        var lease = runtimeLease(layout, job);
        try (lease) {
            new JobEvidenceFiles(layout, jobs, clock, personCopies(), copies, captures(), mock(AttemptInputs.class))
                    .bind(job.getId(), 0, IMAGE)
                    .accept(TRACED_UPLOAD);
        }
        Path trace = traceOf(layout, job, 0);
        assertThat(trace.resolve("0001.jsonl")).doesNotExist();
        assertThat(trace.resolve("manifest.json")).doesNotExist();
        var text = Files.readString(trace.resolve("record.json"));
        var record = new JsonMapper().readTree(text);
        assertThat(record.path("retention").asString()).isEqualTo("METADATA_ONLY");
        assertThat(record.path("contentUnavailable").asString()).isEqualTo("OCCASION_EVIDENCE_UNAVAILABLE");
        assertThat(text).doesNotContain("Jane", "jane", "/workspace", "people/");
    }

    private static ReviewJob job() {
        var workspace = new Workspace();
        workspace.setId(1L);
        var job = new ReviewJob();
        job.setId(UUID.randomUUID());
        RuntimeJobTestData.initialize(job, workspace.getId());
        job.setRunId(LEASE);
        return job;
    }
}
