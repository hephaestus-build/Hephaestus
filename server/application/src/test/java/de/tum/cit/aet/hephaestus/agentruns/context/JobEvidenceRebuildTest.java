package de.tum.cit.aet.hephaestus.agentruns.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAiChoices;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceCaptures;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceFolderPersonDataCatalog;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptInputs;
import de.tum.cit.aet.hephaestus.reviews.context.EvidenceFileReads;
import de.tum.cit.aet.hephaestus.reviews.context.EvidenceFolderLease;
import de.tum.cit.aet.hephaestus.reviews.context.JobEvidenceFiles;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWriteGuard;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.work.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.work.spi.CheckoutUnverifiedException;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityBoundary;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityRefusal;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityRefusedException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** A server rebuilds an attempt's folder that another server captured, and never turns its own state into a refusal. */
@Tag("unit")
class JobEvidenceRebuildTest {
    private static final String RECORD = "{\"title\":\"recorded\"}";
    private static final String SHA = ProvenanceDigest.sha256Hex(RECORD.getBytes(StandardCharsets.UTF_8));

    @TempDir
    Path root;

    private final ReviewJobRepository jobs = mock(ReviewJobRepository.class);
    private final EvidenceReceipts copies = mock(EvidenceReceipts.class);
    private final EvidenceCaptures captures = mock(EvidenceCaptures.class);
    private final AttemptInputs inputs = mock(AttemptInputs.class);
    private final ReviewWriteGuard writeGuard = mock(ReviewWriteGuard.class);

    private JobEvidenceFiles files() {
        return new JobEvidenceFiles(
                new FabricLayout(root.toString()),
                jobs,
                Clock.systemUTC(),
                mock(EvidenceFolderPersonDataCatalog.class),
                copies,
                captures,
                inputs);
    }

    private EvidenceFileReads reads(JobEvidenceFiles files) {
        return new EvidenceFileReads(files, new FabricLayout(root.toString()), jobs);
    }

    private AttemptCopyReceipts receipts(JobEvidenceFiles files) {
        return new AttemptCopyReceipts(
                copies,
                captures,
                files,
                new FabricLayout(root.toString()),
                jobs,
                mock(AgentRunAuthority.class),
                writeGuard,
                new TransactionTemplate(mock(PlatformTransactionManager.class)),
                mock(PersonAiChoices.class));
    }

    @Test
    void shouldRebuildTheFolderFromTheRecordedFiles() {
        var job = runningJob();
        when(copies.vouchesForLiveAttempt(job.getId(), job.getWorkspaceId(), job.getAttempt()))
                .thenReturn(true);
        recorded(job);
        var files = files();

        files.ensureAttemptFolder(job, () -> {}, Runnable::run);

        assertThat(reads(files).readText(job, "context/item.json", SHA)).contains(RECORD);
    }

    @Test
    void shouldBuildNothingAndReleaseTheFolderWhenTheRecheckRefusesOnceTheFolderIsHeld() throws Exception {
        var job = runningJob();
        when(copies.vouchesForLiveAttempt(job.getId(), job.getWorkspaceId(), job.getAttempt()))
                .thenReturn(true);
        recorded(job);
        var files = files();
        var refused = new AuthorityRefusedException(new AuthorityRefusal(
                AuthorityBoundary.CONTEXT_READ, AuthorityRefusal.Reason.WORKSPACE_AUTHORITY_NARROWED));

        assertThatThrownBy(() -> files.ensureAttemptFolder(
                        job,
                        () -> {
                            throw refused;
                        },
                        Runnable::run))
                .isSameAs(refused);

        try (var built = Files.walk(root)) {
            // The lease's lock file is the only file the held folder leaves.
            assertThat(built.filter(Files::isRegularFile)
                            .filter(path -> !path.getFileName().toString().endsWith(".lock")))
                    .as("the recheck runs before the rebuild writes anything")
                    .isEmpty();
        }
        files.ensureAttemptFolder(job, () -> {}, Runnable::run);
        assertThat(reads(files).readText(job, "context/item.json", SHA))
                .as("the refused rebuild released the folder and its lock")
                .contains(RECORD);
    }

