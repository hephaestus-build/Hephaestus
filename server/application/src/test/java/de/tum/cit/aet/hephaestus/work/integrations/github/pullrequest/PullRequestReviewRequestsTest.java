package de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import java.time.Instant;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PullRequestReviewRequestsTest extends BaseUnitTest {

    /**
     * PostgreSQL stores microseconds: a list received earlier within the stored microsecond would otherwise count as
     * older while the stored instant is in memory, and as newer once it is read back.
     */
    @Test
    void shouldTreatListsReceivedWithinOneMicrosecondAsReceivedAtTheSameInstant() {
        PullRequest pr = pullRequest();
        pr.replaceRequestedReviewers(Set.of(user(1L)), Instant.parse("2026-01-31T18:05:00.000001900Z"));

        boolean changed =
                pr.replaceRequestedReviewers(Set.of(user(2L)), Instant.parse("2026-01-31T18:05:00.000001100Z"));

        assertThat(changed).isTrue();
        assertThat(pr.getReviewersObservedAt()).isEqualTo(Instant.parse("2026-01-31T18:05:00.000001Z"));
    }

    private static PullRequest pullRequest() {
        PullRequest pr = new PullRequest();
        pr.setId(10L);
        return pr;
    }

    private static User user(long id) {
        User user = new User();
        user.setId(id);
        return user;
    }
}
