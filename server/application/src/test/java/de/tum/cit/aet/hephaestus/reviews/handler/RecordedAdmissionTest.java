package de.tum.cit.aet.hephaestus.reviews.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWriteGuard;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.json.JsonMapper;

/** The sealed job that a reader outside Reviews gets, as values. */
@Tag("unit")
class RecordedAdmissionTest {
    private final ReviewJobRepository jobs = mock(ReviewJobRepository.class);
    private final ReviewJobAssignments assignments = mock(ReviewJobAssignments.class);
    private final AttemptCopyReceipts receipts = mock(AttemptCopyReceipts.class);
    private final ResultAdmissionService admissions = new ResultAdmissionService(
            jobs,
            mock(AdmittedResultQuery.class),
            assignments,
            receipts,
            new JsonMapper(),
            mock(PlatformTransactionManager.class),
            mock(ReviewWriteGuard.class),
            mock(ReviewCompletion.class),
            mock(AgentRuns.class));
    private final ReviewJob job = sealedJob();

    /** The job's ids, the attempt that its results cite, its input and the model that it froze, as values. */
    @Test
    void shouldGiveTheSealedJobAsValues() {
        assertThat(admissions.find(job.getId(), job.getWorkspaceId(), job.getReviewId(), "admission"))
                .contains(new ResultAdmissionService.Admission(
                        job.getId(),
                        job.getWorkspaceId(),
                        job.getReviewId(),
                        job.getRunId(),
                        3,
                        job.getInput(),
                        "m-1"));
    }

    /** Another review's job, or a job that no longer holds the seal's admission, is not the review's sealed job. */
    @Test
    void shouldFindNoJobOfAnotherReviewOrAdmission() {
        assertThat(admissions.find(job.getId(), job.getWorkspaceId(), UUID.randomUUID(), "admission"))
                .isEmpty();
        assertThat(admissions.find(job.getId(), job.getWorkspaceId(), job.getReviewId(), "other"))
                .isEmpty();
    }

    /** A digest without an admitted attempt is not admitted: the finder agrees with the admitted attempt's read. */
    @Test
    void shouldFindNoJobWithADigestAndNoAdmittedAttempt() {
        job.setAdmissionAttempt(null);

        assertThat(admissions.find(job.getId(), job.getWorkspaceId(), job.getReviewId(), "admission"))
                .isEmpty();
    }

    /** The writers of the capture that the review was sealed on are asked, at the admission attempt. */
    @Test
    void shouldAskTheWritersOfTheAttemptThatSealedTheReview() {
        RuntimeJobTestData.attempt(job, 5);
        when(jobs.findAdmitted(job.getReviewId(), job.getWorkspaceId()))
                .thenReturn(List.of(RuntimeJobTestData.call(job)));
        when(receipts.writerRefusesAi(job.getId(), job.getWorkspaceId(), 3)).thenReturn(true, false);

        assertThat(admissions.writerRefusesAi(job.getWorkspaceId(), job.getReviewId()))
                .isTrue();
        assertThat(admissions.writerRefusesAi(job.getWorkspaceId(), job.getReviewId()))
                .isFalse();
    }

    /** A blank or absent model is no model. */
    @Test
    void shouldNameNoComposerModelThatTheJobDidNotFreeze() {
        job.setConfigSnapshot(new JsonMapper().createObjectNode());
        assertThat(ResultAdmissionService.composerModel(job)).isNull();
        var blank = new JsonMapper().createObjectNode();
        blank.putObject("model").put("upstreamModelId", " ");
        job.setConfigSnapshot(blank);
        assertThat(ResultAdmissionService.composerModel(job)).isNull();
    }

    /** Each practice is named by the slug of its first assignment. */
    @Test
    void shouldNameEachPracticeByItsFirstSlug() {
        var sealed = admissions
                .find(job.getId(), job.getWorkspaceId(), job.getReviewId(), "admission")
                .orElseThrow();
        var first = RuntimeReviewTestData.assignment(5L, null);
        var second = new ReviewAssignmentSnapshot(
                first.id(), first.item(), first.version(), first.people(), "renamed", first.practice());
        when(assignments.load(job.getWorkspaceId(), job.getReviewId(), job.getInput()))
                .thenReturn(List.of(first, second));

        assertThat(admissions.practiceSlugs(sealed))
                .isEqualTo(Map.of(first.practice().practiceId(), "clear-names"));
    }

    private ReviewJob sealedJob() {
        var sealed = RuntimeReviewTestData.job();
        sealed.setAdmissionAttempt(3);
        sealed.setAdmissionDigest("admission");
        var config = new JsonMapper().createObjectNode();
        config.putObject("model").put("upstreamModelId", "m-1");
        sealed.setConfigSnapshot(config);
        when(jobs.findByIdAndWorkspaceId(sealed.getId(), sealed.getWorkspaceId()))
                .thenReturn(Optional.of(sealed));
        return sealed;
    }
}