    @Test
    void shouldReportARebuildDiskFailureAsIoRatherThanAnInvalidCapture() throws Exception {
        var job = runningJob();
        recorded(job);
        when(copies.vouchesForLiveAttempt(job.getId(), job.getWorkspaceId(), job.getAttempt()))
                .thenReturn(true);
        Files.writeString(root.resolve("jobs"), "obstructed volume path");
        assertThatThrownBy(() -> files().ensureAttemptFolder(job, () -> {}, Runnable::run))
                .isInstanceOf(UncheckedIOException.class);
    }

    @Test
    void shouldRebuildOnceWhenTwoThreadsOfThisServerNeedTheFolder() throws Exception {
        var job = runningJob();
        when(copies.vouchesForLiveAttempt(job.getId(), job.getWorkspaceId(), job.getAttempt()))
                .thenReturn(true);
        var listed = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(inputs.list(job)).thenAnswer(invocation -> {
            listed.countDown();
            assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
            return List.of(new AttemptInputs.RecordedFile("context/item.json", SHA, "r--------"));
        });
        when(inputs.content(job, "context/item.json")).thenReturn(RECORD.getBytes(StandardCharsets.UTF_8));
        var files = files();

        var first = CompletableFuture.supplyAsync(() -> {
            files.ensureAttemptFolder(job, () -> {}, Runnable::run);
            return reads(files).readText(job, "context/item.json", SHA);
        });
        assertThat(listed.await(5, TimeUnit.SECONDS)).isTrue();
        var second = CompletableFuture.supplyAsync(() -> {
            files.ensureAttemptFolder(job, () -> {}, Runnable::run);
            return reads(files).readText(job, "context/item.json", SHA);
        });
        release.countDown();

        assertThat(first.get(10, TimeUnit.SECONDS)).contains(RECORD);
        assertThat(second.get(10, TimeUnit.SECONDS))
                .as("the second waits, then finds the folder")
                .contains(RECORD);
        verify(inputs, times(1)).content(job, "context/item.json");
    }

    @Test
    void shouldWaitForAFolderLeaseThatAnotherHolderReleasesInsteadOfRefusing() throws Exception {
        var job = runningJob();
        when(copies.vouchesForLiveAttempt(job.getId(), job.getWorkspaceId(), job.getAttempt()))
                .thenReturn(true);
        recorded(job);
        var held = EvidenceFolderLease.tryAcquire(root, job.getWorkspaceId(), job.getId())
                .orElseThrow();
        var released = CompletableFuture.runAsync(
                () -> held.close(), CompletableFuture.delayedExecutor(300, TimeUnit.MILLISECONDS));
        var files = files();

        files.ensureAttemptFolder(job, () -> {}, Runnable::run);

        assertThat(reads(files).readText(job, "context/item.json", SHA)).contains(RECORD);
        released.get(5, TimeUnit.SECONDS);
    }

    @Test
    void shouldNeverFailARebuildWithAnExceptionThatACoverageCheckReadsAsARefusal() {
        // ReviewOutputService reads IllegalArgumentException and IllegalStateException as inconsistent coverage.
        for (Class<?> failure : List.of(AttemptFolderBusyException.class, CheckoutUnverifiedException.class)) {
            assertThat(IllegalArgumentException.class.isAssignableFrom(failure)).isFalse();
            assertThat(IllegalStateException.class.isAssignableFrom(failure)).isFalse();
        }
    }

