package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.awaitility.Awaitility.await;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account.AppRole;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.agentruns.context.HistoryCopy;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceCaptures;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceFolderPersonDataCatalog;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceFolderPersonDataCatalog.ErasedFolders;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceReceipts;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceReceipts.CopyUnavailableException;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceReceipts.OriginalCopy;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptInputs;
import de.tum.cit.aet.hephaestus.reviews.context.CapturedCopies;
import de.tum.cit.aet.hephaestus.reviews.context.EvidenceFolderLease;
import de.tum.cit.aet.hephaestus.reviews.context.JobEvidenceFiles;
import de.tum.cit.aet.hephaestus.reviews.context.ReviewAttemptCustody;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.PreparedJobInputs;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.ReviewSourceNotReadyException;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobLifecycleService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.job.SandboxGatewaySessions;
import de.tum.cit.aet.hephaestus.reviews.job.SandboxWorkspaceManager.InputArchive;
import de.tum.cit.aet.hephaestus.reviews.result.UnattributedResults;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.context.PreparedEvidence;
import de.tum.cit.aet.hephaestus.work.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.spi.RecordedScmWork;
import de.tum.cit.aet.hephaestus.workspaces.PracticeModelTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.commons.io.FileUtils;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class EvidenceFolderAccountErasureIntegrationTest extends BaseIntegrationTest {

    private final AtomicLong sourceIds = new AtomicLong();

    /** A server of this test alone, so that no other test has a receipt with its people. */
    private final String writersOrigin = "https://writers-" + UUID.randomUUID() + ".example";

    @Autowired
    private PracticeModelTestFixtures modelFixtures;

    @TempDir
    Path root;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private NamedParameterJdbcTemplate namedJdbc;

    @Autowired
    private RecordedScmWork recordedWork;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ReviewJobRepository jobs;

    @Autowired
    private UserRepository users;

    @Autowired
    private PersonDataCopyFence fence;

    @Autowired
    private ObjectProvider<ReviewJobLifecycleService> lifecycles;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private PersonDataRequestRepository requests;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private AgentRuns runs;

    /** One server's evidence receipts: their erasure, their reads and their captures. */
    private record Evidence(
            EvidenceFolderPersonDataCatalog catalog, EvidenceReceipts receipts, EvidenceCaptures captures) {}

    private Evidence evidence(Path store, PersonDataCopyRecorder recorder) {
        return evidence(store, recorder, fence);
    }

    private Evidence evidence(Path store, PersonDataCopyRecorder recorder, PersonDataCopyFence captureFence) {
        return evidence(store, recorder, captureFence, new DefaultListableBeanFactory());
    }

    /** @param runtime what this server's agent runtime holds: its sandboxes, its archives and its held inputs */
    private Evidence evidence(
            Path store,
            PersonDataCopyRecorder recorder,
            PersonDataCopyFence captureFence,
            DefaultListableBeanFactory runtime) {
        var layout = new FabricLayout(store.toString());
        var receipts = new EvidenceReceipts(layout, jdbc, mapper, captureFence);
        return new Evidence(
                new EvidenceFolderPersonDataCatalog(
                        layout,
                        jdbc,
                        namedJdbc,
                        mapper,
                        recordedWork,
                        runtime.getBeanProvider(ReviewAttemptCustody.class),
                        runtime.getBeanProvider(AgentSandboxes.class),
                        runtime.getBeanProvider(SandboxGatewaySessions.class),
                        lifecycles,
                        new DefaultListableBeanFactory().getBeanProvider(UnattributedResults.class)),
                receipts,
                new EvidenceCaptures(
                        layout,
                        jdbc,
                        mapper,
                        recorder,
                        captureFence,
                        receipts,
                        runtime.getBeanProvider(AgentSandboxes.class),
                        new TransactionTemplate(transactions),
                        runs));
    }

    private Evidence failingCloseEvidence(RuntimeException provenanceFailure, RuntimeException admissionFailure) {
        var nativeRecorder = new ExactPersonDataCopyRecorder();
        var nativeCapture = nativeRecorder.begin();
        var capture = mock(PersonDataCopyRecorder.Capture.class, delegatesTo(nativeCapture));
        doAnswer(invocation -> {
                    nativeCapture.close();
                    throw provenanceFailure;
                })
                .when(capture)
                .close();
        var recorder = mock(PersonDataCopyRecorder.class);
        when(recorder.begin()).thenReturn(capture).thenAnswer(invocation -> nativeRecorder.begin());
        var nativeAdmission = fence.capture();
        var admission = mock(PersonDataCopyFence.Lease.class, delegatesTo(nativeAdmission));
        doAnswer(invocation -> {
                    nativeAdmission.close();
                    throw admissionFailure;
                })
                .when(admission)
                .close();
        var captureFence = mock(PersonDataCopyFence.class);
        when(captureFence.capture()).thenReturn(admission).thenAnswer(invocation -> fence.capture());
        return evidence(root, recorder, captureFence);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepProgressDurableWithoutRewritingUnchangedCopies(boolean finish) throws Exception {
        databaseTestUtils.cleanDatabase();
        var job = job("unchanged-copy-progress");
        var source = jobIn(workspaces.findById(job.getWorkspaceId()).orElseThrow());
        var inherited = new PersonCopyIdentity("GITLAB", "https://copy-progress.example", "43", null);
        receipt(
                source,
                "READY",
                Map.of(
                        "attempt",
                        0,
                        "identities",
                        List.of(inherited),
                        "repositories",
                        List.of(19L),
                        "copiedJobs",
                        List.of(),
                        "dependencies",
                        "COMPLETE"));
        var recorder = new ExactPersonDataCopyRecorder();
        var evidence = evidence(root, recorder);
        evidence.captures().beginCapture(job);
        try {
            String initial = progressVersion(job);
            var direct = new PersonCopyIdentity("GITLAB", "https://copy-progress.example", "42", null);
            recorder.recordIdentity(direct);
            String identified = progressVersion(job);
            assertThat(identified).isNotEqualTo(initial);
            assertThat(identities(job)).containsExactly("https://copy-progress.example#42");
            recorder.recordRepository(17L);
            String indexed = progressVersion(job);
            assertThat(indexed).isNotEqualTo(identified);
            assertThat(payload(job).path("repositories").get(0).asLong()).isEqualTo(17L);
            var copied = new ArrayList<UUID>();
            copied.add(source.getId());
            for (int index = 0; index < 32; index++) copied.add(UUID.randomUUID());
            copied.forEach(recorder::recordCopiedJob);
            assertThat(progressVersion(job)).isEqualTo(indexed);
            assertThat(payload(job).has("copiedJobs")).isFalse();
            if (finish) {
                try (var lease = evidence.captures().finishCapture(job, CapturedCopies.noFiles())) {
                    assertThat(lease).isNotNull();
                }
            } else {
                evidence.captures().abortCapture(job);
            }
            assertThat(identities(job))
                    .containsExactlyInAnyOrder("https://copy-progress.example#42", "https://copy-progress.example#43");
            var finalPayload = payload(job);
            assertThat(finalPayload.path("dependencies").asString()).isEqualTo("UNKNOWN");
            assertThat(List.of(mapper.convertValue(finalPayload.path("copiedJobs"), UUID[].class)))
                    .containsExactlyElementsOf(copied.stream().sorted().toList());
            assertThat(List.of(mapper.convertValue(finalPayload.path("repositories"), Long[].class)))
                    .containsExactly(17L, 19L);
        } finally {
            evidence.captures().abortCapture(job);
        }
    }

    /**
     * The receipt names who wrote what the capture copied, apart from who is only named and from the people of the
     * copied history. The latest capture up to the attempt answers.
     */
    @Test
    void shouldNameTheWritersOfTheLatestCaptureApartFromTheOtherPeopleOfItsReceipt() throws Exception {
        var job = job("capture-writers");
        RuntimeJobTestData.reclaim(jdbc, job);
        var writer = writer("42");
        var named = writer("43");
        var quoted = writer("44");
        var source = legacyCopy(workspaces.findById(job.getWorkspaceId()).orElseThrow(), quoted);
        var recorder = new ExactPersonDataCopyRecorder();
        var evidence = evidence(root, recorder);
        receipt(job, "READY", Map.of("attempt", 0, "identities", List.of(named), "writers", List.of(named)));
        evidence.captures().beginCapture(job);
        recorder.recordIdentity(named);
        recorder.recordWriter(writer);
        recorder.recordCopiedJob(source.getId());
        try (var lease = evidence.captures().finishCapture(job, CapturedCopies.noFiles())) {
            assertThat(lease).isNotNull();
        }

        assertThat(evidence.receipts().writers(job.getId(), job.getWorkspaceId(), 1))
                .containsExactly(writer);
        assertThat(evidence.receipts().writers(job.getId(), job.getWorkspaceId(), 4))
                .containsExactly(writer);
        assertThat(evidence.receipts().writers(job.getId(), job.getWorkspaceId(), 0))
                .containsExactly(named);
        assertThat(evidence.receipts().writers(job.getId(), job.getWorkspaceId() + 1, 1))
                .isEmpty();
        assertThat(jdbc.queryForObject(
                        "SELECT jsonb_array_length(payload->'identities') FROM person_evidence_copy"
                                + " WHERE job_id=? AND payload->>'attempt'='1'",
                        Integer.class,
                        job.getId()))
                .isEqualTo(3);
    }

    /** One source refuses its capture, and the attempt captures the others again. */
    @Test
    void shouldVouchForTheSecondCaptureOfAnAttemptAndFindThePeopleOfItsRefusedOne() throws Exception {
        var job = job("captured-again");
        var recorder = new ExactPersonDataCopyRecorder();
        var evidence = evidence(root, recorder);
        evidence.captures().beginCapture(job);
        recorder.recordWriter(writer("51"));
        evidence.captures().abortCapture(job);
        assertThat(evidence.receipts().hasAttemptCapture(job)).isTrue();
        assertThat(evidence.receipts().completeReceipt(job.getId(), job.getWorkspaceId(), job.getAttempt()))
                .as("the refused capture is no copy that a result was read under")
                .isEmpty();

        UUID copy = evidence.captures().beginCapture(job);
        recorder.recordWriter(writer("52"));
        try (var lease = evidence.captures().finishCapture(job, CapturedCopies.noFiles())) {
            assertThat(lease).isNotNull();
        }

        assertThat(evidence.receipts().vouchesForLiveAttempt(job.getId(), job.getWorkspaceId(), job.getAttempt()))
                .isTrue();
        assertThat(evidence.receipts().completeReceipt(job.getId(), job.getWorkspaceId(), job.getAttempt()))
                .contains(copy);
        assertThat(evidence.receipts().writers(job.getId(), job.getWorkspaceId(), job.getAttempt()))
                .containsExactly(writer("52"));
        assertThat(jdbc.queryForList(
                        "SELECT p->>'subject' FROM person_evidence_copy c, jsonb_array_elements(c.payload->'identities') p"
                                + " WHERE c.job_id=? AND c.state='READY'",
                        String.class,
                        job.getId()))
                .as("an erasure selects a receipt by the people whom it names")
                .containsExactlyInAnyOrder("51", "52");
    }

    /** A receipt that marks no writers counts each of its people as one. */
    @Test
    void shouldTakeEachPersonOfAReceiptWithoutAMarkAsAWriter() {
        var job = legacyCopy(
                workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("unmarked-writers")), writer("42"));
        var receipts = evidence(root, new ExactPersonDataCopyRecorder()).receipts();

        assertThat(receipts.writers(job.getId(), job.getWorkspaceId(), 0)).containsExactly(writer("42"));
    }

    /** A seal takes over practices that earlier attempts staged, so its receipt names the writers of those captures too. */
    @Test
    void shouldAdoptTheWritersOfTheCapturesThatASealTakesOver() {
        var job = job("adopted-writers");
        int sealing = job.getAttempt() + 2;
        UUID unmarked = receipt(
                job, "READY", Map.of("attempt", job.getAttempt(), "identities", List.of(writer("41"), writer("42"))));
        receipt(
                job,
                "READY",
                Map.of(
                        "attempt",
                        job.getAttempt() + 1,
                        "identities",
                        List.of(writer("49")),
                        "writers",
                        List.of(writer("49"))));
        UUID sealed = receipt(
                job,
                "READY",
                Map.of(
                        "attempt",
                        sealing,
                        "identities",
                        List.of(writer("42"), writer("43"), writer("44")),
                        "writers",
                        List.of(writer("42"), writer("43"))));
        var evidence = evidence(root, new ExactPersonDataCopyRecorder());

        // The attempt that seals never finished its own capture, so later calls read the receipt before it.
        receipt(job, "CAPTURING", Map.of("attempt", sealing + 1, "identities", List.of()));
        evidence.captures().adoptWriters(job.getId(), job.getWorkspaceId(), sealing + 1, List.of(sealed, unmarked));

        assertThat(evidence.receipts().writers(job.getId(), job.getWorkspaceId(), sealing + 1))
                .containsExactlyInAnyOrder(writer("41"), writer("42"), writer("43"));
        assertThat(evidence.receipts().writers(job.getId(), job.getWorkspaceId(), sealing - 1))
                .containsExactly(writer("49"));
    }

    /** A seal can name a person only as a writer, so their erasure must find that receipt too. */
    @Test
    void shouldEmptyAReceiptThatNamesThePersonOnlyAsAWriter() {
        var provider = providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, writersOrigin));
        UUID sealed = receipt(
                job("erased-writer"),
                "READY",
                Map.of("attempt", 0, "identities", List.of(writer("42")), "writers", List.of(writer("41"))));
        var store = evidence(root, new ExactPersonDataCopyRecorder())
                .catalog()
                .contributors()
                .getFirst();
        var person = new PersonScope(
                null, List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "41", null)), List.of());

        var selected = store.select(person);
        store.prepareErasure(selected, person);

        assertThat(store.erase(selected, person)).isEqualTo(1);
        assertThat(receiptRow(sealed)).isEqualTo("ERASED {}");
    }

    private PersonCopyIdentity writer(String subject) {
        return new PersonCopyIdentity("GITLAB", writersOrigin, subject, null);
    }

    @Test
    void shouldRefuseUnchangedProgressWhenCaptureOwnershipWasRevoked() {
        databaseTestUtils.cleanDatabase();
        var job = job("revoked-copy-progress");
        var recorder = new ExactPersonDataCopyRecorder();
        var evidence = evidence(root, recorder);
        evidence.captures().beginCapture(job);
        try {
            jdbc.update("UPDATE person_evidence_copy SET state='ERASED' WHERE job_id=?", job.getId());
            assertThatThrownBy(() -> recorder.recordCopiedJob(UUID.randomUUID()))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Evidence capture ownership changed");
            assertThat(payload(job).path("identities").isEmpty()).isTrue();
        } finally {
            assertThatThrownBy(() -> evidence.captures().abortCapture(job))
                    .hasMessage("Evidence capture ownership changed");
        }
    }

    private String progressVersion(ReviewJob job) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT xmin::text FROM person_evidence_copy WHERE job_id=?", String.class, job.getId()));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldReleaseCaptureAndUntransferredFolderWhenCloseFails(boolean finish) throws Exception {
        databaseTestUtils.cleanDatabase();
        var job = job("close-failure");
        var provenanceFailure = new IllegalStateException("provenance close failed");
        var admissionFailure = new IllegalStateException("admission close failed");
        var evidence = failingCloseEvidence(provenanceFailure, admissionFailure);
        evidence.captures().beginCapture(job);
        var failure = Objects.requireNonNull(catchThrowable(() -> {
            if (finish) evidence.captures().finishCapture(job, CapturedCopies.noFiles());
            else evidence.captures().abortCapture(job);
        }));
        assertThat(failure).isSameAs(provenanceFailure);
        assertThat(failure.getSuppressed()).containsExactly(admissionFailure);
        try (var released = EvidenceFolderLease.tryAcquire(root, job.getWorkspaceId(), job.getId())
                .orElseThrow()) {
            assertThat(released).isNotNull();
        }
        var next = job("same-thread-after-close-failure");
        evidence.captures().beginCapture(next);
        try (var transferred = evidence.captures().finishCapture(next, CapturedCopies.noFiles())) {
            assertThat(transferred).isNotNull();
            assertThat(EvidenceFolderLease.tryAcquire(root, next.getWorkspaceId(), next.getId()))
                    .isEmpty();
        }
        try (var released = EvidenceFolderLease.tryAcquire(root, next.getWorkspaceId(), next.getId())
                .orElseThrow()) {
            assertThat(released).isNotNull();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"begin", "finish", "abort"})
    void shouldPreserveCaptureFailureAndSuppressedCloseErrors(String operation) throws Exception {
        databaseTestUtils.cleanDatabase();
        var job = job("capture-failure");
        var provenanceFailure = new IllegalStateException("provenance close failed");
        var admissionFailure = new IllegalStateException("admission close failed");
        var evidence = failingCloseEvidence(provenanceFailure, admissionFailure);
        if (operation.equals("begin")) {
            RuntimeJobTestData.updateJobs(
                    jdbc,
                    "UPDATE review_job SET status='QUEUED',completed_at=NULL,cancellation_reason=NULL WHERE id=?",
                    job.getId());
        } else {
            evidence.captures().beginCapture(job);
            jdbc.update("UPDATE person_evidence_copy SET state='ERASED' WHERE job_id=?", job.getId());
        }
        var failure = Objects.requireNonNull(catchThrowable(() -> {
            switch (operation) {
                case "begin" -> evidence.captures().beginCapture(job);
                case "finish" -> evidence.captures().finishCapture(job, CapturedCopies.noFiles());
                case "abort" -> evidence.captures().abortCapture(job);
                default -> throw new IllegalArgumentException(operation);
            }
        }));
        assertThat(failure)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage(
                        operation.equals("begin")
                                ? "This review attempt is no longer admitted"
                                : "Evidence capture ownership changed");
        assertThat(failure.getSuppressed()).containsExactly(provenanceFailure, admissionFailure);
        try (var released = EvidenceFolderLease.tryAcquire(root, job.getWorkspaceId(), job.getId())
                .orElseThrow()) {
            assertThat(released).isNotNull();
        }
        var next = job("same-thread-after-capture-failure");
        evidence.captures().beginCapture(next);
        try (var transferred = evidence.captures().finishCapture(next, CapturedCopies.noFiles())) {
            assertThat(transferred).isNotNull();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldWriteNothingForAnAttemptThatLostItsJob(boolean claimedAgain) throws Exception {
        var evidence = evidence(root, new ExactPersonDataCopyRecorder());
        var held = job("lost-attempt-" + claimedAgain);
        RuntimeJobTestData.updateJobs(jdbc, "UPDATE review_job SET status='QUEUED' WHERE id=?", held.getId());
        if (claimedAgain)
            RuntimeJobTestData.updateJobs(jdbc, "UPDATE review_job SET status='RUNNING' WHERE id=?", held.getId());

        assertThatThrownBy(() -> evidence.captures().beginCapture(held))
                .hasMessage("This review attempt is no longer admitted");

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM person_evidence_copy WHERE job_id=?", Long.class, held.getId()))
                .isZero();
        try (var released = EvidenceFolderLease.tryAcquire(root, held.getWorkspaceId(), held.getId())
                .orElseThrow()) {
            assertThat(released).isNotNull();
        }
        if (claimedAgain) {
            var holder = jobs.findById(held.getId()).orElseThrow();
            evidence.captures().beginCapture(holder);
            evidence.captures().abortCapture(holder);
        }
    }

    @Test
    void shouldDeferTheCaptureUntilTheHolderOfTheJobsEvidenceFolderReleasesIt() throws Exception {
        databaseTestUtils.cleanDatabase();
        var evidence = evidence(root, new ExactPersonDataCopyRecorder());
        var job = job("held-evidence-folder");
        long workspaceId = job.getWorkspaceId();
        var holder =
                EvidenceFolderLease.tryAcquire(root, workspaceId, job.getId()).orElseThrow();
        try (holder) {
            assertThatThrownBy(() -> evidence.captures().beginCapture(job))
                    .isInstanceOf(ReviewSourceNotReadyException.class);

            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM person_evidence_copy WHERE job_id=?", Long.class, job.getId()))
                    .isZero();
            assertThat(EvidenceFolderLease.tryAcquire(root, workspaceId, job.getId()))
                    .as("the holder keeps the folder")
                    .isEmpty();
            assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM pg_locks
                WHERE locktype='advisory' AND classid=2165 AND objid=1 AND objsubid=2
                  AND database=(SELECT oid FROM pg_database WHERE datname=current_database())
                  AND granted
                """, Long.class))
                    .as("the deferred capture holds no copy admission")
                    .isZero();
        }

        evidence.captures().beginCapture(job);
        try (var transferred = evidence.captures().finishCapture(job, CapturedCopies.noFiles())) {
            assertThat(transferred).isNotNull();
        }
        assertThat(jdbc.queryForObject(
                        "SELECT state FROM person_evidence_copy WHERE job_id=?", String.class, job.getId()))
                .isEqualTo("READY");
    }

    @Test
    void shouldKeepTheRightfulCaptureWhenAnotherJobTriesToAbort() throws Exception {
        databaseTestUtils.cleanDatabase();
        var evidence = evidence(root, new ExactPersonDataCopyRecorder());
        var owner = job("capture-owner");
        var foreign = job("foreign-capture-owner");
        evidence.captures().beginCapture(owner);
        try {
            assertThatThrownBy(() -> evidence.captures().abortCapture(foreign))
                    .hasMessage("Wrong evidence capture owner");
            try (var transferred = evidence.captures().finishCapture(owner, CapturedCopies.noFiles())) {
                assertThat(transferred).isNotNull();
            }
        } finally {
            evidence.captures().abortCapture(owner);
        }
    }

    @Test
    void shouldVouchForCopiedHistoryOnlyThroughReceiptsThatIndexedTheirOwnCopies() throws Exception {
        databaseTestUtils.cleanDatabase();
        var recorder = new ExactPersonDataCopyRecorder();
        var evidence = evidence(root, recorder);
        var indexed = job("copied-history");
        var workspace = workspaces.findById(indexed.getWorkspaceId()).orElseThrow();
        var quoted = new PersonCopyIdentity("GITLAB", "https://quoted.example", "7", null);
        copy(root, evidence, recorder, indexed, quoted).close();
        assertThat(payload(indexed).path("dependencies").asString()).isEqualTo("COMPLETE");
        var legacyQuoted = new PersonCopyIdentity("GITLAB", "https://legacy.example", "8", null);
        var legacy = legacyCopy(workspace, legacyQuoted);

        var vouched = jobIn(workspace);
        var files = new JobEvidenceFiles(
                new FabricLayout(root.toString()),
                jobs,
                Clock.systemUTC(),
                evidence.catalog(),
                evidence.receipts(),
                evidence.captures(),
                mock(AttemptInputs.class));
        files.beginPersonCapture(vouched);
        recorder.recordCopiedJob(indexed.getId());
        files.prepare(
                        vouched,
                        new PreparedEvidence(Map.of("inputs/history/results.json", new byte[] {'{', '}'}), null),
                        null)
                .close();
        assertThat(payload(vouched).path("dependencies").asString()).isEqualTo("COMPLETE");
        assertThat(identities(vouched)).contains("https://quoted.example#7");

        var unvouched = jobIn(workspace);
        files.beginPersonCapture(unvouched);
        recorder.recordCopiedJob(legacy.getId());
        files.prepare(
                        unvouched,
                        new PreparedEvidence(Map.of("inputs/history/results.json", new byte[] {'{', '}'}), null),
                        null)
                .close();
        assertThat(payload(unvouched).path("dependencies").asString())
                .as("a receipt from before dependencies were recorded cannot vouch for the rows" + " it copied")
                .isEqualTo("UNKNOWN");
        assertThat(identities(unvouched))
                .as("what it does name still indexes erasure")
                .contains("https://legacy.example#8");
        assertThat(evidence.receipts().traceCustody(unvouched.getId(), workspace.getId(), 0))
                .isEqualTo(EvidenceReceipts.TraceCustody.UNINDEXED_DEPENDENCY);
    }

    /** A second attempt can read the first one's inputs, so the maker stays one, also if they only commented since. */
    @Test
    void shouldTellWhoMadeTheChangeOfEachAttemptAndOfNoPersonInCopiedHistory() throws Exception {
        var recorder = new ExactPersonDataCopyRecorder();
        var evidence = evidence(root, recorder);
        var maker = new PersonCopyIdentity("GITLAB", "https://change.example", "1", null);
        var commenter = new PersonCopyIdentity("GITLAB", "https://change.example", "2", null);
        var earlierMaker = new PersonCopyIdentity("GITLAB", "https://change.example", "3", null);
        var job = job("change-makers");
        var history = jobIn(workspaces.findById(job.getWorkspaceId()).orElseThrow());
        evidence.captures().beginCapture(history);
        recorder.recordChangeMaker(earlierMaker);
        evidence.captures().finishCapture(history, CapturedCopies.noFiles()).close();

        evidence.captures().beginCapture(job);
        recorder.recordChangeMaker(maker);
        recorder.recordIdentity(commenter);
        recorder.recordCopiedJob(history.getId());
        evidence.captures().finishCapture(job, CapturedCopies.noFiles()).close();
        assertThat(evidence.receipts()
                        .custody(job.getWorkspaceId(), List.of(job.getId()), null)
                        .copiedIdentities())
                .containsExactlyInAnyOrder(
                        maker.withMadeChange(true),
                        commenter.withMadeChange(false),
                        earlierMaker.withMadeChange(false));

        UUID first = evidence.receipts()
                .completeReceipt(job.getId(), job.getWorkspaceId(), 0)
                .orElseThrow();
        RuntimeJobTestData.reclaim(jdbc, job);
        evidence.captures().beginCapture(job);
        evidence.captures().inheritReceipt(job, first, 0);
        recorder.recordIdentity(maker);
        evidence.captures().finishCapture(job, CapturedCopies.noFiles()).close();
        jdbc.update("DELETE FROM person_evidence_copy WHERE id=?", first);
        assertThat(evidence.receipts()
                        .custody(job.getWorkspaceId(), List.of(job.getId()), null)
                        .copiedIdentities())
                .as("the second attempt's own receipt")
                .containsExactlyInAnyOrder(
                        maker.withMadeChange(true),
                        commenter.withMadeChange(false),
                        earlierMaker.withMadeChange(false));
    }

    @Test
    void shouldReportAnErasureOnlyForAReceiptThatAnErasureTook() {
        databaseTestUtils.cleanDatabase();
        var receipts = evidence(root, new ExactPersonDataCopyRecorder()).receipts();
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("receipt-erasure"));
        var provider =
                providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, "https://erased.example"));
        var person = Map.of("providerType", "GITLAB", "providerOrigin", "https://erased.example", "subject", "9");

        var incompleteJob = jobIn(workspace);
        UUID incomplete = receipt(
                incompleteJob, "READY", Map.of("attempt", 0, "dependencies", "UNKNOWN", "identities", List.of(person)));
        assertThat(receipts.originalCopy(incomplete, incompleteJob.getId(), workspace.getId(), 0))
                .as("an incomplete copied-job lineage stops the receipt from vouching, and nothing was erased")
                .isEqualTo(OriginalCopy.GONE);

        var erasedJob = jobIn(workspace);
        UUID erased = receipt(erasedJob, "ERASED", Map.of());
        assertThat(receipts.originalCopy(erased, erasedJob.getId(), workspace.getId(), 0))
                .isEqualTo(OriginalCopy.ERASED);
        UUID retired = UUID.randomUUID();
        UUID deletedJob = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO person_evidence_copy(id,workspace_id,job_id,state,payload) VALUES (?,?,?,'ERASED','{}')",
                retired,
                workspace.getId(),
                deletedJob);
        assertThat(receipts.originalCopy(retired, deletedJob, workspace.getId(), 0))
                .as("retention marks the receipts of deleted jobs erased too, and that is no erasure")
                .isEqualTo(OriginalCopy.GONE);

        var restrictedJob = jobIn(workspace);
        UUID restricted = receipt(
                restrictedJob,
                "READY",
                Map.of("attempt", 0, "dependencies", "COMPLETE", "identities", List.of(person)));
        assertThat(receipts.originalCopy(restricted, restrictedJob.getId(), workspace.getId(), 0))
                .isEqualTo(OriginalCopy.VOUCHES);
        assertThat(receipts.originalCopy(restricted, restrictedJob.getId(), workspace.getId(), 1))
                .as("another attempt's receipt does not vouch, and nothing was erased")
                .isEqualTo(OriginalCopy.GONE);
        jdbc.update(
                "INSERT INTO identity_restriction(id, provider_id, provider_user_key, provider_team_id, kind)"
                        + " VALUES (gen_random_uuid(), ?, '9', '', 'ERASED')",
                provider.getId());
        assertThat(receipts.vouchesForOriginalCopy(restricted, restrictedJob.getId(), workspace.getId(), 0))
                .isFalse();
        assertThat(receipts.originalCopy(restricted, restrictedJob.getId(), workspace.getId(), 0))
                .as("an erasure that has not marked the receipt yet already restricts the person it names")
                .isEqualTo(OriginalCopy.ERASED);
    }

    @Test
    void shouldReuseTheOuterReadFenceWhenErasureQueuesBeforeHistoricalAuthorization() throws Exception {
        databaseTestUtils.cleanDatabase();
        var recorder = new ExactPersonDataCopyRecorder();
        var evidence = evidence(root, recorder);
        var running = job("nested-history-fence");
        var workspace = workspaces.findById(running.getWorkspaceId()).orElseThrow();
        var source = jobIn(workspace);
        copy(root, evidence, recorder, source, new PersonCopyIdentity("GITLAB", "https://quoted.example", "7", null))
                .close();
        try (var inputs = copy(
                root,
                evidence,
                recorder,
                running,
                new PersonCopyIdentity("GITLAB", "https://quoted.example", "8", null))) {
            assertThat(inputs.filesOnDisk()).isNotEmpty();
            var pool = Executors.newFixedThreadPool(2);
            var queuedPid = new AtomicInteger();
            var erased = new AtomicBoolean();
            var erasureTask = new AtomicReference<Future<?>>();
            try {
                var read = pool.submit(() -> evidence.captures()
                        .indexLateRead(
                                running.getId(),
                                workspace.getId(),
                                0,
                                () -> {
                                    erasureTask.set(pool.submit(() -> {
                                        try (var lease = fence.erase()) {
                                            assertThat(lease.jdbc()
                                                            .queryForObject(
                                                                    "SELECT"
                                                                            + " EXISTS"
                                                                            + " (SELECT"
                                                                            + " 1 FROM"
                                                                            + " pg_locks"
                                                                            + " WHERE"
                                                                            + " pid=pg_backend_pid()"
                                                                            + " AND locktype='advisory'"
                                                                            + " AND classid=2165"
                                                                            + " AND objid=1"
                                                                            + " AND mode='ExclusiveLock'"
                                                                            + " AND granted)",
                                                                    Boolean.class))
                                                    .isTrue();
                                            erased.set(true);
                                        }
                                    }));
                                    await().atMost(Duration.ofSeconds(5)).until(() -> {
                                        var waiting = jdbc.queryForList(
                                                "SELECT pid"
                                                        + " FROM"
                                                        + " pg_locks"
                                                        + " WHERE"
                                                        + " locktype='advisory'"
                                                        + " AND classid=2165"
                                                        + " AND objid=1"
                                                        + " AND mode='ExclusiveLock'"
                                                        + " AND NOT"
                                                        + " granted",
                                                Integer.class);
                                        if (waiting.size() != 1) return false;
                                        queuedPid.set(waiting.getFirst());
                                        return true;
                                    });
                                    assertThat(erased.get()).isFalse();
                                    return evidence.captures()
                                            .recordVouchedHistoricalJobs(workspace.getId(), Set.of(source.getId()));
                                },
                                result -> List.of()));
                assertThat(read.get(10, TimeUnit.SECONDS)).containsExactly(source.getId());
                Objects.requireNonNull(erasureTask.get()).get(5, TimeUnit.SECONDS);
                assertThat(erased.get()).isTrue();
            } finally {
                // Only this test's exact queued erasure may need cancellation after an assertion
                // timeout.
                if (!erased.get() && queuedPid.get() != 0)
                    jdbc.queryForObject("SELECT pg_cancel_backend(?)", Boolean.class, queuedPid.get());
                pool.shutdownNow();
                assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
            }
        }
    }

    @Test
    void shouldIndexALateReadsPeopleUnderTheFenceBeforeReturningItAndNeverReviveAnErasedReceipt() throws Exception {
        databaseTestUtils.cleanDatabase();
        var provider =
                providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, "https://late.example"));
        var developer = new User();
        developer.setProviderId(Objects.requireNonNull(provider.getId()));
        developer.setNativeId(77L);
        developer.setLogin("late-developer");
        developer.setType(User.Type.USER);
        long developerId = Objects.requireNonNull(users.saveAndFlush(developer).getId());
        var recorder = new ExactPersonDataCopyRecorder();
        var evidence = evidence(root, recorder);
        var running = job("late-read");
        var workspace = workspaces.findById(running.getWorkspaceId()).orElseThrow();
        var source = jobIn(workspace);
        copy(root, evidence, recorder, source, new PersonCopyIdentity("GITLAB", "https://source.example", "5", null))
                .close();
        var inputs = copy(
                root, evidence, recorder, running, new PersonCopyIdentity("GITLAB", "https://late.example", "1", null));
        try (inputs) {
            var developerIdentity = new PersonCopyIdentity(
                    "GITLAB", provider.getServerUrl(), Long.toString(developer.getNativeId()), null);

            String answered = evidence.captures()
                    .indexLateRead(
                            running.getId(),
                            workspace.getId(),
                            0,
                            () -> {
                                assertThat(jdbc.queryForObject("SELECT pg_try_advisory_lock(2165,1)", Boolean.class))
                                        .as("an erasure cannot start between the read and its" + " indexing")
                                        .isFalse();
                                return "support read";
                            },
                            read -> List.of(historyCopy(
                                    evidence, workspace.getId(), List.of(source.getId()), developerIdentity)));

            assertThat(answered).isEqualTo("support read");
            assertThat(identities(running))
                    .as("the developer the support is about, and whoever its source review copied")
                    .contains("https://late.example#77", "https://source.example#5");
            assertThat(evidence.receipts()
                            .custody(workspace.getId(), List.of(running.getId()), null)
                            .copiedIdentities())
                    .as("a read after the capture adds nobody who made the change")
                    .extracting(PersonCopyIdentity::madeChange)
                    .containsOnly(false);
            assertThat(payload(running).path("dependencies").asString()).isEqualTo("COMPLETE");
            var person = new PersonScope(
                    null,
                    List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "77", null)),
                    List.of(developerId));
            assertThat(evidence.catalog().jobsContaining(person)).contains(running.getId());

            var legacy = legacyCopy(workspace, new PersonCopyIdentity("GITLAB", "https://legacy.example", "8", null));

            assertThatThrownBy(() -> evidence.captures()
                            .indexLateRead(
                                    running.getId(),
                                    workspace.getId(),
                                    0,
                                    () -> "old support",
                                    read -> List.of(historyCopy(
                                            evidence, workspace.getId(), List.of(legacy.getId()), developerIdentity))))
                    .isInstanceOf(CopyUnavailableException.class);
            evidence.captures()
                    .indexLateRead(
                            running.getId(),
                            workspace.getId(),
                            0,
                            () -> "support again",
                            read -> List.of(historyCopy(
                                    evidence, workspace.getId(), List.of(source.getId()), developerIdentity)));
            assertThat(payload(running).path("dependencies").asString())
                    .as("refused words never entered the attempt's copy")
                    .isEqualTo("COMPLETE");
            assertThat(evidence.receipts().traceCustody(running.getId(), workspace.getId(), 0))
                    .isEqualTo(EvidenceReceipts.TraceCustody.INDEXED);

            jdbc.update("UPDATE person_evidence_copy SET state='ERASED' WHERE job_id=?", running.getId());
            String before = payload(running).toString();
            assertThatThrownBy(() -> evidence.captures()
                            .indexLateRead(
                                    running.getId(),
                                    workspace.getId(),
                                    0,
                                    () -> "after erasure",
                                    read -> List.of(historyCopy(
                                            evidence, workspace.getId(), List.of(source.getId()), developerIdentity))))
                    .isInstanceOf(CopyUnavailableException.class);
            assertThat(jdbc.queryForObject(
                            "SELECT state FROM person_evidence_copy WHERE job_id=?", String.class, running.getId()))
                    .isEqualTo("ERASED");
            assertThat(payload(running).toString()).isEqualTo(before);
            assertThat(evidence.receipts().traceCustody(running.getId(), workspace.getId(), 0))
                    .isEqualTo(EvidenceReceipts.TraceCustody.NOT_HELD);
        }
    }

    @Test
    void shouldCountWhyACapturesCopiedJobsCannotVouchWithoutNamingAnyone() throws Exception {
        databaseTestUtils.cleanDatabase();
        var recorder = new ExactPersonDataCopyRecorder();
        var evidence = evidence(root, recorder);
        var indexed = job("dependency-diagnostics");
        var workspace = workspaces.findById(indexed.getWorkspaceId()).orElseThrow();
        copy(root, evidence, recorder, indexed, new PersonCopyIdentity("GITLAB", "https://indexed.example", "7", null))
                .close();
        var legacy = legacyCopy(workspace, new PersonCopyIdentity("GITLAB", "https://legacy.example", "8", null));
        var missing = jobIn(workspace);
        var erased = jobIn(workspace);
        UUID erasedReceipt = receipt(erased, "ERASED", Map.of());
        var retried = jobIn(workspace);
        receipt(
                retried,
                "READY",
                Map.of("attempt", 0, "identities", List.of(), "repositories", List.of(), "dependencies", "COMPLETE"));
        receipt(retried, "READY", Map.of("attempt", 1, "identities", List.of(), "repositories", List.of()));
        UUID retriedErasedReceipt = receipt(retried, "ERASED", Map.of());
        var files = new JobEvidenceFiles(
                new FabricLayout(root.toString()),
                jobs,
                Clock.systemUTC(),
                evidence.catalog(),
                evidence.receipts(),
                evidence.captures(),
                mock(AttemptInputs.class));

        try (var diagnostics = new Diagnostics()) {
            var vouched = captureCopying(files, recorder, workspace, indexed);
            assertThat(payload(vouched).path("dependencies").asString()).isEqualTo("COMPLETE");
            assertThat(diagnostics.drain())
                    .as("a complete assessment stays quiet")
                    .isEmpty();

            var fromLegacy = captureCopying(files, recorder, workspace, legacy);
            assertThat(payload(fromLegacy).path("dependencies").asString()).isEqualTo("UNKNOWN");
            assertThat(diagnostics.drain()).containsExactly(assessed("CAPTURE", 1, 0, 1, 0, 1));

            var fromMissing = captureCopying(files, recorder, workspace, missing);
            assertThat(payload(fromMissing).path("dependencies").asString()).isEqualTo("UNKNOWN");
            assertThat(diagnostics.drain()).containsExactly(assessed("CAPTURE", 1, 1, 0, 0, 0));

            var fromErased = captureCopying(files, recorder, workspace, erased);
            assertThat(payload(fromErased).path("dependencies").asString()).isEqualTo("UNKNOWN");
            assertThat(diagnostics.drain()).containsExactly(assessed("CAPTURE", 1, 0, 1, 1, 0));

            var fromRetried = captureCopying(files, recorder, workspace, retried);
            assertThat(payload(fromRetried).path("dependencies").asString()).isEqualTo("UNKNOWN");
            assertThat(diagnostics.drain())
                    .as("one job, three receipts: the vouching one counts in neither category")
                    .containsExactly(assessed("CAPTURE", 1, 0, 3, 1, 1));
        }
        assertThat(receiptRow(erasedReceipt)).isEqualTo("ERASED {}");
        assertThat(receiptRow(retriedErasedReceipt)).isEqualTo("ERASED {}");
    }

    @Test
    void shouldRefuseUnavailableLateReadCustodyWithoutUpgradingOrRevivingItsReceipt() throws Exception {
        databaseTestUtils.cleanDatabase();
        var provider = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://late-diagnostics.example"));
        var recorder = new ExactPersonDataCopyRecorder();
        var evidence = evidence(root, recorder);
        var running = job("late-read-diagnostics");
        var workspace = workspaces.findById(running.getWorkspaceId()).orElseThrow();
        var source = jobIn(workspace);
        copy(root, evidence, recorder, source, new PersonCopyIdentity("GITLAB", "https://source.example", "5", null))
                .close();
        var inputs = copy(
                root,
                evidence,
                recorder,
                running,
                new PersonCopyIdentity("GITLAB", "https://late-diagnostics.example", "1", null));
        try (inputs;
                var diagnostics = new Diagnostics()) {
            var developerIdentity = new PersonCopyIdentity("GITLAB", provider.getServerUrl(), "78", null);
            UUID vanished = UUID.randomUUID();
            evidence.captures()
                    .indexLateRead(
                            running.getId(),
                            workspace.getId(),
                            0,
                            () -> "read",
                            read -> List.of(historyCopy(
                                    evidence, workspace.getId(), List.of(source.getId()), developerIdentity)));
            assertThat(payload(running).path("dependencies").asString()).isEqualTo("COMPLETE");
            assertThat(diagnostics.drain())
                    .as("a complete late read stays quiet")
                    .isEmpty();

            assertThatThrownBy(() -> evidence.captures()
                            .indexLateRead(
                                    running.getId(),
                                    workspace.getId(),
                                    0,
                                    () -> "read",
                                    read -> List.of(historyCopy(
                                            evidence,
                                            workspace.getId(),
                                            List.of(source.getId(), vanished),
                                            developerIdentity))))
                    .isInstanceOf(CopyUnavailableException.class);
            assertThat(diagnostics.drain()).isEmpty();
            assertThat(payload(running).path("dependencies").asString()).isEqualTo("COMPLETE");

            evidence.captures()
                    .indexLateRead(
                            running.getId(),
                            workspace.getId(),
                            0,
                            () -> "read",
                            read -> List.of(historyCopy(
                                    evidence, workspace.getId(), List.of(source.getId()), developerIdentity)));
            assertThat(diagnostics.drain()).isEmpty();
            assertThat(payload(running).path("dependencies").asString())
                    .as("refused words were never copied")
                    .isEqualTo("COMPLETE");

            jdbc.update("UPDATE person_evidence_copy SET state='ERASED' WHERE job_id=?", running.getId());
            String before = payload(running).toString();
            assertThatThrownBy(() -> evidence.captures()
                            .indexLateRead(
                                    running.getId(),
                                    workspace.getId(),
                                    0,
                                    () -> "read",
                                    read -> List.of(historyCopy(
                                            evidence,
                                            workspace.getId(),
                                            List.of(source.getId(), vanished),
                                            developerIdentity))))
                    .isInstanceOf(CopyUnavailableException.class);
            assertThat(diagnostics.drain())
                    .as("an unheld current copy refuses the read before disclosure")
                    .isEmpty();
            assertThat(jdbc.queryForObject(
                            "SELECT state FROM person_evidence_copy WHERE job_id=?", String.class, running.getId()))
                    .isEqualTo("ERASED");
            assertThat(payload(running).toString()).isEqualTo(before);
        }
    }

    private static Map<String, Object> assessed(
            String assessment,
            int sourceJobs,
            int sourceJobsWithoutReceipts,
            int receipts,
            int notReadyReceipts,
            int unvouchedReadyReceipts) {
        return Map.of(
                "evidence.assessment", assessment,
                "evidence.sourceJobs", sourceJobs,
                "evidence.sourceJobsWithoutReceipts", sourceJobsWithoutReceipts,
                "evidence.receipts", receipts,
                "evidence.notReadyReceipts", notReadyReceipts,
                "evidence.unvouchedReadyReceipts", unvouchedReadyReceipts);
    }

    private static final class Diagnostics implements AutoCloseable {
        private final Logger logger = (Logger) LoggerFactory.getLogger(EvidenceCaptures.class);
        private final @Nullable Level level = logger.getLevel();
        private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

        Diagnostics() {
            appender.start();
            logger.addAppender(appender);
            logger.setLevel(Level.INFO);
        }

        List<Map<String, Object>> drain() {
            var drained = new ArrayList<Map<String, Object>>();
            for (var event : appender.list) {
                assertThat(event.getFormattedMessage())
                        .as("no ID, path or prose is formatted into the message")
                        .isEqualTo("Copied evidence dependency assessment is incomplete");
                assertThat(event.getArgumentArray()).isNullOrEmpty();
                assertThat(event.getThrowableProxy()).isNull();
                var fields = new HashMap<String, Object>();
                event.getKeyValuePairs().forEach(pair -> fields.put(pair.key, pair.value));
                drained.add(fields);
            }
            appender.list.clear();
            return drained;
        }

        @Override
        public void close() {
            logger.detachAppender(appender);
            logger.setLevel(level);
        }
    }

    private ReviewJob captureCopying(
            JobEvidenceFiles files, ExactPersonDataCopyRecorder recorder, Workspace workspace, ReviewJob source)
            throws Exception {
        var job = jobIn(workspace);
        files.beginPersonCapture(job);
        recorder.recordCopiedJob(source.getId());
        files.prepare(
                        job,
                        new PreparedEvidence(Map.of("inputs/history/results.json", new byte[] {'{', '}'}), null),
                        null)
                .close();
        return job;
    }

    private UUID receipt(ReviewJob job, String state, Map<String, Object> payload) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO person_evidence_copy(id,workspace_id,job_id,state,payload)"
                        + " VALUES (?,?,?,?,CAST(? AS jsonb))",
                id,
                job.getWorkspaceId(),
                job.getId(),
                state,
                mapper.writeValueAsString(payload));
        return id;
    }

    private @Nullable String receiptRow(UUID id) {
        return jdbc.queryForObject(
                "SELECT state||' '||payload::text FROM person_evidence_copy WHERE id=?", String.class, id);
    }

    private JsonNode payload(ReviewJob job) {
        return mapper.readTree(Objects.requireNonNull(jdbc.queryForObject(
                "SELECT payload::text FROM person_evidence_copy WHERE job_id=?", String.class, job.getId())));
    }

    // jsonb does not preserve key order; compare identities rather than serialized text.
    private List<String> identities(ReviewJob job) {
        var names = new ArrayList<String>();
        payload(job)
                .path("identities")
                .forEach(identity -> names.add(identity.path("providerOrigin").asString()
                        + "#"
                        + identity.path("subject").asString()));
        return names;
    }

    private ReviewJob legacyCopy(Workspace workspace, PersonCopyIdentity identity) {
        var legacy = jobIn(workspace);
        receipt(legacy, "READY", Map.of("attempt", 0, "identities", List.of(identity), "repositories", List.of()));
        return legacy;
    }

    private HistoryCopy historyCopy(
            Evidence evidence, long workspaceId, List<UUID> producingJobs, PersonCopyIdentity developer) {
        var custody = evidence.receipts().custody(workspaceId, producingJobs, null);
        var identities = new ArrayList<>(custody.copiedIdentities());
        identities.add(developer);
        return new HistoryCopy(custody.complete(), identities, custody.repositoryIds(), custody.sourceJobIds());
    }

    private UUID copyOf(ReviewJob job) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT id FROM person_evidence_copy WHERE job_id=?", UUID.class, job.getId()));
    }

    private ReviewJob job(String name) {
        return jobIn(workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(name)));
    }

    private ReviewJob jobIn(Workspace workspace) {
        var work = modelFixtures.work(
                workspace,
                "copy-custody-" + UUID.randomUUID().toString().substring(0, 8),
                "chat.thread",
                sourceIds.incrementAndGet());
        var job = work.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        return RuntimeJobTestData.save(new TransactionTemplate(transactions), jdbc, jobs, job);
    }

    private PreparedJobInputs copy(
            Path store,
            Evidence evidence,
            PersonDataCopyRecorder recorder,
            ReviewJob job,
            PersonCopyIdentity identity) {
        return copy(store, evidence, recorder, job, identity, mock(AttemptInputs.class));
    }

    private PreparedJobInputs copy(
            Path store,
            Evidence evidence,
            PersonDataCopyRecorder recorder,
            ReviewJob job,
            PersonCopyIdentity identity,
            AttemptInputs recorded) {
        var files = new JobEvidenceFiles(
                new FabricLayout(store.toString()),
                jobs,
                Clock.systemUTC(),
                evidence.catalog(),
                evidence.receipts(),
                evidence.captures(),
                recorded);
        files.beginPersonCapture(job);
        recorder.recordIdentity(identity);
        return files.prepare(
                job,
                new PreparedEvidence(
                        Map.of("context/people/person.json", "COPIED-PROFILE-CANARY".getBytes(StandardCharsets.UTF_8)),
                        null),
                null);
    }

    @Test
    void erasureWaitsForCaptureWithoutHoldingTheRequestRowAndRejectsTheChangedPreview() throws Exception {
        databaseTestUtils.cleanDatabase();
        var provider = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://capture-race.example"));
        var administrator = new Account("Administrator");
        administrator.setAppRole(AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        var preview = personData.preview(
                administratorId,
                null,
                List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "42", null)));
        UUID requestId = preview.request().getId();
        var recorder = new ExactPersonDataCopyRecorder();
        var evidence = evidence(root, recorder);
        var job = job("folder-capture-race");
        var files = new JobEvidenceFiles(
                new FabricLayout(root.toString()),
                jobs,
                Clock.systemUTC(),
                evidence.catalog(),
                evidence.receipts(),
                evidence.captures(),
                mock(AttemptInputs.class));
        files.beginPersonCapture(job);
        recorder.recordIdentity(new PersonCopyIdentity("GITLAB", "https://capture-race.example", "42", null));
        var executor = Executors.newSingleThreadExecutor();
        try {
            var erasure = executor.submit(
                    () -> assertThatThrownBy(() -> personData.requestErasure(requestId, administratorId, true, false))
                            .isInstanceOf(ResponseStatusException.class)
                            .hasMessageContaining("preview scope changed"));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS(SELECT 1 FROM pg_locks WHERE locktype='advisory' AND"
                            + " classid=2165 AND objid=1 AND NOT granted)",
                    Boolean.class))) {
                if (System.nanoTime() > deadline)
                    throw new AssertionError("Erasure did not wait for the capture fence");
                Thread.sleep(20); // NOPMD - poll interval of a bounded wait
            }
            var tx = new TransactionTemplate(transactions);
            tx.executeWithoutResult(status -> {
                jdbc.execute("SET LOCAL lock_timeout='2s'");
                assertThat(requests.lock(requestId).orElseThrow().getState())
                        .isEqualTo(PersonDataRequest.State.PREVIEW);
            });
            assertThat(erasure.isDone()).isFalse();
            files.abortPersonCapture(job);
            erasure.get(10, TimeUnit.SECONDS);
            assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.PREVIEW);
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM identity_restriction WHERE provider_id=?",
                            Long.class,
                            provider.getId()))
                    .isZero();
        } finally {
            files.abortPersonCapture(job);
            executor.shutdownNow();
        }
    }

    @Test
    void aNestedReadOnlyProducerCommitsItsReceiptBeforeWritingAnyBytes() {
        databaseTestUtils.cleanDatabase();
        var provider =
                providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, "https://receipt.example"));
        var identity = new PersonCopyIdentity("GITLAB", "https://receipt.example", "42", null);
        var recorder = new ExactPersonDataCopyRecorder();
        var evidence = evidence(root, recorder);
        var job = job("folder-read-only");
        var files = new JobEvidenceFiles(
                new FabricLayout(root.toString()),
                jobs,
                Clock.systemUTC(),
                evidence.catalog(),
                evidence.receipts(),
                evidence.captures(),
                mock(AttemptInputs.class));
        files.beginPersonCapture(job);
        try {
            var read = new TransactionTemplate(transactions);
            read.setReadOnly(true);
            read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
            read.executeWithoutResult(status -> {
                try (var capture = recorder.begin()) {
                    recorder.recordIdentity(identity);
                    assertThat(capture.identities()).containsExactly(identity);
                    assertThat(jdbc.queryForObject(
                                    "SELECT payload->'identities'->0->>'subject'"
                                            + " FROM person_evidence_copy WHERE"
                                            + " job_id=?",
                                    String.class,
                                    job.getId()))
                            .isEqualTo("42");
                    var person = new PersonScope(
                            null,
                            List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "42", null)),
                            List.of());
                    assertThat(evidence.catalog()
                                    .contributors()
                                    .getFirst()
                                    .select(person)
                                    .rows())
                            .hasSize(1);
                    assertThat(root.resolve("jobs")).doesNotExist();
                }
            });
        } finally {
            files.abortPersonCapture(job);
        }
        assertThat(jdbc.queryForObject(
                        "SELECT state FROM person_evidence_copy WHERE job_id=?", String.class, job.getId()))
                .isEqualTo("READY");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldReconcileOnlyAfterTheSandboxAndItsGatewayArchiveAreRemoved(boolean folderAlreadyRemoved)
            throws Exception {
        databaseTestUtils.cleanDatabase();
        var recorder = new ExactPersonDataCopyRecorder();
        var sandboxOwner = mock(AgentSandboxes.class);
        var gateway = new SandboxGatewaySessions();
        var runtime = new DefaultListableBeanFactory();
        runtime.registerSingleton("sandboxes", sandboxOwner);
        runtime.registerSingleton("sessions", gateway);
        var owner = evidence(root, recorder, fence, runtime);
        var job = job("folder-runtime-removal");
        UUID sandboxId = UUID.randomUUID();
        String subject = ReviewRunKind.subject(job.getReviewId());
        jdbc.update(
                "INSERT INTO agent_sandbox(id,workspace_id,subject_key,kind,claim_name,shutdown_at) VALUES (?,?,?,'REVIEW',?,now()+interval '1 hour')",
                sandboxId,
                job.getWorkspaceId(),
                subject,
                "agent-" + sandboxId);
        jdbc.update("UPDATE agent_sandbox SET state = 'READY', address = '10.42.0.7' WHERE id = ?", sandboxId);
        when(sandboxOwner.ready(job.getWorkspaceId(), subject)).thenReturn(Optional.of(sandboxId));
        var captured = copy(
                root, owner, recorder, job, new PersonCopyIdentity("GITLAB", "https://runtime.example", "42", null));
        Path copiedPerson = Objects.requireNonNull(captured.filesOnDisk().get("context/people/person.json"));
        captured.close();
        Path folder = root.resolve("jobs")
                .resolve(Long.toString(job.getWorkspaceId()))
                .resolve(job.getId().toString());
        Path sandboxCopy = Files.writeString(root.resolve("sandbox-copy"), "personal evidence in the sandbox");
        Path archive = Files.writeString(root.resolve("input.tar.gz"), "personal evidence archive");
        gateway.register(job.getId(), new InputArchive(archive, Files.size(archive)));
        end(job);
        jdbc.update(
                "UPDATE person_evidence_copy SET state='ERASED' WHERE job_id=? AND workspace_id=?",
                job.getId(),
                job.getWorkspaceId());
        doAnswer(call -> {
                    jdbc.update(
                            "UPDATE agent_sandbox SET state='DELETING' WHERE id=? AND workspace_id=?",
                            sandboxId,
                            job.getWorkspaceId());
                    throw new IllegalStateException("Sandbox deletion has not completed");
                })
                .when(sandboxOwner)
                .release(job.getWorkspaceId(), sandboxId);

        var contributor = owner.catalog().contributors().getFirst();
        var provider =
                providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, "https://runtime.example"));
        var person = new PersonScope(
                null, List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "42", null)), List.of());
        contributor.erase(contributor.select(person), person);
        assertThat(payload(job).path("sandboxId").asString()).isEqualTo(sandboxId.toString());
        assertThat(payload(job).has("identities")).isFalse();

        // A replica without sandbox ownership removes its local files while the sandbox owner finishes deletion.
        Path replica = root.resolve("non-owner");
        Path replicaFolder = replica.resolve("jobs")
                .resolve(Long.toString(job.getWorkspaceId()))
                .resolve(job.getId().toString());
        FileUtils.copyDirectory(folder.toFile(), replicaFolder.toFile());
        var nonOwner = evidence(replica, recorder);
        assertThat(nonOwner.catalog().removeErasedFolders()).isEqualTo(new ErasedFolders(1, 0));
        assertThat(nonOwner.catalog().removeErasedFolders()).isEqualTo(new ErasedFolders(0, 0));
        assertThat(replicaFolder).doesNotExist();
        assertThat(jdbc.queryForObject(
                        "SELECT state FROM person_evidence_copy WHERE job_id=? AND workspace_id=?",
                        String.class,
                        job.getId(),
                        job.getWorkspaceId()))
                .isEqualTo("ERASED");
        assertThat(jdbc.queryForObject(
                        "SELECT state FROM agent_sandbox WHERE id=? AND workspace_id=?",
                        String.class,
                        sandboxId,
                        job.getWorkspaceId()))
                .isEqualTo("READY");
        assertThat(copiedPerson).exists();
        assertThat(sandboxCopy).exists();
        assertThat(archive).exists();

        assertThat(owner.catalog().removeErasedFolders()).isEqualTo(new ErasedFolders(1, 1));
        assertThat(jdbc.queryForObject(
                        "SELECT state FROM person_evidence_copy WHERE job_id=? AND workspace_id=?",
                        String.class,
                        job.getId(),
                        job.getWorkspaceId()))
                .isEqualTo("ERASED");
        assertThat(copiedPerson).doesNotExist();
        assertThat(sandboxCopy).exists();
        assertThat(archive).doesNotExist();

        UUID newerSandbox = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO agent_sandbox(id,workspace_id,subject_key,kind,claim_name,shutdown_at) VALUES (?,?,?,'REVIEW',?,now()+interval '1 hour')",
                newerSandbox,
                job.getWorkspaceId(),
                subject,
                "agent-" + newerSandbox);
        jdbc.update("UPDATE agent_sandbox SET state = 'READY', address = '10.42.0.7' WHERE id = ?", newerSandbox);
        doAnswer(call -> {
                    jdbc.update(
                            "DELETE FROM agent_sandbox WHERE id=? AND workspace_id=?", sandboxId, job.getWorkspaceId());
                    Files.deleteIfExists(sandboxCopy);
                    return null;
                })
                .when(sandboxOwner)
                .release(job.getWorkspaceId(), sandboxId);
        if (!folderAlreadyRemoved) {
            Files.createDirectories(copiedPerson.getParent());
            Files.writeString(copiedPerson, "personal evidence restored before the cleanup retry");
        }
        Files.createDirectory(archive);
        Path obstruction = Files.writeString(archive.resolve("retained"), "personal evidence");
        var session = gateway.register(job.getId(), new InputArchive(archive, 0));
        assertThat(owner.catalog().removeErasedFolders()).isEqualTo(new ErasedFolders(folderAlreadyRemoved ? 0 : 1, 1));
        assertThat(jdbc.queryForObject(
                        "SELECT state FROM person_evidence_copy WHERE job_id=? AND workspace_id=?",
                        String.class,
                        job.getId(),
                        job.getWorkspaceId()))
                .isEqualTo("ERASED");
        assertThat(sandboxCopy).doesNotExist();
        assertThat(copiedPerson).doesNotExist();
        assertThat(obstruction).exists();

        Files.delete(obstruction);
        assertThat(owner.catalog().removeErasedFolders()).isEqualTo(new ErasedFolders(0, 0));
        assertThat(jdbc.queryForObject(
                        "SELECT state FROM person_evidence_copy WHERE job_id=? AND workspace_id=?",
                        String.class,
                        job.getId(),
                        job.getWorkspaceId()))
                .isEqualTo("ERASED");
        assertThat(jdbc.queryForObject(
                        "SELECT state FROM agent_sandbox WHERE id=? AND workspace_id=?",
                        String.class,
                        newerSandbox,
                        job.getWorkspaceId()))
                .isEqualTo("READY");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM agent_sandbox WHERE id=? AND workspace_id=?",
                        Integer.class,
                        sandboxId,
                        job.getWorkspaceId()))
                .isZero();
        assertThat(folder).doesNotExist();
        assertThat(archive).doesNotExist();
        assertThat(sandboxCopy).doesNotExist();
        assertThat(nonOwner.catalog().removeErasedFolders()).isEqualTo(new ErasedFolders(0, 0));
        assertThatThrownBy(session::download).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void erasesEveryAttemptInTwoWorkspacesAtOnceAndRemovesTheFoldersOnceTheRuntimeReleasesThem() throws Exception {
        databaseTestUtils.cleanDatabase();
        var provider =
                providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, "https://folder.example"));
        var target = new PersonCopyIdentity("GITLAB", "https://folder.example", "42", null);
        var other = new PersonCopyIdentity("GITLAB", "https://folder.example", "84", null);
        var recorder = new ExactPersonDataCopyRecorder();
        var evidence = evidence(root, recorder);
        var store = evidence.catalog().contributors().getFirst();
        var first = job("folder-first");
        var second = job("folder-second");
        var unrelated = job("folder-other");
        var firstInputs = copy(root, evidence, recorder, first, target);
        var secondInputs = copy(root, evidence, recorder, second, target);
        var otherInputs = copy(root, evidence, recorder, unrelated, other);
        var firstFolder = root.resolve("jobs")
                .resolve(Long.toString(first.getWorkspaceId()))
                .resolve(first.getId().toString());
        var secondFolder = root.resolve("jobs")
                .resolve(Long.toString(second.getWorkspaceId()))
                .resolve(second.getId().toString());
        var otherFolder = root.resolve("jobs")
                .resolve(Long.toString(unrelated.getWorkspaceId()))
                .resolve(unrelated.getId().toString());
        var files = new JobEvidenceFiles(
                new FabricLayout(root.toString()),
                jobs,
                Clock.systemUTC(),
                evidence.catalog(),
                evidence.receipts(),
                evidence.captures(),
                mock(AttemptInputs.class));
        files.bind(first.getId(), 0, "synthetic-indexed-image")
                .accept(Map.of(
                        "traces/manifest.json",
                        "{\"sessions\":[],\"sessionScanTruncated\":false}".getBytes(StandardCharsets.UTF_8),
                        "traces/0001.jsonl",
                        "{\"type\":\"session\",\"cwd\":\"SYNTHETIC-TRACE-CANARY\"}\n"
                                .getBytes(StandardCharsets.UTF_8)));
        Path trace;
        try (var retained = Files.list(firstFolder)) {
            var traces = retained.filter(
                            folder -> folder.getFileName().toString().endsWith(".trace"))
                    .toList();
            assertThat(traces).hasSize(1);
            trace = traces.getFirst();
        }
        assertThat(trace.resolve("0001.jsonl")).exists();
        assertThat(mapper.readTree(Files.readString(trace.resolve("record.json")))
                        .path("retention")
                        .asString())
                .isEqualTo("NATIVE_TRANSCRIPT");
        Files.createDirectories(firstFolder.resolve(".failed.preparing-orphan"));
        Files.writeString(firstFolder.resolve(".failed.preparing-orphan/copied.txt"), "ORPHAN-PROFILE-CANARY");
        var person = new PersonScope(
                null, List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "42", null)), List.of());
        var selected = store.select(person);
        assertThat(selected.rows()).hasSize(2);
        assertThat(evidence.catalog().jobsContaining(person)).containsExactlyInAnyOrder(first.getId(), second.getId());
        assertThat(mapper.writeValueAsString(PersonDataBundles.records(store, selected, person)))
                .doesNotContain("COPIED-PROFILE", "authorLogin", "authorName");
        try {
            // The erasure waits for no server: the copies are erased in PostgreSQL when it returns.
            store.prepareErasure(selected, person);
            assertThat(jdbc.queryForList(
                            "SELECT state FROM person_evidence_copy WHERE job_id=ANY(?)",
                            String.class,
                            new SqlArrayValue("uuid", first.getId(), second.getId())))
                    .containsOnly("ERASED");
            // The runtime still holds the folders, so this server's pass leaves them for the next one.
            assertThat(evidence.catalog().removeErasedFolders())
                    .as("both folders remain while their runtime holds them, and the pass says so")
                    .isEqualTo(new ErasedFolders(0, 2));
            assertThat(firstFolder).exists();
            assertThat(secondFolder).exists();
            firstInputs.close();
            secondInputs.close();
            assertThat(evidence.catalog().removeErasedFolders()).isEqualTo(new ErasedFolders(2, 0));
            assertThat(trace)
                    .as("the retained native transcript goes with its erased attempt")
                    .doesNotExist();
            assertThat(firstFolder).doesNotExist();
            assertThat(secondFolder).doesNotExist();
            assertThat(otherFolder).exists();
            assertThat(store.erase(selected, person)).isEqualTo(2);
            assertThat(store.erase(selected, person)).isZero();
            assertThat(store.select(person).rows()).isEmpty();
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM person_evidence_copy WHERE job_id=?",
                            Integer.class,
                            unrelated.getId()))
                    .isEqualTo(1);
        } finally {
            firstInputs.close();
            secondInputs.close();
            otherInputs.close();
        }
    }

    /**
     * Erasure cancels a running job, and the job's runtime then releases its folder. The release and the sweep both run
     * before erasure's pass here: they leave the folder to erasure, which removes and counts it. An attempt can also
     * have an earlier receipt that names other people.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldLeaveAnErasedJobsFolderToErasureWhenItsAttemptEndsAndASweepRunsFirst(boolean earlierReceipt)
            throws Exception {
        databaseTestUtils.cleanDatabase();
        var provider = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://erased-sweep.example"));
        var recorder = new ExactPersonDataCopyRecorder();
        var evidence = evidence(root, recorder);
        var store = evidence.catalog().contributors().getFirst();
        var job = job("erased-sweep");
        if (earlierReceipt) receipt(job, "READY", Map.of("attempt", job.getAttempt(), "identities", List.of()));
        var inputs = copy(
                root,
                evidence,
                recorder,
                job,
                new PersonCopyIdentity("GITLAB", "https://erased-sweep.example", "42", null));
        var folder = root.resolve("jobs")
                .resolve(Long.toString(job.getWorkspaceId()))
                .resolve(job.getId().toString());
        var files = new JobEvidenceFiles(
                new FabricLayout(root.toString()),
                jobs,
                Clock.systemUTC(),
                evidence.catalog(),
                evidence.receipts(),
                evidence.captures(),
                mock(AttemptInputs.class));
        Files.createDirectory(folder.resolve(job.getAttempt() + "-" + "0".repeat(64) + ".trace"));
        var person = new PersonScope(
                null, List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "42", null)), List.of());
        try {
            store.prepareErasure(store.select(person), person);
            assertThat(jobs.findById(job.getId()).orElseThrow().getStatus()).isEqualTo(ReviewJobStatus.CANCELLED);

            inputs.close();
            assertThat(files.cleanEndedAttempts())
                    .as("the sweep leaves the erased job's folder to erasure and does not count it")
                    .isZero();
            assertThat(folder).exists();

            assertThat(evidence.catalog().removeErasedFolders()).isEqualTo(new ErasedFolders(1, 0));
            assertThat(folder).doesNotExist();
        } finally {
            inputs.close();
        }
    }

    /**
     * An earlier attempt has an erased copy. The attempt that runs now has a copy of its own and still reads it. What a
     * third attempt left goes, also when its copy is not erased.
     */
    @Test
    void shouldKeepTheFolderOfARunningAttemptBesideAnErasedCopyUntilItsJobEnds() throws Exception {
        var recorder = new ExactPersonDataCopyRecorder();
        var gateway = new SandboxGatewaySessions();
        var runtime = new DefaultListableBeanFactory();
        runtime.registerSingleton("sessions", gateway);
        var evidence = evidence(root, recorder, fence, runtime);
        var job = job("running-beside-erased");
        receipt(job, "ERASED", Map.of());
        int other = job.getAttempt() + 1;
        receipt(job, "READY", Map.of("attempt", other, "identities", List.of()));
        var inputs = copy(root, evidence, recorder, job, writer("61"));
        Path file = Objects.requireNonNull(inputs.filesOnDisk().get("context/people/person.json"));
        // As after a restart of the server: nothing here holds the folder.
        inputs.close();
        Path left = Files.createDirectory(root.resolve("jobs")
                .resolve(Long.toString(job.getWorkspaceId()))
                .resolve(job.getId().toString())
                .resolve(other + "-" + "0".repeat(64) + ".trace"));
        Path archive = Files.writeString(root.resolve("running.tar.gz"), "archive");
        gateway.register(job.getId(), new InputArchive(archive, Files.size(archive)));

        assertThat(evidence.catalog().removeErasedFolders()).isEqualTo(new ErasedFolders(1, 0));
        assertThat(left).doesNotExist();
        assertThat(file).exists();
        assertThat(archive).exists();

        end(job);
        assertThat(evidence.catalog().removeErasedFolders()).isEqualTo(new ErasedFolders(1, 0));
        assertThat(file).doesNotExist();
        assertThat(archive).doesNotExist();
    }

    /** A claim can take a queued job after the pass read it, and then holds inputs and an archive for a new attempt. */
    @Test
    void shouldLeaveWhatThisServerHoldsForAQueuedJobBesideAnErasedCopyUntilItsJobEnds() throws Exception {
        var recorder = new ExactPersonDataCopyRecorder();
        var gateway = new SandboxGatewaySessions();
        var custody = new ReviewAttemptCustody(runs);
        var runtime = new DefaultListableBeanFactory();
        runtime.registerSingleton("sessions", gateway);
        runtime.registerSingleton("custody", custody);
        var evidence = evidence(root, recorder, fence, runtime);
        var job = job("queued-beside-erased");
        receipt(job, "ERASED", Map.of());
        var inputs = copy(root, evidence, recorder, job, writer("62"));
        Path file = Objects.requireNonNull(inputs.filesOnDisk().get("context/people/person.json"));
        custody.hold(
                new AdmissionIdentity(job.getId(), job.getWorkspaceId(), job.getAttempt(), job.getRunId()),
                () -> inputs);
        Path archive = Files.writeString(root.resolve("queued.tar.gz"), "archive");
        gateway.register(job.getId(), new InputArchive(archive, Files.size(archive)));
        RuntimeJobTestData.updateJobs(jdbc, "UPDATE review_job SET status='QUEUED' WHERE id=?", job.getId());

        assertThat(evidence.catalog().removeErasedFolders())
                .as("the held inputs keep the folder")
                .isEqualTo(new ErasedFolders(0, 1));
        assertThat(file).exists();

        inputs.close();
        assertThat(evidence.catalog().removeErasedFolders()).isEqualTo(new ErasedFolders(1, 0));
        assertThat(file).doesNotExist();
        assertThat(archive).exists();

        end(job);
        assertThat(evidence.catalog().removeErasedFolders()).isEqualTo(new ErasedFolders(0, 0));
        assertThat(archive)
                .as("a pass after the end finds the archive, also without a folder")
                .doesNotExist();
    }

    private void end(ReviewJob job) {
        RuntimeJobTestData.updateJobs(
                jdbc, "UPDATE review_job SET status='CANCELLED',completed_at=now() WHERE id=?", job.getId());
    }

    @Autowired
    private WorkspaceLifecycleService workspaceLifecycle;

    @Autowired
    private AttemptInputs attemptInputs;

    @Test
    void shouldEraseDeveloperlessFileProofThroughRetainedCustodyAfterTerminalJobExpiry() {
        var provider = providers.saveAndFlush(new IdentityProvider(
                IdentityProviderType.GITLAB, "https://expired-file-" + UUID.randomUUID() + ".example"));
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(
                "expired-file-" + UUID.randomUUID().toString().substring(0, 8)));
        var work = modelFixtures.work(
                workspace, "file-proof-" + UUID.randomUUID().toString().substring(0, 8), "scm.file", 1L);
        ReviewJobFixtures.withStatus(work.job(), ReviewJobStatus.RUNNING);
        var job = RuntimeJobTestData.save(new TransactionTemplate(transactions), jdbc, jobs, work.job());
        var recorder = new ExactPersonDataCopyRecorder();
        var owner = evidence(root, recorder);
        var identity = new PersonCopyIdentity("GITLAB", provider.getServerUrl(), "42", null);
        var files = new JobEvidenceFiles(
                new FabricLayout(root.toString()),
                jobs,
                Clock.systemUTC(),
                owner.catalog(),
                owner.receipts(),
                owner.captures(),
                mock(AttemptInputs.class));
        files.beginPersonCapture(job);
        recorder.recordIdentity(identity);
        try (var inputs = files.prepare(
                job,
                new PreparedEvidence(
                        Map.of("repository/src/personal.txt", "PERSONAL-FILE-PROOF".getBytes(StandardCharsets.UTF_8)),
                        null),
                null)) {
            assertThat(inputs.filesOnDisk()).containsKey("repository/src/personal.txt");
        }
        var folder = root.resolve("jobs")
                .resolve(Long.toString(job.getWorkspaceId()))
                .resolve(job.getId().toString());
        RuntimeJobTestData.updateJobs(
                jdbc,
                "UPDATE review_job SET status='COMPLETED',completed_at=CURRENT_TIMESTAMP WHERE id=?",
                job.getId());
        jdbc.update("DELETE FROM review_job WHERE id=?", job.getId());
        var person = new PersonScope(
                null, List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "42", null)), List.of());
        var store = owner.catalog().contributors().getFirst();
        var selected = store.select(person);

        assertThat(jobs.findById(job.getId())).isEmpty();
        assertThat(owner.catalog().jobsContaining(person)).containsExactly(job.getId());
        assertThat(selected.rows()).hasSize(1);
        assertThat(folder).exists();
        assertThat(jdbc.queryForObject(
                        "SELECT payload::text FROM person_evidence_copy WHERE job_id=?", String.class, job.getId()))
                .contains("42");

        store.prepareErasure(selected, person);
        assertThat(folder).as("this server removes it in its next pass").exists();
        assertThat(owner.catalog().removeErasedFolders()).isEqualTo(new ErasedFolders(1, 0));
        assertThat(folder).doesNotExist();
        assertThat(jdbc.queryForObject(
                        "SELECT payload::text FROM person_evidence_copy WHERE job_id=?", String.class, job.getId()))
                .contains("42");
        assertThat(store.erase(selected, person)).isEqualTo(1);
        assertThat(store.select(person).rows()).isEmpty();
    }

    @Test
    void shouldSelectAndSuppressCopiedNativeKeysAcrossEquivalentOriginSpellings() {
        databaseTestUtils.cleanDatabase();
        var provider = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "HTTPS://ORIGIN-COPY.EXAMPLE:443/"));
        var identity = new PersonCopyIdentity("GITLAB", "https://origin-copy.example", "42", null);
        var recorder = new ExactPersonDataCopyRecorder();
        var owner = evidence(root, recorder);
        var first = job("folder-origin-copy");
        copy(root, owner, recorder, first, identity).close();
        var store = owner.catalog().contributors().getFirst();
        var scope = new PersonScope(
                null, List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "42", null)), List.of());
        var selected = store.select(scope);
        assertThat(selected.rows()).hasSize(1);
        store.prepareErasure(selected, scope);
        assertThat(store.erase(selected, scope)).isEqualTo(1);
        databaseTestUtils.erase(Objects.requireNonNull(provider.getId()), "42", "");
        var blocked = job("folder-origin-blocked");
        assertThatThrownBy(() -> copy(root, owner, recorder, blocked, identity))
                .isInstanceOf(IllegalStateException.class)
                .hasRootCauseMessage("Copied evidence contains an erased native identity");
        assertThat(root.resolve("jobs")
                        .resolve(Long.toString(blocked.getWorkspaceId()))
                        .resolve(blocked.getId().toString()))
                .doesNotExist();
        assertThat(store.select(scope).rows()).isEmpty();
        assertThat(jdbc.queryForObject(
                        "SELECT payload::text FROM person_evidence_copy WHERE job_id=?", String.class, blocked.getId()))
                .isEqualTo("{}");
    }

    @Test
    void shouldErasePurgedWorkspaceCopiesAtOnceAndRemoveTheirFoldersInTheNextPass() throws Exception {
        databaseTestUtils.cleanDatabase();
        var identity = new PersonCopyIdentity("GITLAB", "https://workspace-folder.example", "42", null);
        var recorder = new ExactPersonDataCopyRecorder();
        Path mounted = root.resolve("workspace-worker-volume");
        var owner = evidence(mounted, recorder);
        var erased = job("folder-workspace-purge");
        var other = job("folder-workspace-keep");
        copy(mounted, owner, recorder, erased, identity, attemptInputs).close();
        copy(mounted, owner, recorder, other, identity, attemptInputs).close();
        assertThat(CapturedCopies.withFiles(jdbc, erased.getId(), other.getId()))
                .containsExactlyInAnyOrder(copyOf(erased), copyOf(other));
        RuntimeJobTestData.updateJobs(
                jdbc,
                "UPDATE review_job SET status='COMPLETED',processing_status='DONE',completed_at=now() WHERE id=?",
                erased.getId());
        Path erasedFolder = mounted.resolve("jobs")
                .resolve(Long.toString(erased.getWorkspaceId()))
                .resolve(erased.getId().toString());
        Path otherFolder = mounted.resolve("jobs")
                .resolve(Long.toString(other.getWorkspaceId()))
                .resolve(other.getId().toString());

        workspaceLifecycle.purgeWorkspace(
                workspaces.findById(erased.getWorkspaceId()).orElseThrow().getWorkspaceSlug());

        assertThat(jobs.findById(erased.getId())).isEmpty();
        assertThat(jdbc.queryForObject(
                        "SELECT state FROM person_evidence_copy WHERE job_id=?", String.class, erased.getId()))
                .isEqualTo("ERASED");
        assertThat(jdbc.queryForObject(
                        "SELECT payload::text FROM person_evidence_copy WHERE job_id=?", String.class, erased.getId()))
                .isEqualTo("{}");
        assertThat(erasedFolder).as("the server removes it in its next pass").exists();
        var restarted = evidence(mounted, new ExactPersonDataCopyRecorder());
        assertThat(restarted.catalog().removeErasedFolders()).isEqualTo(new ErasedFolders(1, 0));
        assertThat(erasedFolder).doesNotExist();
        assertThat(otherFolder).exists();
        assertThat(jobs.findById(other.getId())).isPresent();
        assertThat(jdbc.queryForObject(
                        "SELECT state FROM person_evidence_copy WHERE job_id=?", String.class, other.getId()))
                .isEqualTo("READY");
        assertThat(CapturedCopies.withFiles(jdbc, erased.getId(), other.getId()))
                .containsExactly(copyOf(other));
        restarted.catalog().retireReceiptsOfDeletedJobs(500);
        assertThat(jdbc.queryForList(
                        "SELECT job_id FROM person_evidence_copy WHERE job_id IN (?,?)",
                        UUID.class,
                        erased.getId(),
                        other.getId()))
                .containsExactly(other.getId());
    }

    @Test
    void anErasureCompletesWithoutTheServerThatWroteTheCopyWhichRemovesItsFolderInItsNextPass() {
        databaseTestUtils.cleanDatabase();
        var provider = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://offline-folder.example"));
        var identity = new PersonCopyIdentity("GITLAB", "https://offline-folder.example", "42", null);
        var recorder = new ExactPersonDataCopyRecorder();
        Path mounted = root.resolve("capturing-server-volume");
        Path server = root.resolve("other-server-volume");
        var owner = evidence(mounted, recorder);
        var job = job("folder-offline");
        copy(mounted, owner, recorder, job, identity).close();
        var serverStore = evidence(server, recorder).catalog().contributors().getFirst();
        var selectedScope = new PersonScope(
                null, List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "42", null)), List.of());
        var selected = serverStore.select(selectedScope);
        assertThat(selected.rows()).hasSize(1);
        serverStore.prepareErasure(selected, selectedScope);
        assertThat(serverStore.erase(selected, selectedScope)).isEqualTo(1);
        Path folder = mounted.resolve("jobs")
                .resolve(Long.toString(job.getWorkspaceId()))
                .resolve(job.getId().toString());
        assertThat(folder).as("only the server that holds a folder removes it").exists();
        assertThat(evidence(server, new ExactPersonDataCopyRecorder()).catalog().removeErasedFolders())
                .isEqualTo(new ErasedFolders(0, 0));
        assertThat(owner.catalog().removeErasedFolders()).isEqualTo(new ErasedFolders(1, 0));
        assertThat(folder).doesNotExist();
    }

    @ParameterizedTest
    @ValueSource(strings = {"AUTHOR", "COMMITTER", "CO_AUTHOR"})
    void removesARepositoryCacheFolderWithoutRewritingHistoryOrErasingAnUnrelatedJobsRecordedContent(String role) {
        databaseTestUtils.cleanDatabase();
        var provider =
                providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, "https://git-folder.example"));
        var target = new User();
        target.setProviderId(Objects.requireNonNull(provider.getId()));
        target.setNativeId(42L);
        target.setLogin("not-a-matching-key");
        target.setType(User.Type.USER);
        target = users.saveAndFlush(target);
        var rows = new SchemaRowSeeder(jdbc);
        rows.insert(
                "repository",
                Map.of("id", 998801L, "native_id", 998801L, "provider_id", Objects.requireNonNull(provider.getId())));
        var commit = new HashMap<String, Object>();
        commit.put("id", 998802L);
        commit.put("repository_id", 998801L);
        commit.put("sha", "a".repeat(40));
        commit.put("message", "Source history stays");
        if (role.equals("AUTHOR")) commit.put("author_id", target.getId());
        if (role.equals("COMMITTER")) commit.put("committer_id", target.getId());
        rows.insert("git_commit", commit);
        if (role.equals("CO_AUTHOR")) {
            jdbc.update("""
                INSERT INTO commit_contributor(commit_id,user_id,role,name,email,ordinal)
                VALUES (998802,?,'CO_AUTHOR','Contributor','contributor@example.com',1)
                """, target.getId());
        }
        rows.insert(
                "issue",
                Map.of(
                        "id",
                        998803L,
                        "native_id",
                        998803L,
                        "provider_id",
                        provider.getId(),
                        "repository_id",
                        998801L,
                        "issue_type",
                        "ISSUE",
                        "number",
                        30,
                        "state",
                        "OPEN"));
        var recorder = new ExactPersonDataCopyRecorder();
        var evidence = evidence(root, recorder);
        var job = job("folder-git-history");
        jdbc.update(
                "UPDATE review_job SET output=CAST(? AS jsonb) WHERE id=?",
                "{\"visible\":\"Another developer's recorded result\"}",
                job.getId());
        var files = new JobEvidenceFiles(
                new FabricLayout(root.toString()),
                jobs,
                Clock.systemUTC(),
                evidence.catalog(),
                evidence.receipts(),
                evidence.captures(),
                mock(AttemptInputs.class));
        files.beginPersonCapture(job);
        recorder.recordRepository(998801L);
        files.prepare(
                        job,
                        new PreparedEvidence(
                                Map.of(
                                        "repos/reviewed/.git/source-cache",
                                        "Git objects stay unchanged until the folder is deleted"
                                                .getBytes(StandardCharsets.UTF_8)),
                                null),
                        null)
                .close();
        var person = new PersonScope(
                null,
                List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "42", null)),
                List.of(target.getId()));
        var store = evidence.catalog().contributors().getFirst();
        var issueOnly = new PersonScope(null, List.of(), List.of(), List.of(), List.of(), List.of(998803L));
        assertThat(recordedWork.repositoriesOf(issueOnly)).containsExactly(998801L);
        assertThat(store.select(issueOnly).rows()).isEmpty();
        var selected = store.select(person);
        assertThat(selected.rows()).hasSize(1);
        assertThat(evidence.catalog().jobsContaining(person)).isEmpty();
        store.prepareErasure(selected, person);
        assertThat(store.erase(selected, person)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT message FROM git_commit WHERE id=998802", String.class))
                .isEqualTo("Source history stays");
        assertThat(jdbc.queryForObject(
                        "SELECT output->>'visible' FROM review_job WHERE id=?", String.class, job.getId()))
                .isEqualTo("Another developer's recorded result");
    }

    @Test
    void shouldRejectChangedNativeOwnershipEvenWhenTheSelectedCopyKeyIsUnchanged() {
        databaseTestUtils.cleanDatabase();
        var provider = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://same-copy-key.example"));
        var target = users.saveAndFlush(TestUserFactory.createUser(42L, "not-a-matching-key", provider));
        var administrator = new Account("Administrator");
        administrator.setAppRole(AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        var rows = new SchemaRowSeeder(jdbc);
        rows.insert(
                "repository",
                Map.of("id", 997801L, "native_id", 997801L, "provider_id", Objects.requireNonNull(provider.getId())));
        rows.insert(
                "git_commit",
                Map.of(
                        "id",
                        997802L,
                        "repository_id",
                        997801L,
                        "sha",
                        "b".repeat(40),
                        "author_id",
                        target.getId(),
                        "message",
                        "Upstream cache"));
        var recorder = new ExactPersonDataCopyRecorder();
        var evidence = evidence(root, recorder);
        var job = job("folder-same-copy-key");
        var files = new JobEvidenceFiles(
                new FabricLayout(root.toString()),
                jobs,
                Clock.systemUTC(),
                evidence.catalog(),
                evidence.receipts(),
                evidence.captures(),
                mock(AttemptInputs.class));
        files.beginPersonCapture(job);
        recorder.recordRepository(997801L);
        var prepared =
                files.prepare(job, new PreparedEvidence(Map.of("repos/reviewed/cache", new byte[] {1}), null), null);
        Path copiedCache = Objects.requireNonNull(prepared.filesOnDisk().get("repos/reviewed/cache"));
        prepared.close();
        var identities = List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "42", null));
        var preview = personData.preview(administratorId, null, identities);
        UUID requestId = preview.request().getId();
        var original = mapper.readValue(Objects.requireNonNull(preview.request().getScopeJson()), PersonScope.class);
        assertThat(original.derivedJobIds()).isEmpty();
        var store = evidence.catalog().contributors().getFirst();
        var selected = store.select(original);
        assertThat(selected.rows()).hasSize(1);
        // Capture may add a secondary native subject to an existing repository-only receipt.
        jdbc.update(
                """
                UPDATE person_evidence_copy SET payload=jsonb_set(payload,'{identities}',CAST(? AS jsonb))
                WHERE job_id=?
                """,
                mapper.writeValueAsString(
                        List.of(new PersonCopyIdentity("GITLAB", "https://same-copy-key.example", "42", null))),
                job.getId());
        assertThat(store.select(original)).isEqualTo(selected);
        assertThat(evidence.catalog().jobsContaining(original)).containsExactly(job.getId());
        assertThatThrownBy(() -> personData.requestErasure(requestId, administratorId, true, false))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("preview scope changed");
        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.PREVIEW);
        assertThat(jobs.findById(job.getId()).orElseThrow().getStatus()).isEqualTo(ReviewJobStatus.RUNNING);
        assertThat(copiedCache).exists();
    }
}
