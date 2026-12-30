package de.tum.cit.aet.hephaestus.mentor.feedback.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackGate;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.PracticePageAdmission;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.PracticePageSupportReader;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheck;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackHistoryEntry;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackHistoryQuery;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageDecision;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.handler.PublicReviewEligibility;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultProofMapper;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.About;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedProblemSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.AfterReview;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.Results;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.spi.StateBasis;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class WorkflowFeedbackReadersTest extends BaseUnitTest {
    private static final Instant NOW = Instant.parse("2026-12-29T00:00:00Z");
    private static final long PERSON = 3;

    @Test
    void shouldGiveTheWorkReaderOnlyPublicResultsAndEarlierPublicText() {
        var job = RuntimeReviewTestData.job();
        var publicPractice = RuntimeReviewTestData.assignment(PERSON, null);
        var pin = publicPractice.practice();
        var privatePractice = new ReviewAssignmentSnapshot(
                new ReviewAssignmentId(job.getReviewId(), 41L, job.getInput().itemId()),
                publicPractice.item(),
                publicPractice.version(),
                List.of(PERSON),
                "private-practice",
                new PinnedPractice(41L, 42L, pin.definition(), pin.reviewDigest(), pin.method()));
        var publicResult = observation(publicPractice, "Name the affected behavior.");
        var privateResult = observation(privatePractice, "Keep this private result on the page.");
        var snapshots = List.of(publicResult, privateResult);
        var review = RuntimeReviewTestData.review(ReviewKind.ITEM, publicPractice);
        var assignments = mock(ReviewJobAssignments.class);
        var results = mock(ResultRepository.class);
        var admitted = mock(AdmittedResultQuery.class);
        var eligibility = mock(PublicReviewEligibility.class);
        var gate = mock(FeedbackGate.class);
        var page = mock(PracticePageAdmission.class);
        var support = mock(PracticePageSupportReader.class);
        var history = mock(FeedbackHistoryQuery.class);
        var publicRow = Result.builder()
                .id(publicResult.id())
                .practiceId(publicResult.candidate().practiceId())
                .build();
        var privateRow = Result.builder()
                .id(privateResult.id())
                .practiceId(privateResult.candidate().practiceId())
                .build();

        when(assignments.review(job)).thenReturn(review);
        when(assignments.load(job)).thenReturn(List.of(publicPractice, privatePractice));
        when(admitted.forAttempt(1, job.getReviewId(), job.getId(), 0)).thenReturn(snapshots);
        when(results.findByWorkspaceIdAndIdIn(1, List.of(publicResult.id(), privateResult.id())))
                .thenReturn(List.of(publicRow, privateRow));
        when(eligibility.publicResultIds(job, snapshots)).thenReturn(Set.of(publicResult.id()));
        var allowed = mock(FeedbackCheck.class);
        when(allowed.allowed()).thenReturn(true);
        when(gate.evaluateComposition(eq(review), eq(PERSON), anyList(), eq(FeedbackDestination.ON_WORK)))
                .thenReturn(allowed);
        when(gate.evaluateComposition(eq(review), eq(PERSON), anyList(), eq(FeedbackDestination.PRACTICE_PAGE)))
                .thenReturn(allowed);
        when(support.select(eq(1L), eq(PERSON), anyLong(), eq(job.getReviewId()), eq(NOW), isNull()))
                .thenReturn(new PracticePageSupportReader.Selection(Optional.empty(), List.of()));
        when(page.decide(any(Result.class), anyList(), any(), eq(NOW)))
                .thenReturn(new PracticePageAdmission.Decision(PracticePageDecision.ADMIT, null));
        when(history.deliveredOnWork(1, job.getInput().itemId(), PERSON, job.getReviewId(), 30))
                .thenReturn(List.of(
                        previous(
                                FeedbackDestination.ON_WORK,
                                "Earlier public text",
                                job.getInput().itemId(),
                                null),
                        previous(
                                FeedbackDestination.ON_WORK,
                                "Earlier advice for a resolved problem",
                                job.getInput().itemId(),
                                new JsonMapper().readTree("""
                                        {"closedPractices":["clear-names"]}
                                        """)),
                        previous(
                                FeedbackDestination.PRACTICE_PAGE,
                                "Earlier private text",
                                job.getInput().itemId(),
                                null)));

        var occurrences = mock(WorkflowFeedbackEarlier.class);
        var earlier = new AfterReview.EarlierResult(
                UUID.randomUUID(),
                privatePractice.practiceSlug(),
                "Earlier work",
                NOW.minusSeconds(60),
                "Earlier problem",
                List.of());
        when(occurrences.of(eq(publicRow), eq(publicPractice.practiceSlug()), any()))
                .thenReturn(List.of());
        when(occurrences.of(eq(privateRow), eq(privatePractice.practiceSlug()), any()))
                .thenReturn(List.of(earlier));
        var readers = new WorkflowFeedbackReaders(
                assignments,
                admitted,
                results,
                eligibility,
                gate,
                page,
                support,
                occurrences,
                history,
                Clock.fixed(NOW, ZoneOffset.UTC));
        var entries = readers.read(job, true);
        assertThat(entries.stream().map(entry -> entry.reader().place()))
                .containsExactly(AfterReview.Place.WORK, AfterReview.Place.PAGE);
        assertThat(entries.getFirst().reader().results().stream().map(AfterReview.StoredResult::id))
                .containsExactly(publicResult.id());
        assertThat(entries.getFirst().reader().earlier()).isNull();
        assertThat(entries.getFirst().reader().results().getFirst().lineNotes()).isEqualTo(pin.lineNotes());
        assertThat(entries.getFirst().reader().said().stream().map(AfterReview.Said::text))
                .containsExactly("Earlier public text");
        assertThat(entries.getLast().reader().results().stream().map(AfterReview.StoredResult::id))
                .containsExactly(privateResult.id());
        assertThat(entries.getLast().reader().earlier()).containsExactly(earlier);
        var checked = readers.read(job, false);
        assertThat(checked.getLast().reader().results())
                .isEqualTo(entries.getLast().reader().results());
        assertThat(checked.getLast().reader().earlier()).isEmpty();
    }

    @ParameterizedTest(name = "same work = {0}, include history = {1}")
    @CsvSource({"true,true", "true,false", "false,true", "false,false"})
    void shouldOmitPageReaderWhenEarlierWorkIsTheSameOrNoLongerReadable(boolean sameWork, boolean includeHistory) {
        var job = RuntimeReviewTestData.job();
        var practice = RuntimeReviewTestData.assignment(PERSON, null);
        var review = RuntimeReviewTestData.review(ReviewKind.ITEM, practice);
        var snapshot = observation(practice, "Name the affected behavior.");
        long item = job.getInput().itemId();
        long practiceId = practice.practice().practiceId();
        var current = Result.builder()
                .id(snapshot.id())
                .workspaceId(1)
                .aboutAccountId(PERSON)
                .aboutRole("AUTHOR")
                .practiceId(practiceId)
                .itemId(item)
                .build();
        var prior = row(1, PERSON, practiceId, sameWork ? item : item + 1);
        var window = new PracticePageSupportReader.Selection(Optional.empty(), List.of(current, prior));
        var assignments = mock(ReviewJobAssignments.class);
        var results = mock(ResultRepository.class);
        var admitted = mock(AdmittedResultQuery.class);
        var gate = mock(FeedbackGate.class);
        var page = mock(PracticePageAdmission.class);
        var support = mock(PracticePageSupportReader.class);
        var history = mock(ResultHistoryQuery.class);
        when(assignments.review(job)).thenReturn(review);
        when(assignments.load(job)).thenReturn(List.of(practice));
        when(admitted.forAttempt(1, job.getReviewId(), job.getId(), 0)).thenReturn(List.of(snapshot));
        when(results.findByWorkspaceIdAndIdIn(1, List.of(snapshot.id()))).thenReturn(List.of(current));
        var allowed = mock(FeedbackCheck.class);
        when(allowed.allowed()).thenReturn(true);
        when(gate.evaluateComposition(review, PERSON, List.of(current), FeedbackDestination.PRACTICE_PAGE))
                .thenReturn(allowed);
        when(support.select(1, PERSON, practiceId, review.id(), NOW, null)).thenReturn(window);
        when(page.decide(current, window.evidence(), window, NOW))
                .thenReturn(new PracticePageAdmission.Decision(PracticePageDecision.ADMIT, null));
        var earlier = new WorkflowFeedbackEarlier(
                history,
                mock(ResultProofMapper.class),
                mock(ProductReferenceQuery.class),
                results,
                mock(Results.class));
        var readers = new WorkflowFeedbackReaders(
                assignments,
                admitted,
                results,
                mock(PublicReviewEligibility.class),
                gate,
                page,
                support,
                earlier,
                mock(FeedbackHistoryQuery.class),
                Clock.fixed(NOW, ZoneOffset.UTC));

        assertThat(readers.read(job, includeHistory)).isEmpty();
        if (sameWork) verifyNoInteractions(history);
        else verify(history).findAll(1, List.of(prior.getId()), PERSON, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
    }

    @Test
    void shouldAskForEarlierProofOnlyOfThisWorkspacePersonPracticeAndOtherWork() {
        var history = mock(ResultHistoryQuery.class);
        var proofs = mock(ResultProofMapper.class);
        var earlier = new WorkflowFeedbackEarlier(
                history, proofs, mock(ProductReferenceQuery.class), mock(ResultRepository.class), mock(Results.class));
        var current = row(10, PERSON, 22, 8);
        var own = row(10, PERSON, 22, 6);
        var window = new PracticePageSupportReader.Selection(
                Optional.empty(),
                List.of(row(11, PERSON, 22, 7), row(10, 4, 22, 5), row(10, PERSON, 23, 4), current, own));

        assertThat(earlier.of(current, "own-practice", window)).isEmpty();

        verify(history).findAll(10, List.of(own.getId()), PERSON, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        verifyNoInteractions(proofs);
    }

    private static Result row(long workspace, long person, long practice, long item) {
        var row = mock(Result.class);
        lenient().when(row.getId()).thenReturn(UUID.randomUUID());
        lenient().when(row.getWorkspaceId()).thenReturn(workspace);
        lenient().when(row.getAboutAccountId()).thenReturn(person);
        lenient().when(row.getPracticeId()).thenReturn(practice);
        lenient().when(row.getItemId()).thenReturn(item);
        lenient().when(row.isAdmissibleProof()).thenReturn(true);
        return row;
    }

    private static AdmittedResultSnapshot observation(ReviewAssignmentSnapshot assignment, String words) {
        var problem = new ProblemCandidate(
                0,
                null,
                Severity.MINOR,
                words,
                "The change affects the reader.",
                List.of(),
                new StateBasis("The evidence is in the reviewed work."),
                null);
        var candidate = new ResultCandidate(
                assignment.practice().practiceId(),
                assignment.practice().practiceVersionId(),
                assignment.item().itemId(),
                Objects.requireNonNull(assignment.version()).value(),
                About.account(PERSON, "AUTHOR"),
                ResultOutcome.NOT_MET,
                words,
                "The change needs a clearer description.",
                new ResultEvidence(List.of(), null, null, List.of()),
                null,
                null,
                List.of(problem));
        return new AdmittedResultSnapshot(
                UUID.randomUUID(), candidate, List.of(new AdmittedProblemSnapshot(UUID.randomUUID(), problem)));
    }

    private static FeedbackHistoryEntry previous(
            FeedbackDestination destination, String words, long item, @Nullable JsonNode publicHistory) {
        var delivered = NOW.minusSeconds(30);
        return new FeedbackHistoryEntry(
                UUID.randomUUID(),
                UUID.randomUUID(),
                item,
                PERSON,
                destination,
                FeedbackState.DELIVERED,
                words,
                delivered,
                delivered,
                List.of(),
                List.of(),
                List.of("clear-names"),
                null,
                null,
                List.of(),
                List.of(),
                List.of(),
                null,
                true,
                publicHistory,
                true,
                true,
                null);
    }
}