    @Test
    void shouldLeaveAnErasureThatCommitsDuringTheRebuildItsOwnReason() {
        var job = runningJob();
        when(copies.vouchesForLiveAttempt(job.getId(), job.getWorkspaceId(), job.getAttempt()))
                .thenReturn(true, false);
        when(inputs.list(job))
                .thenReturn(List.of(new AttemptInputs.RecordedFile("context/item.json", SHA, "r--------")));
        when(inputs.content(job, "context/item.json"))
                .thenThrow(new CheckoutUnverifiedException(
                        CheckoutUnverifiedException.Reason.UNAVAILABLE, "A recorded file is no longer recorded"));

        files().ensureAttemptFolder(job, () -> {}, Runnable::run);

        assertThat(reads(files()).readText(job, "context/item.json", SHA)).isEmpty();
    }

    @Test
    void shouldReportARecordedFileThatDiffersAsACaptureFailure() {
        var job = runningJob();
        when(copies.vouchesForLiveAttempt(job.getId(), job.getWorkspaceId(), job.getAttempt()))
                .thenReturn(true);
        when(inputs.list(job))
                .thenReturn(List.of(new AttemptInputs.RecordedFile("context/item.json", SHA, "r--------")));
        when(inputs.content(job, "context/item.json")).thenReturn("changed".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> files().ensureAttemptFolder(job, () -> {}, Runnable::run))
                .isInstanceOfSatisfying(
                        CheckoutUnverifiedException.class,
                        failure -> assertThat(failure.reason()).isEqualTo(CheckoutUnverifiedException.Reason.MISMATCH));
    }

    @Test
    void shouldReportMissingRecordedFilesOfALiveAttemptAsACaptureFailure() {
        var job = runningJob();
        when(inputs.list(job)).thenReturn(List.of());
        when(copies.vouchesForLiveAttempt(job.getId(), job.getWorkspaceId(), job.getAttempt()))
                .thenReturn(true);

        assertThatThrownBy(() -> files().ensureAttemptFolder(job, () -> {}, Runnable::run))
                .isInstanceOfSatisfying(
                        CheckoutUnverifiedException.class,
                        failure ->
                                assertThat(failure.reason()).isEqualTo(CheckoutUnverifiedException.Reason.UNAVAILABLE));
    }

    @Test
    void shouldBuildNothingForAnErasedCopyOrAnEndedAttempt() {
        var erased = runningJob();
        recorded(erased);
        when(copies.vouchesForLiveAttempt(any(), anyLong(), anyInt())).thenReturn(false);
        files().ensureAttemptFolder(erased, () -> {}, Runnable::run);
        assertThat(reads(files()).readText(erased, "context/item.json", SHA)).isEmpty();

        var ended = runningJob();
        ReviewJobFixtures.withStatus(ended, ReviewJobStatus.FAILED);
        recorded(ended);
        files().ensureAttemptFolder(ended, () -> {}, Runnable::run);
        assertThat(reads(files()).readText(ended, "context/item.json", SHA)).isEmpty();
    }

    @Test
    void shouldRefuseToRebuildInsideATransaction() {
        var job = runningJob();
        when(copies.vouchesForLiveAttempt(job.getId(), job.getWorkspaceId(), job.getAttempt()))
                .thenReturn(true);
        recorded(job);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThatThrownBy(() -> files().ensureAttemptFolder(job, () -> {}, Runnable::run))
                    .isInstanceOf(IllegalStateException.class);
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
        assertThat(root.resolve("jobs")).doesNotExist();
    }

