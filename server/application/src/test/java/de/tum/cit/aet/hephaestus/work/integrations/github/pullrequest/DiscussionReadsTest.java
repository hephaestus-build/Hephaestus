package de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class DiscussionReadsTest extends BaseUnitTest {
    private final PullRequestRepository pullRequests = mock(PullRequestRepository.class);

    @Test
    void shouldRecordAWorkItemReadWholeOnlyWhenEveryOneOfItsListsReachedTheEnd() {
        var reads = new DiscussionReads();
        when(pullRequests.startDiscussionPages(1)).thenReturn(Optional.of("v1"));
        reads.start(pullRequests, 1, true, true, true, false);
        when(pullRequests.startDiscussionPages(2)).thenReturn(Optional.of("v2"));
        reads.start(pullRequests, 2, true, true, true, false);
        reads.record(1, SyncResult.completed(3));
        reads.record(1, SyncResult.completed(4));
        reads.record(2, SyncResult.completed(3));
        reads.record(2, SyncResult.completedWithWarnings(1));

        reads.settle(pullRequests);

        verify(pullRequests).completeDiscussionRead(1, "v1");
        verify(pullRequests, never()).completeDiscussionRead(2, "v2");
        assertThat(reads.status()).isEqualTo(SyncResult.Status.COMPLETED_WITH_WARNINGS);
    }

    @Test
    void shouldLeaveAListThatWasNeverReadUnsettled() {
        var reads = new DiscussionReads();
        when(pullRequests.startDiscussionPages(1)).thenReturn(Optional.of("v1"));
        reads.start(pullRequests, 1, true, true, true, false);
        reads.record(1, SyncResult.completed(3));

        reads.settle(pullRequests);

        verify(pullRequests, never()).completeDiscussionRead(1, "v1");
    }

    @Test
    void shouldKeepAskingNoMoreOnceARateLimitEndedARead() {
        var reads = new DiscussionReads();
        reads.stop(1, SyncResult.Status.ABORTED_ERROR);
        reads.record(2, SyncResult.abortedRateLimit(0));

        assertThat(reads.rateLimited()).isTrue();
        assertThat(reads.status()).isEqualTo(SyncResult.Status.ABORTED_ERROR);
    }
}
