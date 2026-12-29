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
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWriteGuard;
import java.util.List;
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
            assignments,
            receipts,
            new JsonMapper(),
            mock(PlatformTransactionManager.class),
            mock(ReviewWriteGuard.class),
            mock(ReviewCompletion.class),
            mock(AgentRuns.class));
    private final ReviewJob job = sealedJob();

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

    private ReviewJob sealedJob() {
        var sealed = RuntimeReviewTestData.job();
        sealed.setAdmissionAttempt(3);
        sealed.setAdmissionDigest("admission");
        return sealed;
    }
}