    @Test
    void shouldRebuildForAdmissionOnlyTheRunningAttemptBeforeItIsAdmitted() {
        var job = runningJob();
        when(copies.vouchesForLiveAttempt(job.getId(), job.getWorkspaceId(), job.getAttempt()))
                .thenReturn(true);
        when(jobs.findByIdAndWorkspaceId(job.getId(), job.getWorkspaceId())).thenReturn(Optional.of(job));
        recorded(job);
        var files = files();

        receipts(files)
                .ensureAttemptFolder(new ResultAdmissionService.AdmissionIdentity(
                        job.getId(), job.getWorkspaceId(), job.getAttempt() + 1, job.getRunId()));
        job.setAdmissionAttempt(job.getAttempt());
        job.setAdmissionDigest(SHA);
        receipts(files)
                .ensureAttemptFolder(new ResultAdmissionService.AdmissionIdentity(
                        job.getId(), job.getWorkspaceId(), job.getAttempt(), job.getRunId()));
        assertThat(root.resolve("jobs"))
                .as("a stale or admitted attempt gets no folder")
                .doesNotExist();

        job.setAdmissionAttempt(null);
        job.setAdmissionDigest(null);
        receipts(files)
                .ensureAttemptFolder(new ResultAdmissionService.AdmissionIdentity(
                        job.getId(), job.getWorkspaceId(), job.getAttempt(), job.getRunId()));
        assertThat(reads(files).readText(job, "context/item.json", SHA)).contains(RECORD);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldPublishNoFolderWhenTheSubmittedVersionEnded(boolean beforeTheRebuild) throws Exception {
        var job = runningJob();
        when(copies.vouchesForLiveAttempt(job.getId(), job.getWorkspaceId(), job.getAttempt()))
                .thenReturn(true);
        when(jobs.findByIdAndWorkspaceId(job.getId(), job.getWorkspaceId())).thenReturn(Optional.of(job));
        recorded(job);
        // Ended already, or by the time the built folder would be published.
        when(writeGuard.versionEnded(job.getWorkspaceId(), job.getReviewId())).thenReturn(beforeTheRebuild);
        when(writeGuard.holdsEndedVersion(job.getWorkspaceId(), job.getReviewId()))
                .thenReturn(true);
        var files = files();

        receipts(files)
                .ensureAttemptFolder(new ResultAdmissionService.AdmissionIdentity(
                        job.getId(), job.getWorkspaceId(), job.getAttempt(), job.getRunId()));

        verify(inputs, times(beforeTheRebuild ? 0 : 1)).content(job, "context/item.json");
        try (var built = Files.walk(root)) {
            // The lease's lock file may stay; neither the folder nor its staging copy does.
            assertThat(built.filter(Files::isRegularFile)
                            .filter(path -> !path.getFileName().toString().endsWith(".lock")))
                    .isEmpty();
        }
    }

    @Test
    void shouldAnswerRetryablyWhenAdmissionFindsTheFolderGoneAndNeverRebuildIt() {
        var job = runningJob();
        when(copies.vouchesForLiveAttempt(job.getId(), job.getWorkspaceId(), job.getAttempt()))
                .thenReturn(true);
        when(jobs.findByIdAndWorkspaceId(job.getId(), job.getWorkspaceId())).thenReturn(Optional.of(job));
        recorded(job);
        var identity = new ResultAdmissionService.AdmissionIdentity(
                job.getId(), job.getWorkspaceId(), job.getAttempt(), job.getRunId());

        assertThatThrownBy(() -> reads(files()).readText(job, "context/item.json", SHA))
                .isInstanceOf(AttemptFolderBusyException.class);
        assertThatThrownBy(() -> reads(files()).verificationDirectory(job))
                .isInstanceOf(AttemptFolderBusyException.class);
        assertThatThrownBy(() -> reads(files()).originalCompositionInputs(identity))
                .as("never an empty basis, which admission refuses as a conflict")
                .isInstanceOf(AttemptFolderBusyException.class);
        assertThat(root.resolve("jobs")).doesNotExist();
    }

    private void recorded(ReviewJob job) {
        when(inputs.list(job))
                .thenReturn(List.of(new AttemptInputs.RecordedFile("context/item.json", SHA, "r--------")));
        when(inputs.content(job, "context/item.json")).thenReturn(RECORD.getBytes(StandardCharsets.UTF_8));
    }

    private static ReviewJob runningJob() {
        var job = new ReviewJob();
        job.setId(UUID.randomUUID());
        RuntimeJobTestData.initialize(job, 1L);
        job.setRunId(UUID.randomUUID());
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        var capture = JsonMapper.builder().build().createObjectNode();
        capture.putArray("directories");
        job.setCapture(capture);
        return job;
    }
}
