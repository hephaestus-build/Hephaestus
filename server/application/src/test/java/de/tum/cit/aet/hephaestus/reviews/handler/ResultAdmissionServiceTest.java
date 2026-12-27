package de.tum.cit.aet.hephaestus.reviews.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.only;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.agentruns.context.HistoryCopies;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackRepairStatus;
import de.tum.cit.aet.hephaestus.mentor.context.PublicFeedbackSnapshot;
import de.tum.cit.aet.hephaestus.mentor.context.providers.PublicHistoryContentSource;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.ComposedFeedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.FeedbackTextRefusedException;
import de.tum.cit.aet.hephaestus.mentor.handler.AdmittedResultProjectionService;
import de.tum.cit.aet.hephaestus.mentor.handler.CompositionAdmissions;
import de.tum.cit.aet.hephaestus.mentor.handler.CompositionRecords;
import de.tum.cit.aet.hephaestus.mentor.handler.FeedbackCompositionService;
import de.tum.cit.aet.hephaestus.mentor.handler.composition.FeedbackPackage;
import de.tum.cit.aet.hephaestus.mentor.handler.composition.PinnedInlineAnchorQuery;
import de.tum.cit.aet.hephaestus.mentor.proxy.dto.AdmissionResponseDTO;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionContext;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackHistoryQuery;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackRepair;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStore;
import de.tum.cit.aet.hephaestus.mentor.spi.PreparedFeedback;
import de.tum.cit.aet.hephaestus.mentor.spi.PreparedPackage;
import de.tum.cit.aet.hephaestus.mentor.spi.PreparedReviewQuery;
import de.tum.cit.aet.hephaestus.mentor.spi.PrivateFeedbackProgress;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.EvidenceFileReads;
import de.tum.cit.aet.hephaestus.reviews.job.FeedbackProducerReason;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewCompositionBasis;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewCompositionBasisRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.AdmissionRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.PracticeStartRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.ResultCheckResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.SealResultsRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.review.admission.ReviewOutputService;
import de.tum.cit.aet.hephaestus.reviews.review.admission.RuntimeNonResultDTO;
import de.tum.cit.aet.hephaestus.reviews.review.admission.SubmittedResultDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmissionReceipt;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackProducer;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.HostCoverage;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeStagingStore;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeStartCheck;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemIdentityQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewProducerPin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSealed;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWriteGuard;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedTeamReviewHandoff;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamFeedbackPort;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamResults;
import de.tum.cit.aet.hephaestus.reviews.spi.WithheldItem;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.TeamItems;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityBoundary;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityRefusal;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityRefusedException;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamAiPermission;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class ResultAdmissionServiceTest extends BaseUnitTest {
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final FeedbackProducerSelection producers = legacyProducer(events);
    private final AgentRuns runs = mock(AgentRuns.class);
    private static final UUID LEASE = UUID.fromString("fafb277e-9c90-58ff-9167-1f1b3b0dce88");

    private final JsonMapper mapper = new JsonMapper();
    private final ReviewJobRepository jobs = mock(ReviewJobRepository.class);
    private final ReviewJobOutput output = mock(ReviewJobOutput.class);
    private final AdmittedResultQuery proof = mock(AdmittedResultQuery.class);
    private final ReviewJobAssignments assignments = mock(ReviewJobAssignments.class);
    private final PublicReviewEligibility publicEligibility = mock(PublicReviewEligibility.class);
    private final AttemptCopyReceipts receipts = mock(AttemptCopyReceipts.class);
    private final EvidenceFileReads reads = mock(EvidenceFileReads.class);
    private final ReviewCompositionBasisRepository bases = mock(ReviewCompositionBasisRepository.class);
    private final FeedbackStore feedback = mock(FeedbackStore.class);
    private final ReviewAssignmentStore members = mock(ReviewAssignmentStore.class);
    private final ReviewWriteGuard writeGuard = mock(ReviewWriteGuard.class);
    private final PracticeStagingStore stagingStore = mock(PracticeStagingStore.class);
    private final FeedbackRepair repairs = mock(FeedbackRepair.class);
    private final PublicHistoryContentSource history = mock(PublicHistoryContentSource.class);
    private final CompositionRecords records = mock(CompositionRecords.class);
    private final FeedbackCompositionService composition = new FeedbackCompositionService(
            feedback,
            mock(PreparedReviewQuery.class),
            records,
            mock(ResultHistoryQuery.class),
            mock(HistoryCopies.class),
            mock(FeedbackHistoryQuery.class),
            repairs,
            mock(ProductReferenceQuery.class));
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    private final ReviewJob job = RuntimeReviewTestData.job();
    private ResultAdmissionService service;
    private CompositionAdmissions answers;
    private PracticeResultStaging staging;
    private ResultCorrections corrections;
    private final ReviewSnapshotQuery reviewRows = mock(ReviewSnapshotQuery.class);

    @BeforeEach
    void setup() {
        when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        lenient()
                .when(receipts.indexLateRead(any(), any(), any()))
                .thenAnswer(call -> ((Supplier<?>) call.getArgument(1)).get());
        lenient()
                .when(feedback.compositionContext(anyLong(), any(), any()))
                .thenReturn(new FeedbackCompositionContext(null, null));
        lenient()
                .when(feedback.privateProgress(anyLong(), any(), anyLong(), any()))
                .thenReturn(PrivateFeedbackProgress.NONE);
        staging = new PracticeResultStaging(
                output,
                stagingStore,
                members,
                assignments,
                reads,
                receipts,
                bases,
                mapper,
                new PracticeCatalogInjector(mapper),
                jobs,
                producers);
        service = new ResultAdmissionService(
                jobs, proof, assignments, receipts, mapper, manager, writeGuard, staging, runs);
        answers = new CompositionAdmissions(
                service,
                runs,
                jobs,
                manager,
                proof,
                assignments,
                new AdmittedResultProjectionService(
                        assignments,
                        publicEligibility,
                        mock(PinnedInlineAnchorQuery.class),
                        mock(ProblemIdentityQuery.class),
                        mapper),
                receipts,
                history,
                composition);
        corrections = new ResultCorrections(service, staging, jobs, receipts, reviewRows, mapper, manager);
        lenient().when(jobs.databaseClock()).thenAnswer(call -> Instant.now());
        lenient().when(members.endedPractices(anyLong(), any(), any())).thenReturn(Set.of(31L));
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        job.setRunId(LEASE);
        job.setCapture(mapper.createObjectNode());
        when(jobs.findByIdAndWorkspaceId(job.getId(), 1L)).thenReturn(Optional.of(job));
        when(jobs.findCall(job.getId(), 1L)).thenAnswer(read -> Optional.of(RuntimeJobTestData.call(job)));
        when(jobs.findByIdAndWorkspaceIdForUpdate(job.getId(), 1)).thenReturn(Optional.of(job));
        when(jobs.databaseClock()).thenReturn(Instant.now());
    }

    private ResultAdmissionService.AdmissionIdentity identity() {
        return new ResultAdmissionService.AdmissionIdentity(job.getId(), 1, 0, LEASE);
    }

    @Test
    void shouldSyncAndCheckThePracticeSourcesWithNoLockBeforeTheLockedStart() {
        when(assignments.startCurrentness(job, "review-ready-work")).thenReturn(PracticeStartCheck.current());
        when(assignments.start(job, "review-ready-work", PracticeStartCheck.current()))
                .thenReturn(true);

        var started = service.start(identity(), new PracticeStartRequestDTO("review-ready-work"));

        assertThat(started.current()).isTrue();
        var order = inOrder(assignments, manager);
        order.verify(assignments).syncSources(job, "review-ready-work");
        order.verify(assignments).startCurrentness(job, "review-ready-work");
        order.verify(manager).getTransaction(any());
        order.verify(assignments).start(job, "review-ready-work", PracticeStartCheck.current());
    }

    @Test
    void shouldRefuseAStaleAttemptBeforeSyncingOrCheckingItsSources() {
        job.setRunId(UUID.randomUUID());

        assertThatThrownBy(() -> service.start(identity(), new PracticeStartRequestDTO("review-ready-work")))
                .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);

        verify(assignments, never()).syncSources(any(), any());
        verify(assignments, never()).startCurrentness(any(), any());
    }

    @Test
    void shouldStillCheckThePracticeWhenItsSourcesCannotBeSynced() {
        doThrow(new IllegalStateException("The provider cannot be reached"))
                .when(assignments)
                .syncSources(job, "review-ready-work");
        var unverifiable = new PracticeStartCheck(Currentness.UNVERIFIABLE, "OCCASION_EVIDENCE_UNAVAILABLE");
        when(assignments.startCurrentness(job, "review-ready-work")).thenReturn(unverifiable);
        when(assignments.start(job, "review-ready-work", unverifiable)).thenReturn(false);

        var started = service.start(identity(), new PracticeStartRequestDTO("review-ready-work"));

        assertThat(started.current()).isFalse();
        verify(assignments).start(job, "review-ready-work", unverifiable);
    }

    @Test
    void shouldSyncTheBasisSourcesWithNoTransactionBeforeAPackageIsPublished() {
        var basis = UUID.randomUUID();

        assertThatThrownBy(() -> answers.publishPackage(
                        identity(), new FeedbackPackage(List.of(basis), List.of(), false, null, null, null)))
                .isInstanceOf(AdmissionConflictException.class);

        var order = inOrder(assignments, manager);
        order.verify(assignments).syncBasis(1L, List.of(basis));
        order.verify(manager).getTransaction(any());
    }

    @Test
    void shouldNotSyncWhenAPackageIsOnlyChecked() {
        assertThatThrownBy(() -> answers.checkPackage(
                        identity(),
                        new FeedbackPackage(List.of(UUID.randomUUID()), List.of(), false, null, null, null)))
                .isInstanceOf(AdmissionConflictException.class);

        verify(assignments, never()).syncBasis(anyLong(), any());
    }

    @Test
    void shouldAcceptALiveDatabaseLeaseWhenTheServerClockIsAhead() {
        var databaseNow = Instant.now().minusSeconds(7200);
        when(jobs.databaseClock()).thenReturn(databaseNow);

        assertThat(service.ownedJob(identity())).isSameAs(job);
    }

    @Test
    void shouldRejectAnAttemptWhoseRunLeaseExpiredOnTheDatabaseClock() {
        // The run's fence refuses a lease that its database clock has passed, whatever the server's clock says.
        doThrow(new StaleRunException(new AgentRunFence(LEASE, 1, 1)))
                .when(runs)
                .requireCurrent(any());

        assertThatThrownBy(() -> service.ownedJob(identity()))
                .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
    }

    @Test
    void shouldPrepareOneAtomicPackageAndReturnItsCanonicalReceipt() {
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("admitted");
        var assignment = RuntimeReviewTestData.assignment(5L, null);
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, assignment));
        UUID resultId = UUID.randomUUID();
        var candidate = mock(ResultCandidate.class);
        when(candidate.developerId()).thenReturn(5L);
        when(proof.forAttempt(1, job.getReviewId(), job.getId(), 0))
                .thenReturn(List.of(new AdmittedResultSnapshot(resultId, candidate, List.of())));
        UUID feedbackId = FeedbackIds.onWork(1, job.getReviewId(), 5);
        Instant preparedAt = Instant.parse("2026-10-14T06:00:00Z");
        when(feedback.prepareAll(eq(1L), eq(job.getReviewId()), any(), isNull()))
                .thenReturn(new PreparedPackage(
                        "package-digest",
                        preparedAt,
                        List.of(new PreparedFeedback(feedbackId, "piece-digest", preparedAt))));
        var request = new FeedbackPackage(
                List.of(resultId),
                List.of(new ComposedFeedback(
                        FeedbackDestination.ON_WORK,
                        List.of(resultId),
                        "Use clear names.",
                        List.of(),
                        null,
                        new FeedbackCompositionTrace(
                                List.of(new FeedbackCompositionTrace.CopySupport(
                                        FeedbackCopyKind.SUMMARY,
                                        0,
                                        List.of(new FeedbackCompositionTrace.Support(resultId, null)))),
                                List.of(),
                                null,
                                null),
                        null)),
                true,
                null,
                null,
                null);
        var response = answers.publishPackage(identity(), request);
        assertThat(response.pieces().stream().map(PreparedFeedback::feedbackId).toList())
                .containsExactly(feedbackId);
        assertThat(response.packageDigest()).isEqualTo("package-digest");
        assertThat(response.preparedAt()).isEqualTo(preparedAt);
        verify(feedback).prepareAll(eq(1L), eq(job.getReviewId()), any(), isNull());
        verify(feedback, never()).compositionContext(anyLong(), any(), any());
        verify(records).publicReviewAccepted(1, job.getReviewId(), job.getId(), 0, preparedAt, "package-digest");
    }

    @Test
    void shouldRejectAnOldWorkerAttemptBeforePreparingAnything() {
        var stale = new ResultAdmissionService.AdmissionIdentity(job.getId(), 1, 1, LEASE);
        assertThatThrownBy(() -> answers.publishPackage(
                        stale, new FeedbackPackage(List.of(), List.of(), false, null, null, null)))
                .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
        verifyNoInteractions(feedback, proof);
    }

    @Test
    void shouldKeepTheSealButReadNoHistoryWhenTheRecheckAfterTheSealRefuses() {
        var assignment = RuntimeReviewTestData.assignment(5L, null);
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, assignment));
        when(assignments.load(job)).thenReturn(List.of(assignment));
        var request = new SealResultsRequestDTO(3, job.getReviewId(), job.getId(), 0);
        var writes = new AtomicInteger();
        when(output.seal(job, List.of())).thenAnswer(call -> {
            writes.incrementAndGet();
            return new AdmissionReceipt(List.of(), List.of());
        });
        var refused = new AuthorityRefusedException(new AuthorityRefusal(
                AuthorityBoundary.CONTEXT_READ, AuthorityRefusal.Reason.WORKSPACE_AUTHORITY_NARROWED));

        assertThatThrownBy(() -> answers.admit(identity(), request, () -> {
                    throw refused;
                }))
                .isSameAs(refused);

        assertThat(writes.get()).as("the seal committed before the recheck").isEqualTo(1);
        verify(proof, never()).forAttempt(anyLong(), any(), any(), anyInt());
    }

    @Test
    void shouldReadNoPrivateFeedbackWhenTheRecheckUnderThePrivateReadsLocksRefuses() {
        var assignment = RuntimeReviewTestData.assignment(5L, null);
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, assignment));
        when(assignments.load(job)).thenReturn(List.of(assignment));
        var admitted = List.of(new AdmittedResultSnapshot(
                UUID.randomUUID(),
                new ResultCandidate(
                        31,
                        32,
                        20,
                        "docs:one",
                        5L,
                        ResultOutcome.NOT_MET,
                        "Names hide intent",
                        "The names do not say what they hold.",
                        new ResultEvidence(List.of(), null, null, List.of()),
                        null,
                        new HostCoverage(true, List.of(), 0, 0, 0, List.of()),
                        List.of()),
                List.of()));
        when(proof.forAttempt(1, job.getReviewId(), job.getId(), 0)).thenReturn(admitted);
        when(publicEligibility.publicResultIds(job, admitted)).thenReturn(Set.of());
        when(output.seal(job, List.of())).thenReturn(new AdmissionReceipt(List.of(), List.of()));
        var request = new SealResultsRequestDTO(3, job.getReviewId(), job.getId(), 0);
        var refused = new AuthorityRefusedException(new AuthorityRefusal(
                AuthorityBoundary.CONTEXT_READ, AuthorityRefusal.Reason.WORKSPACE_AUTHORITY_NARROWED));
        var rechecks = new AtomicInteger();

        // The first recheck, after the seal, passes; authority narrows while the private read waits for its locks.
        assertThatThrownBy(() -> answers.admit(identity(), request, () -> {
                    if (rechecks.incrementAndGet() > 1) throw refused;
                }))
                .isSameAs(refused);

        assertThat(rechecks.get())
                .as("the recheck also refuses the answer without private feedback")
                .isEqualTo(3);
        verify(feedback, never()).compositionContext(anyLong(), any(), any());
    }

    @Test
    void shouldAnswerWithThePublicResultsWhenThePrivateReadFails() {
        var admitted = admittedReview();
        when(feedback.compositionContext(anyLong(), any(), any()))
                .thenThrow(new IllegalStateException("The earlier feedback cannot be read"));

        var answer = answers.admittedResponse(job);

        assertThat(answer.admitted()).singleElement().satisfies(result -> {
            assertThat(result.resultId()).isEqualTo(admitted.getFirst().id());
            assertThat(result.publicEligible()).isTrue();
        });
        assertThat(answer.practicePageSupport()).isNull();
        assertThat(answer.conversationEligibility()).isNull();
        assertThat(answer.privateHistory()).isNull();
    }

    @Test
    void shouldRefuseAnAttemptThatLostItsLeaseWhileThePrivateReadFailed() {
        admittedReview();
        when(feedback.compositionContext(anyLong(), any(), any())).thenAnswer(call -> {
            job.setRunId(UUID.randomUUID());
            throw new IllegalStateException("The earlier feedback cannot be read");
        });

        assertThatThrownBy(() -> answers.admittedResponse(job))
                .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
    }

    @Test
    void shouldTellWhyThePrivateReadOfACompositionFailed() {
        admittedReview();
        var failure = new IllegalStateException("The earlier feedback cannot be read");
        when(feedback.compositionContext(anyLong(), any(), any())).thenThrow(failure);

        assertThat(answers.beforeAnswers(job).privateFailure()).isSameAs(failure);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRefuseALinkOnTheWorkThatOnlyAPrivateResultQuotes(boolean publish) {
        var admitted = admittedReview("See https://internal.example/run/7");
        var request = onWork(admitted.getFirst().id(), "See https://internal.example/run/7 for the cause.");

        assertThatThrownBy(() -> {
                    if (publish) answers.publishPackage(identity(), request);
                    else answers.checkPackage(identity(), request);
                })
                .isInstanceOfSatisfying(
                        FeedbackTextRefusedException.class,
                        refused -> assertThat(refused.rule()).isEqualTo("LINK"));
    }

    private static FeedbackPackage onWork(UUID resultId, String body) {
        return new FeedbackPackage(
                List.of(resultId),
                List.of(new ComposedFeedback(
                        FeedbackDestination.ON_WORK,
                        List.of(resultId),
                        body,
                        List.of(),
                        null,
                        new FeedbackCompositionTrace(
                                List.of(new FeedbackCompositionTrace.CopySupport(
                                        FeedbackCopyKind.SUMMARY,
                                        0,
                                        List.of(new FeedbackCompositionTrace.Support(resultId, null)))),
                                List.of(),
                                null,
                                null),
                        null)),
                true,
                null,
                null,
                null);
    }

    private List<AdmittedResultSnapshot> admittedReview() {
        return admittedReview(null);
    }

    /**
     * An admitted item review of the job with one result that may speak on the work, then, when {@code privateQuote} is
     * given, one that may not and whose evidence quotes it.
     */
    private List<AdmittedResultSnapshot> admittedReview(@Nullable String privateQuote) {
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("admitted");
        var assignment = RuntimeReviewTestData.assignment(5L, null);
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, assignment));
        when(assignments.load(job)).thenReturn(List.of(assignment));
        var admitted = new ArrayList<AdmittedResultSnapshot>();
        admitted.add(notMet(List.of()));
        if (privateQuote != null)
            admitted.add(notMet(List.of(new EvidenceCitation(
                    new SourceKind("docs.document"),
                    "document.md",
                    "document.md",
                    null,
                    null,
                    1,
                    1,
                    privateQuote,
                    null,
                    null))));
        when(proof.forAttempt(1, job.getReviewId(), job.getId(), 0)).thenReturn(admitted);
        when(publicEligibility.publicResultIds(job, admitted))
                .thenReturn(Set.of(admitted.getFirst().id()));
        return admitted;
    }

    private static AdmittedResultSnapshot notMet(List<EvidenceCitation> citations) {
        return new AdmittedResultSnapshot(
                UUID.randomUUID(),
                new ResultCandidate(
                        31,
                        32,
                        20,
                        "docs:one",
                        5L,
                        ResultOutcome.NOT_MET,
                        "Names hide intent",
                        "The names do not say what they hold.",
                        new ResultEvidence(citations, null, null, List.of()),
                        null,
                        new HostCoverage(true, List.of(), 0, 0, 0, List.of()),
                        List.of()),
                List.of());
    }

    @Test
    void shouldKeepAdmissionIdempotentAndRejectChangedPayload() {
        var assignment = RuntimeReviewTestData.assignment(5L, null);
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, assignment));
        when(assignments.load(job)).thenReturn(List.of(assignment));
        when(proof.forAttempt(1, job.getReviewId(), job.getId(), 0)).thenReturn(List.of());
        when(publicEligibility.publicResultIds(job, List.of())).thenReturn(Set.of());
        var request = new SealResultsRequestDTO(3, job.getReviewId(), job.getId(), 0);
        var writes = new AtomicInteger();
        when(output.seal(job, List.of())).thenAnswer(call -> {
            writes.incrementAndGet();
            return new AdmissionReceipt(List.of(), List.of());
        });
        answers.admit(identity(), request, () -> {});
        answers.admit(identity(), request, () -> {});
        assertThat(writes.get()).isEqualTo(1);
        job.setAdmissionDigest("another-payload");
        assertThatThrownBy(() -> answers.admit(identity(), request, () -> {}))
                .isInstanceOf(AdmissionConflictException.class);
    }

    @Test
    void shouldBoundRetainedWriterInputsByTheirOriginalOccasionDeadline() {
        var deadline = Instant.now().plusSeconds(3600);
        var request = admissionWithRetainedInputs(deadline);
        var copyId = UUID.randomUUID();
        when(receipts.completeReceipt(identity())).thenReturn(Optional.of(copyId));
        when(receipts.holdVouchingReceipt(identity(), copyId)).thenReturn(true);
        when(reads.originalCompositionInputs(identity()))
                .thenReturn(
                        Optional.of(Map.of("context/original.txt", "Original work".getBytes(StandardCharsets.UTF_8))));

        answers.admit(identity(), request, () -> {});

        var saved = ArgumentCaptor.forClass(ReviewCompositionBasis.class);
        verify(bases).save(saved.capture());
        assertThat(saved.getValue().getExpiresAt()).isEqualTo(deadline);
        assertThat(saved.getValue().getCopyId()).isEqualTo(copyId);
        assertThat(saved.getValue().getPayload().path("files").has("context/original.txt"))
                .isTrue();
    }

    @Test
    void shouldKeepNoNewWriterInputCopyAfterTheOccasionDeadline() {
        var request = admissionWithRetainedInputs(Instant.now().minusSeconds(1));

        answers.admit(identity(), request, () -> {});

        verify(bases, never()).save(any());
    }

    @Test
    void shouldKeepTheExistingWriterRetentionForWorkWithoutARetainedOccasion() {
        var request = admissionWithRetainedInputs(null);
        var copyId = UUID.randomUUID();
        when(receipts.completeReceipt(identity())).thenReturn(Optional.of(copyId));
        when(receipts.holdVouchingReceipt(identity(), copyId)).thenReturn(true);
        when(reads.originalCompositionInputs(identity()))
                .thenReturn(
                        Optional.of(Map.of("context/current.txt", "Current work".getBytes(StandardCharsets.UTF_8))));
        var before = Instant.now();

        answers.admit(identity(), request, () -> {});

        var after = Instant.now();
        var saved = ArgumentCaptor.forClass(ReviewCompositionBasis.class);
        verify(bases).save(saved.capture());
        assertThat(saved.getValue().getExpiresAt())
                .isBetween(before.plus(ReviewCompositionBasis.RETENTION), after.plus(ReviewCompositionBasis.RETENTION));
    }

    @Test
    void shouldAdmitWithAKeptBasisWithoutBuildingTheMissingFolder() {
        var request = admissionWithRetainedInputs(null);
        var earlierCopy = UUID.randomUUID();
        var candidate = mock(ResultCandidate.class);
        var staged = stagedCandidate(
                RuntimeReviewTestData.assignment(5L, null),
                candidate,
                earlierCopy,
                Instant.now().plusSeconds(3600));
        when(stagingStore.staged(1, job.getReviewId(), job.getId())).thenReturn(List.of(staged));
        when(receipts.vouchesForOriginalCopy(earlierCopy, job.getId(), 1L, 0)).thenReturn(true);
        when(output.seal(job, List.of(candidate))).thenReturn(new AdmissionReceipt(List.of(), List.of()));
        var basis = new ReviewCompositionBasis();
        basis.setCopyId(UUID.randomUUID());
        basis.setExpiresAt(Instant.now().plusSeconds(3600));
        var snapshot = EvidenceSnapshotFixtures.snapshot(mapper);
        var source = EvidenceSnapshotFixtures.availableSource(snapshot, "docs.document.core", null);
        EvidenceSnapshotFixtures.file(snapshot, source, "context/body.txt", "a".repeat(64));
        var payload = mapper.createObjectNode();
        payload.putObject("files")
                .put(
                        SandboxLayout.MANIFEST_PATH,
                        Base64.getEncoder().encodeToString(mapper.writeValueAsBytes(snapshot.path("manifest"))));
        basis.setPayload(payload);
        when(bases.findByWorkspaceIdAndJobId(1L, job.getId())).thenReturn(Optional.of(basis));
        when(receipts.vouchesForOriginalCopy(basis.getCopyId(), job.getId(), 1L, 0))
                .thenReturn(true);

        answers.admit(identity(), request, () -> {});

        assertThat(ResultAdmissionService.isAdmitted(job)).isTrue();
        assertThat(basis.getAdmissionDigest()).isEqualTo(job.getAdmissionDigest());
        verify(receipts, never()).ensureAttemptFolder(any(ResultAdmissionService.AdmissionIdentity.class));
        // Later calls read the kept files and what the staged copy cited, so the seal's receipt names both captures'
        // writers.
        verify(receipts).adoptWriters(identity(), List.of(basis.getCopyId(), earlierCopy));
    }

    private SealResultsRequestDTO admissionWithRetainedInputs(@Nullable Instant deadline) {
        var assignment = RuntimeReviewTestData.assignment(5L, null);
        var original = RuntimeReviewTestData.review(ReviewKind.ITEM, assignment);
        var review = deadline == null
                ? original
                : new ReviewSnapshot(
                        original.id(),
                        original.workspaceId(),
                        original.item(),
                        original.kind(),
                        original.version(),
                        ReviewOrigin.EVENT,
                        original.rolloutRevision(),
                        original.practices(),
                        UUID.randomUUID(),
                        deadline);
        when(assignments.review(job)).thenReturn(review);
        when(assignments.load(job)).thenReturn(List.of(assignment));
        when(proof.forAttempt(1, job.getReviewId(), job.getId(), 0)).thenReturn(List.of());
        when(publicEligibility.publicResultIds(job, List.of())).thenReturn(Set.of());
        var request = new SealResultsRequestDTO(3, job.getReviewId(), job.getId(), 0);
        when(output.seal(job, List.of())).thenReturn(new AdmissionReceipt(List.of(), List.of()));
        return request;
    }

    @Test
    void completedEmptyPublicCompositionRecordsAcceptanceWithoutInventingFeedback() {
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("admitted");
        when(assignments.review(job))
                .thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, RuntimeReviewTestData.assignment(5L, null)));
        var acceptedAt = Instant.parse("2026-10-14T10:00:00Z");
        when(feedback.prepareAll(1, job.getReviewId(), List.of(), null))
                .thenReturn(new PreparedPackage("empty-package", acceptedAt, List.of()));
        var response =
                answers.publishPackage(identity(), new FeedbackPackage(List.of(), List.of(), true, null, null, null));
        assertThat(response.pieces().stream().map(PreparedFeedback::feedbackId).toList())
                .isEmpty();
        verify(records).publicReviewAccepted(1, job.getReviewId(), job.getId(), 0, acceptedAt, "empty-package");
    }

    @Test
    void privateOnlyPreparationDoesNotRecordPublicAcceptance() {
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("admitted");
        when(assignments.review(job))
                .thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, RuntimeReviewTestData.assignment(5L, null)));
        var acceptedAt = Instant.parse("2026-10-14T10:00:00Z");
        when(feedback.prepareAll(1, job.getReviewId(), List.of(), null))
                .thenReturn(new PreparedPackage("empty-package", acceptedAt, List.of()));
        answers.publishPackage(identity(), new FeedbackPackage(List.of(), List.of(), false, null, null, null));
        verifyNoInteractions(records);
    }

    @Test
    void shouldReadPrivateProgressPerDestinationForTheAdmittedResults() {
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("admitted");
        when(assignments.review(job))
                .thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, RuntimeReviewTestData.assignment(5L, null)));
        UUID carded = UUID.randomUUID(), pending = UUID.randomUUID();
        var admitted =
                List.of(admitted(carded, 11, ResultOutcome.NOT_MET), admitted(pending, 12, ResultOutcome.NOT_MET));
        when(proof.forAttempt(1, job.getReviewId(), job.getId(), 0)).thenReturn(admitted);
        var progress = new PrivateFeedbackProgress(
                Set.of(carded), 1, 0, Map.of(FeedbackDestination.PRACTICE_PAGE, Set.of(carded)));
        when(feedback.privateProgress(1, job.getReviewId(), 5, List.of(carded, pending)))
                .thenReturn(progress);

        assertThat(answers.privateProgress(job).decidedByDestination())
                .as("a page card decides its practice on the page only")
                .containsExactly(Map.entry(FeedbackDestination.PRACTICE_PAGE, Set.of(carded)));
    }

    private void submittedVersionEnded() {
        when(writeGuard.holdsEndedVersion(1, job.getReviewId())).thenReturn(true);
    }

    private AdmissionRequestDTO checked(String summary) {
        return new AdmissionRequestDTO(
                SandboxLayout.PRACTICE_CONTRACT_VERSION,
                job.getReviewId(),
                job.getId(),
                0,
                List.of(new SubmittedResultDTO(
                        "clear-names",
                        "2",
                        "docs:one",
                        mapper.createObjectNode().put("summary", summary),
                        List.of())),
                List.of(),
                null);
    }

    /** The repository's targeted capture write, applied to the entity as the database would apply it. */
    private void recordCorrectionsOnTheJob() {
        when(jobs.recordCorrection(eq(job.getId()), eq(1L), eq(0), eq(LEASE), any()))
                .thenAnswer(call -> {
                    var capture = (ObjectNode) Objects.requireNonNull(job.getCapture());
                    capture.withArray(ResultCorrections.CORRECTIONS)
                            .addAll(mapper.readTree(call.<String>getArgument(4))
                                    .valueStream()
                                    .toList());
                    return 1;
                });
    }

    private void reviewOf(String kind) {
        when(reviewRows.audienceFacts(1, job.getReviewId()))
                .thenReturn(Optional.of(new ReviewSnapshotQuery.AudienceFacts(
                        ReviewKind.ITEM,
                        ReviewOrigin.REQUEST,
                        new ItemRef(1, 5, new ItemKind(kind), 20L, null, null),
                        null)));
    }

    /** Each pass over a team's work can use one, and a pass that sends an earlier candidate again takes no other. */
    @Test
    void shouldGrantAPracticeOfATeamsWorkACorrectionForEachPassAndNoMore() {
        recordCorrectionsOnTheJob();
        reviewOf("team.board");
        when(output.check(eq(job), any()))
                .thenReturn(List.of(new ReviewOutputService.Refused(
                        CandidateRefusal.CITATION_ELEMENT_UNRESOLVED, "they cross [12:8] lines 8-9")));

        assertThat(Stream.of("first", "first", "second", "second", "first", "third", "fourth", "third", "second")
                        .map(summary -> corrections
                                .check(identity(), checked(summary), false)
                                .correctable()))
                .containsExactly(true, true, true, true, true, true, false, true, true);

        verify(jobs, times(3)).recordCorrection(eq(job.getId()), eq(1L), eq(0), eq(LEASE), any());
    }

    @Test
    void shouldGrantOneCorrectionPerPracticeAndAnswerARepeatOfTheSameCandidateAsTheGrantDid() {
        recordCorrectionsOnTheJob();
        reviewOf("scm.pull_request");
        var request = checked("Every interactive element has a visible text label");
        var other = checked("The Borrow button has a visible text label");
        when(output.check(eq(job), any()))
                .thenReturn(List.of(
                        new ReviewOutputService.Refused(
                                CandidateRefusal.CITATION_ELEMENT_UNRESOLVED, "they cross [12:8] lines 8-9"),
                        new ReviewOutputService.Refused(
                                CandidateRefusal.MET_ON_INCOMPLETE_CAPTURE, "team.work.elements left out HIDDEN")));

        var first = corrections.check(identity(), request, false);
        // The runner lost the first answer to a timeout and asks again with the same candidate.
        var repeat = corrections.check(identity(), request, false);
        var another = corrections.check(identity(), other, false);

        assertThat(first.correctable()).isTrue();
        assertThat(first.refusals())
                .extracting(ResultCheckResponseDTO.Refusal::reason)
                .containsExactly("citation_element_unresolved", "met_on_incomplete_capture");
        assertThat(repeat.correctable())
                .as("the same candidate keeps its grant")
                .isTrue();
        assertThat(repeat.refusals()).isEqualTo(first.refusals());
        assertThat(another.correctable())
                .as("a practice of a pull request gets one correction")
                .isFalse();
        verify(jobs).recordCorrection(eq(job.getId()), eq(1L), eq(0), eq(LEASE), any());
        var granted = Objects.requireNonNull(job.getCapture()).path(ResultCorrections.CORRECTIONS);
        assertThat(granted.size()).isOne();
        assertThat(granted.get(0).path("practiceSlug").asString()).isEqualTo("clear-names");
        assertThat(granted.get(0).path("candidateDigest").asString()).hasSize(64);
        assertThat(granted.get(0).path("refusals").valueStream().map(JsonNode::asString))
                .containsExactly("citation_element_unresolved", "met_on_incomplete_capture");
        verifyNoInteractions(stagingStore, members);
        verify(jobs, never()).saveAndFlush(any());
    }

    private AdmissionRequestDTO problem(String summary, String... bases) {
        var request = checked(summary);
        var candidate = (ObjectNode) request.results().getFirst().candidate();
        candidate.put("outcome", "NOT_MET");
        var problems = candidate.putArray("problems");
        for (String basis : bases) problems.addObject().putObject("basis").put("type", basis);
        return request;
    }

    @Test
    void shouldGrantOneFollowUpOnlyForIntroducedProblemsWithOnlyAbsenceRefusals() {
        recordCorrectionsOnTheJob();
        reviewOf("scm.pull_request");
        var absence = new ReviewOutputService.Refused(CandidateRefusal.ABSENCE_NOT_SEARCHED, "No check exists");
        var other = new ReviewOutputService.Refused(CandidateRefusal.QUOTE_UNVERIFIED, "The quote differs");
        when(output.check(eq(job), any())).thenReturn(List.of(absence));
        assertThat(corrections.check(identity(), checked("first"), false).correctable())
                .isTrue();
        var grants = Objects.requireNonNull(job.getCapture()).path(ResultCorrections.CORRECTIONS);
        // Earlier captures have no followUp field.
        assertThat(grants.path(0).has("followUp")).isFalse();
        assertThat(corrections
                        .check(identity(), problem("mixed basis", "introduced", "duty"), true)
                        .correctable())
                .isFalse();
        var met = problem("Met", "introduced");
        ((ObjectNode) met.results().getFirst().candidate()).put("outcome", "MET");
        assertThat(corrections.check(identity(), met, true).correctable()).isFalse();
        when(output.check(eq(job), any())).thenReturn(List.of(absence, other));
        assertThat(corrections
                        .check(identity(), problem("mixed refusal", "introduced"), true)
                        .correctable())
                .isFalse();
        when(output.check(eq(job), any())).thenReturn(List.of(other));
        assertThat(corrections
                        .check(identity(), problem("quote", "introduced"), true)
                        .correctable())
                .isFalse();
        when(output.check(eq(job), any())).thenReturn(List.of(absence));
        var revised = problem("revised", "introduced");
        var answer = corrections.check(identity(), revised, true);
        assertThat(answer.correctable()).isTrue();
        assertThat(corrections.check(identity(), revised, true)).isEqualTo(answer);
        assertThat(corrections
                        .check(identity(), problem("third", "introduced"), true)
                        .correctable())
                .isFalse();
        assertThat(grants.size()).isEqualTo(2);
        assertThat(grants.path(1).path("followUp").asBoolean()).isTrue();
    }

    @Test
    void shouldRequireAnEarlierAbsenceGrantForAFollowUp() {
        recordCorrectionsOnTheJob();
        reviewOf("scm.pull_request");
        var absence = new ReviewOutputService.Refused(CandidateRefusal.ABSENCE_NOT_SEARCHED, "No check exists");
        var quote = new ReviewOutputService.Refused(CandidateRefusal.QUOTE_UNVERIFIED, "The quote differs");
        when(output.check(eq(job), any())).thenReturn(List.of(absence));
        assertThat(corrections
                        .check(identity(), problem("before", "introduced"), true)
                        .correctable())
                .isFalse();
        when(output.check(eq(job), any())).thenReturn(List.of(quote));
        assertThat(corrections.check(identity(), checked("first"), false).correctable())
                .isTrue();
        when(output.check(eq(job), any())).thenReturn(List.of(absence));
        assertThat(corrections
                        .check(identity(), problem("after", "introduced"), true)
                        .correctable())
                .isFalse();
        verify(jobs).recordCorrection(eq(job.getId()), eq(1L), eq(0), eq(LEASE), any());
    }

    @Test
    void shouldKeepAllThreeFirstGrantsAfterAFollowUpOnTeamWork() {
        recordCorrectionsOnTheJob();
        reviewOf("team.board");
        when(output.check(eq(job), any()))
                .thenReturn(List.of(new ReviewOutputService.Refused(
                        CandidateRefusal.CONSULTED_SOURCE_UNREAD, "The search is missing")));
        assertThat(corrections.check(identity(), checked("first"), false).correctable())
                .isTrue();
        when(output.check(eq(job), any()))
                .thenReturn(List.of(new ReviewOutputService.Refused(
                        CandidateRefusal.ABSENCE_HITS_UNEXPLAINED, "The search found hits")));
        assertThat(corrections.check(identity(), problem("duty", "duty"), true).correctable())
                .isFalse();
        assertThat(corrections
                        .check(identity(), problem("second", "introduced"), false)
                        .correctable())
                .isTrue();
        assertThat(corrections
                        .check(identity(), problem("revised", "introduced"), true)
                        .correctable())
                .isTrue();
        assertThat(corrections.check(identity(), checked("third"), false).correctable())
                .isTrue();
        assertThat(corrections.check(identity(), checked("fourth"), false).correctable())
                .isFalse();
        var grants = Objects.requireNonNull(job.getCapture()).path(ResultCorrections.CORRECTIONS);
        assertThat(grants.path(1).has("followUp")).isFalse();
        assertThat(grants.path(2).path("followUp").asBoolean()).isTrue();
    }

    @Test
    void shouldRecordNoCorrectionWhenTheCheckFindsNothingToCorrect() {
        when(output.check(eq(job), any())).thenReturn(List.of());

        var check = corrections.check(identity(), checked("The Borrow button has a visible text label"), false);

        assertThat(check.correctable()).isFalse();
        assertThat(check.refusals()).isEmpty();
        verify(jobs, never()).recordCorrection(any(), anyLong(), anyInt(), any(), any());
        verify(jobs, never()).saveAndFlush(any());
    }

    @Test
    void shouldStoreNothingWhenAPracticeIsStagedAfterItsSubmittedVersionEnded() {
        submittedVersionEnded();
        var request = new AdmissionRequestDTO(
                SandboxLayout.PRACTICE_CONTRACT_VERSION,
                job.getReviewId(),
                job.getId(),
                0,
                List.of(),
                List.of(new RuntimeNonResultDTO("clear-names", ReviewStopReason.BUDGET)),
                null);

        var first = service.stage(identity(), request);

        assertThat(service.stage(identity(), request)).isEqualTo(first);
        assertThat(first.practiceSlug()).isEqualTo("clear-names");
        verifyNoInteractions(stagingStore, output);
        verify(jobs, never()).saveAndFlush(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"sealUnmeasured", "sealIfComplete", "finishInterrupted"})
    void shouldAnnounceOnlyTheObservationsProducerWhenTheSubmittedVersionEnded(String seal) {
        var assignment = RuntimeReviewTestData.assignment(5L, null);
        when(assignments.load(job)).thenReturn(List.of(assignment));
        submittedVersionEnded();
        when(assignments.withholdEndedVersion(job))
                .thenReturn(List.of(new WithheldItem(
                        assignment.id().practiceId(), assignment.id().itemId(), "VERSION_UNAVAILABLE")));

        switch (seal) {
            case "sealUnmeasured" ->
                assertThat(service.sealUnmeasured(identity(), sealRequest())).isFalse();
            case "sealIfComplete" ->
                assertThat(service.sealIfComplete(identity())).isTrue();
            default -> service.finishInterrupted(identity(), ReviewStopReason.TIMED_OUT);
        }

        assertThat(ResultAdmissionService.isAdmitted(job)).isTrue();
        assertThat(job.getFeedbackProducer()).isEqualTo(FeedbackProducer.OBSERVATIONS);
        var capture = Objects.requireNonNull(job.getCapture());
        assertThat(capture.path("withheld").get(0).path("reason").asString()).isEqualTo("VERSION_UNAVAILABLE");
        assertThat(capture.path("admittedStaged").asBoolean(true)).isFalse();
        var order = inOrder(writeGuard);
        order.verify(writeGuard).holdsEndedVersion(1, job.getReviewId());
        order.verify(writeGuard).lock(1, job.getReviewId());
        verifyNoInteractions(output, stagingStore);
        verify(events, only())
                .publishEvent(new ReviewProducerChosen(
                        job.getId(),
                        job.getReviewId(),
                        job.getWorkspaceId(),
                        FeedbackProducer.OBSERVATIONS,
                        FeedbackProducerReason.TEAM_MENTORING_OFF));
        verify(members, never()).fail(anyLong(), any(), any(), any(), any());
    }

    @Test
    void shouldAnswerARepeatedSealAsBeforeWhenTheSubmittedVersionEndedSince() {
        sealable();
        when(output.seal(job, List.of())).thenReturn(new AdmissionReceipt(List.of(), List.of()));
        service.sealUnmeasured(identity(), sealRequest());
        var admitted = Objects.requireNonNull(job.getCapture()).deepCopy();
        submittedVersionEnded();

        assertThat(service.sealUnmeasured(identity(), sealRequest())).isFalse();

        assertThat(job.getCapture()).isEqualTo(admitted);
        verify(assignments, never()).withholdEndedVersion(any());
    }

    private ReviewAssignmentSnapshot sealable() {
        var assignment = RuntimeReviewTestData.assignment(5L, null);
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, assignment));
        when(assignments.load(job)).thenReturn(List.of(assignment));
        when(proof.forAttempt(1, job.getReviewId(), job.getId(), 0)).thenReturn(List.of());
        when(publicEligibility.publicResultIds(job, List.of())).thenReturn(Set.of());
        return assignment;
    }

    private SealResultsRequestDTO sealRequest() {
        return new SealResultsRequestDTO(SandboxLayout.PRACTICE_CONTRACT_VERSION, job.getReviewId(), job.getId(), 0);
    }

    /** A staged practice whose evidence copy {@code copyId} is kept until {@code expiresAt}. */
    private PracticeStagingStore.StagedPractice stagedCandidate(
            ReviewAssignmentSnapshot assignment, ResultCandidate candidate, UUID copyId, Instant expiresAt) {
        var evidence =
                mapper.createObjectNode().put("copyId", copyId.toString()).put("expiresAt", expiresAt.toString());
        return new PracticeStagingStore.StagedPractice(assignment.id(), 0, "staged", candidate, evidence, null);
    }

    /** The staged practice as the staging store keeps it after it refused the evidence copy. */
    private PracticeStagingStore.StagedPractice refusedCopy(ReviewAssignmentSnapshot assignment) {
        return new PracticeStagingStore.StagedPractice(
                assignment.id(), 0, "staged", null, mapper.createObjectNode(), "COPY_AUTHORITY_UNAVAILABLE");
    }

    @Test
    void shouldRefuseToSealWhenAnAssignmentIsStillOpen() {
        var assignment = sealable();
        when(assignments.open(job)).thenReturn(List.of(assignment));
        // A seal that ignored the open assignment would succeed, so the test fails as a missing conflict.
        lenient().when(output.seal(job, List.of())).thenReturn(new AdmissionReceipt(List.of(), List.of()));

        assertThatThrownBy(() -> answers.admit(identity(), sealRequest(), () -> {}))
                .isInstanceOf(AdmissionConflictException.class);

        assertThat(ResultAdmissionService.isAdmitted(job)).isFalse();
        verify(output, never()).seal(any(), any());
    }

    @Test
    void shouldRefuseAReplayedSealWhenTheJobContinuesAnEarlierAttempt() {
        sealable();
        ReflectionTestUtils.setField(job, "attempt", 1);
        var continuing = new ResultAdmissionService.AdmissionIdentity(job.getId(), 1, 1, LEASE);
        var request =
                new SealResultsRequestDTO(SandboxLayout.PRACTICE_CONTRACT_VERSION, job.getReviewId(), job.getId(), 1);
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest(ProvenanceDigest.sha256Hex(mapper.writeValueAsBytes(request)));

        assertThatThrownBy(() -> answers.admit(continuing, request, () -> {}))
                .isInstanceOf(AdmissionConflictException.class);
    }

    @Test
    void shouldRefuseTheEvidenceCopyAndWithholdThePracticeWhenTheCopyExpired() {
        var assignment = sealable();
        var copy = UUID.randomUUID();
        var candidate = mock(ResultCandidate.class);
        var expired = Instant.now().minusSeconds(60);
        var nonResult = new PracticeStagingStore.StagedPractice(
                assignment.id(), 0, "non-result", null, mapper.createObjectNode(), null);
        when(stagingStore.staged(1, job.getReviewId(), job.getId()))
                .thenReturn(List.of(nonResult, stagedCandidate(assignment, candidate, copy, expired)))
                .thenReturn(List.of(refusedCopy(assignment)));
        when(receipts.vouchesForOriginalCopy(copy, job.getId(), 1L, 0)).thenReturn(true);
        when(output.seal(job, List.of())).thenReturn(new AdmissionReceipt(List.of(), List.of()));

        var response = answers.admit(identity(), sealRequest(), () -> {});

        verify(stagingStore).refuseCopy(1, job.getId(), 0, assignment.id());
        assertThat(response.withheld())
                .containsExactly(new AdmissionResponseDTO.Withheld("clear-names", "2", "COPY_AUTHORITY_UNAVAILABLE"));
    }

    @Test
    void shouldRefuseTheEvidenceCopyWhenThisServerCannotVouchForIt() {
        var assignment = sealable();
        var copy = UUID.randomUUID();
        var candidate = mock(ResultCandidate.class);
        var staged = stagedCandidate(assignment, candidate, copy, Instant.now().plusSeconds(3600));
        when(stagingStore.staged(1, job.getReviewId(), job.getId()))
                .thenReturn(List.of(staged))
                .thenReturn(List.of(refusedCopy(assignment)));
        when(receipts.vouchesForOriginalCopy(copy, job.getId(), 1L, 0)).thenReturn(false);
        when(output.seal(job, List.of())).thenReturn(new AdmissionReceipt(List.of(), List.of()));

        var response = answers.admit(identity(), sealRequest(), () -> {});

        verify(stagingStore).refuseCopy(1, job.getId(), 0, assignment.id());
        assertThat(response.withheld())
                .containsExactly(new AdmissionResponseDTO.Withheld("clear-names", "2", "COPY_AUTHORITY_UNAVAILABLE"));
    }

    @Test
    void shouldKeepTheEvidenceCopyWhenItIsVouchedForAndUnexpired() {
        var assignment = sealable();
        var copy = UUID.randomUUID();
        var candidate = mock(ResultCandidate.class);
        var staged = stagedCandidate(assignment, candidate, copy, Instant.now().plusSeconds(3600));
        when(stagingStore.staged(1, job.getReviewId(), job.getId())).thenReturn(List.of(staged));
        when(receipts.vouchesForOriginalCopy(copy, job.getId(), 1L, 0)).thenReturn(true);
        when(output.seal(job, List.of(candidate))).thenReturn(new AdmissionReceipt(List.of(), List.of()));

        var response = answers.admit(identity(), sealRequest(), () -> {});

        verify(stagingStore, never()).refuseCopy(anyLong(), any(), anyInt(), any());
        assertThat(response.withheld()).isEmpty();
        assertThat(ResultAdmissionService.isAdmitted(job)).isTrue();
        // The seal kept no basis, but its result still quotes the copy.
        verify(receipts).adoptWriters(identity(), List.of(copy));
    }

    /**
     * The hand-on to composition can fail after the seal commits. The retry seals again under the same fence and finds
     * the job admitted. It answers as the first seal did, from the job and without reading the staged copies again,
     * so the staged result's feedback is still composed.
     */
    @Test
    void shouldAnswerARepeatedUnmeasuredSealAsTheFirstSealDid() {
        var assignment = sealable();
        var copy = UUID.randomUUID();
        var candidate = mock(ResultCandidate.class);
        var staged = stagedCandidate(assignment, candidate, copy, Instant.now().plusSeconds(3600));
        when(stagingStore.staged(1, job.getReviewId(), job.getId())).thenReturn(List.of(staged));
        when(receipts.vouchesForOriginalCopy(copy, job.getId(), 1L, 0)).thenReturn(true);
        when(output.seal(job, List.of(candidate))).thenReturn(new AdmissionReceipt(List.of(), List.of()));

        assertThat(service.sealUnmeasured(identity(), sealRequest())).isTrue();
        assertThat(service.sealUnmeasured(identity(), sealRequest())).isTrue();

        verify(output).seal(any(), any());
        var seal = inOrder(jobs, events);
        seal.verify(jobs).saveAndFlush(job);
        seal.verify(events).publishEvent(new ReviewSealed(job.getReviewId(), job.getWorkspaceId(), job.getId()));
        verify(events).publishEvent(new ReviewSealed(job.getReviewId(), job.getWorkspaceId(), job.getId()));
        // The first seal reads the staged copies before and after it refuses any; the repeated seal reads none.
        verify(stagingStore, times(2)).staged(1, job.getReviewId(), job.getId());
    }

    @Test
    void shouldAnswerARepeatedUnmeasuredSealThatTookNothingStagedAsFalse() {
        sealable();
        when(output.seal(job, List.of())).thenReturn(new AdmissionReceipt(List.of(), List.of()));

        assertThat(service.sealUnmeasured(identity(), sealRequest())).isFalse();
        assertThat(service.sealUnmeasured(identity(), sealRequest())).isFalse();

        verify(output).seal(any(), any());
    }

    /** A trial never gets a producer. A scan composes nothing, so its job takes only its observations, with no pin. */
    @ParameterizedTest
    @CsvSource({"TRIAL, TRIAL, ,", "SCAN, REQUEST, OBSERVATIONS, SCAN"})
    void shouldPublishNoItemSealForATrialOrScan(
            ReviewKind kind,
            ReviewOrigin origin,
            @Nullable FeedbackProducer producer,
            @Nullable FeedbackProducerReason reason) {
        var assignment = sealable();
        when(assignments.review(job))
                .thenReturn(new ReviewSnapshot(
                        job.getReviewId(),
                        job.getWorkspaceId(),
                        assignment.item(),
                        kind,
                        assignment.version(),
                        origin,
                        1,
                        List.of(assignment.practice())));
        when(output.seal(job, List.of())).thenReturn(new AdmissionReceipt(List.of(), List.of()));

        assertThat(service.sealUnmeasured(identity(), sealRequest())).isFalse();

        assertThat(job.getFeedbackProducer()).isEqualTo(producer);
        assertThat(job.getFeedbackProducerReason()).isEqualTo(reason);
        verify(producers, never()).choose(any(), any(), any(), any());
        verifyNoInteractions(events);
    }

    @Test
    void shouldCarryTheReasonInTheResponseWhenTheSealWithholdsAnItem() {
        sealable();
        when(output.seal(job, List.of()))
                .thenReturn(new AdmissionReceipt(List.of(), List.of(new WithheldItem(31, 2, "quote_unverified"))));

        var response = answers.admit(identity(), sealRequest(), () -> {});

        assertThat(response.withheld())
                .containsExactly(new AdmissionResponseDTO.Withheld("clear-names", "2", "quote_unverified"));
    }

    @Test
    void shouldLogEachWithheldPracticeByItsIdAndReasonCodeOnlyOnceTheSealCommits() {
        sealable();
        when(output.seal(job, List.of()))
                .thenReturn(new AdmissionReceipt(List.of(), List.of(new WithheldItem(31, 2, "quote_unverified"))));
        Logger logger = (Logger) LoggerFactory.getLogger(ResultAdmissionService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        TransactionSynchronizationManager.initSynchronization();
        try {
            service.seal(identity(), sealRequest());
            assertThat(appender.list)
                    .noneMatch(event -> "practice_review.result.withheld"
                            .equals(keyValues(event).get("event.name")));
            TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
            logger.detachAppender(appender);
        }

        var withheld = appender.list.stream()
                .map(event -> Map.entry(event, keyValues(event)))
                .filter(event -> "practice_review.result.withheld"
                        .equals(event.getValue().get("event.name")))
                .toList();
        assertThat(withheld).singleElement().satisfies(event -> {
            assertThat(event.getKey().getLevel()).isEqualTo(Level.INFO);
            assertThat(event.getKey().getFormattedMessage()).isEqualTo("A practice ended without an admitted result");
            assertThat(event.getValue())
                    .containsOnly(
                            Map.entry("event.name", "practice_review.result.withheld"),
                            Map.entry("review.id", job.getReviewId()),
                            Map.entry("job.id", job.getId()),
                            Map.entry("job.attempt", 0),
                            Map.entry("practice.id", 31L),
                            Map.entry("review.withheld.reason", "quote_unverified"));
        });
    }

    private static Map<String, Object> keyValues(ILoggingEvent event) {
        var pairs = event.getKeyValuePairs();
        return pairs == null
                ? Map.of()
                : pairs.stream().collect(Collectors.toMap(pair -> pair.key, pair -> pair.value));
    }

    @Test
    void shouldCarryEachReasonInTheResponseWhenTheAdmittedCaptureWithholdsItems() {
        sealable();
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("admitted");
        var capture = mapper.createObjectNode();
        capture.putArray("withheld")
                .addObject()
                .put("practiceSlug", "clear-names")
                .put("itemId", "2")
                .put("reason", "source_unavailable");
        job.setCapture(capture);

        var response = answers.admittedResponse(job);

        assertThat(response.withheld())
                .containsExactly(new AdmissionResponseDTO.Withheld("clear-names", "2", "source_unavailable"));
        assertThat(response.admissionDigest()).isEqualTo("admitted");
    }

    @Test
    void shouldRefuseAnAdmissionResponseWhenTheJobIsNotAdmitted() {
        assertThatThrownBy(() -> answers.admittedResponse(job)).isInstanceOf(AdmissionConflictException.class);
    }

    @Test
    void shouldNotSealAgainWhenTheRetryFindsTheJobAdmitted() {
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("admitted");

        assertThat(service.sealIfComplete(identity())).isFalse();

        verify(output, never()).seal(any(), any());
    }

    /**
     * An attempt that left a practice open does not seal, however the review's sources moved since: the open practice
     * runs in the next attempt, and that attempt's start withholds it if its own sources moved.
     */
    @Test
    void shouldNotSealTheRetryWhileACurrentPracticeIsStillOpen() {
        var assignment = sealable();
        when(assignments.open(job)).thenReturn(List.of(assignment));

        assertThat(service.sealIfComplete(identity())).isFalse();

        verify(members, never()).fail(anyLong(), any(), any(), any(), any());
        verify(output, never()).seal(any(), any());
        assertThat(ResultAdmissionService.isAdmitted(job)).isFalse();
        assertThat(Objects.requireNonNull(job.getCapture()).path("nonResults").isMissingNode())
                .isTrue();
    }

    @Test
    void shouldSealTheRetryWhenEveryCurrentPracticeEnded() {
        sealable();
        when(output.seal(job, List.of())).thenReturn(new AdmissionReceipt(List.of(), List.of()));

        assertThat(service.sealIfComplete(identity())).isTrue();

        assertThat(ResultAdmissionService.isAdmitted(job)).isTrue();
    }

    /** An admitted item review whose public history lists {@code listed}, with an admitted result to compose from. */
    private UUID editableReview(PublicFeedbackSnapshot.Entry... listed) {
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("admitted");
        var assignment = RuntimeReviewTestData.assignment(5L, null);
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, assignment));
        when(assignments.load(job)).thenReturn(List.of(assignment));
        when(repairs.status(1, job.getReviewId()))
                .thenReturn(
                        new FeedbackRepairStatus(UUID.randomUUID(), FeedbackRepairStatus.State.READBACK, 0, List.of()));
        var item = new PublicFeedbackSnapshot.Item("docs.document", null);
        when(history.publicSameItemFeedback(job, List.of(assignment)))
                .thenReturn(new PublicHistoryContentSource.PublicHistoryRead(
                        new PublicFeedbackSnapshot(
                                Instant.now(), null, new PublicFeedbackSnapshot.History(item, List.of(listed))),
                        List.of(),
                        List.of()));
        UUID resultId = UUID.randomUUID();
        var candidate = mock(ResultCandidate.class);
        // A refused edit stops before it reads the admitted results.
        lenient().when(candidate.developerId()).thenReturn(5L);
        lenient()
                .when(proof.forAttempt(1, job.getReviewId(), job.getId(), 0))
                .thenReturn(List.of(new AdmittedResultSnapshot(resultId, candidate, List.of())));
        return resultId;
    }

    private static PublicFeedbackSnapshot.Entry listed(UUID id, boolean withdrawn, boolean bodyUnavailable) {
        return new PublicFeedbackSnapshot.Entry(
                id,
                FeedbackDestination.ON_WORK,
                FeedbackState.DELIVERED,
                Instant.parse("2026-10-14T06:00:00Z"),
                "docs:one",
                bodyUnavailable ? null : "Use clear names.",
                bodyUnavailable,
                Currentness.CURRENT,
                withdrawn,
                List.of(),
                List.of(),
                List.of());
    }

    private static FeedbackPackage edit(UUID resultId, UUID target) {
        return new FeedbackPackage(
                List.of(resultId),
                List.of(new ComposedFeedback(
                        FeedbackDestination.ON_WORK,
                        List.of(resultId),
                        "Use clearer names.",
                        List.of(),
                        null,
                        new FeedbackCompositionTrace(
                                List.of(new FeedbackCompositionTrace.CopySupport(
                                        FeedbackCopyKind.SUMMARY,
                                        0,
                                        List.of(new FeedbackCompositionTrace.Support(resultId, null)))),
                                List.of(),
                                null,
                                null),
                        null)),
                true,
                null,
                target,
                null);
    }

    @Test
    void shouldRefuseAnEditWhenTheTargetFeedbackWasWithdrawn() {
        var target = UUID.randomUUID();
        var resultId = editableReview(listed(target, true, false));

        assertThatThrownBy(() -> answers.checkPackage(identity(), edit(resultId, target)))
                .isInstanceOf(AdmissionConflictException.class);
    }

    @Test
    void shouldRefuseAnEditWhenTheTargetFeedbackBodyIsUnavailable() {
        var target = UUID.randomUUID();
        var resultId = editableReview(listed(target, false, true));

        assertThatThrownBy(() -> answers.checkPackage(identity(), edit(resultId, target)))
                .isInstanceOf(AdmissionConflictException.class);
    }

    @Test
    void shouldRefuseAnEditWhenThePublicHistoryDoesNotListTheTarget() {
        var resultId = editableReview(listed(UUID.randomUUID(), false, false));

        assertThatThrownBy(() -> answers.checkPackage(identity(), edit(resultId, UUID.randomUUID())))
                .isInstanceOf(AdmissionConflictException.class);
    }

    @Test
    void shouldCheckAnEditWhenTheTargetFeedbackIsListedAndShown() {
        var target = UUID.randomUUID();
        var resultId = editableReview(listed(target, false, false));

        answers.checkPackage(identity(), edit(resultId, target));

        verify(repairs).check(any(), eq(target), any());
    }

    @Test
    void shouldCheckAnEditWhenTheTargetIsThisReviewsOwnCopyEvenIfTheHistoryShowsItWithdrawn() {
        var target = UUID.randomUUID();
        var resultId = editableReview(listed(target, true, false));
        when(repairs.status(1, job.getReviewId()))
                .thenReturn(new FeedbackRepairStatus(target, FeedbackRepairStatus.State.READBACK, 0, List.of()));

        answers.checkPackage(identity(), edit(resultId, target));

        verify(repairs).check(any(), eq(target), any());
    }

    private static AdmittedResultSnapshot admitted(UUID id, long practiceId, ResultOutcome outcome) {
        var candidate = mock(ResultCandidate.class);
        when(candidate.developerId()).thenReturn(5L);
        lenient().when(candidate.practiceId()).thenReturn(practiceId);
        lenient().when(candidate.outcome()).thenReturn(outcome);
        return new AdmittedResultSnapshot(id, candidate, List.of());
    }

    /**
     * The real hand-off, with every seal on LEGACY as a route without a cutover takes it. The choice is fixed, so these
     * tests do not depend on the route table that {@link FeedbackProducerSelectionTest} owns.
     */
    static FeedbackProducerSelection legacyProducer(ApplicationEventPublisher events) {
        var selection = spy(new FeedbackProducerSelection(
                mock(ReviewProducerPin.class),
                events,
                mock(ReviewSnapshotQuery.class),
                mock(WorkspaceLocks.class),
                mock(TeamItems.class),
                mock(SealedTeamReviewHandoff.class),
                mock(TeamFeedbackPort.class),
                mock(TeamAiPermission.class),
                mock(TeamResults.class)));
        lenient()
                .doReturn(new FeedbackProducerSelection.Choice(
                        FeedbackProducer.LEGACY, FeedbackProducerReason.UNSUPPORTED_ROUTE))
                .when(selection)
                .choose(any(), any(), any(), any());
        return selection;
    }
}
