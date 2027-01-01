package de.tum.cit.aet.hephaestus.context.entities.items.scm.sync.status;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResourceCount;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class ScmResourceCountsTest extends BaseUnitTest {
    @Test
    void headlineItemCount_isIssuesPlusPullRequestsOnly() {
        ScmResourceCounts counts = new ScmResourceCounts(30, 12, 700, 400, 900, 5000);

        // Comments, reviews and commits dwarf the issue/PR numbers: if any of them leaked into the
        // headline, the row would report a wildly inflated "items synced".
        assertThat(counts.headlineItemCount()).isEqualTo(42L);
    }

    @Test
    void toSyncResourceCounts_reportsSixClassesWithPerClassWatermarks() {
        Instant issuesSyncedAt = Instant.parse("2026-07-10T03:00:00Z");
        Instant pullRequestsSyncedAt = Instant.parse("2026-07-14T03:00:00Z");
        ScmResourceCounts counts = new ScmResourceCounts(30, 12, 13, 14, 15, 16);

        List<SyncResourceCount> result = counts.toSyncResourceCounts(issuesSyncedAt, pullRequestsSyncedAt);

        assertThat(result)
                .extracting(SyncResourceCount::key, SyncResourceCount::count, SyncResourceCount::lastSyncedAt)
                .containsExactly(
                        tuple(SyncResourceCount.KEY_ISSUES, 30L, issuesSyncedAt),
                        tuple(SyncResourceCount.KEY_PULL_REQUESTS, 12L, pullRequestsSyncedAt),
                        // The nested classes have no watermark column of their own. Reporting null ("not
                        // tracked") rather than a sibling's timestamp is the whole point: borrowing would
                        // assert exactly the freshness this breakdown exists to disprove.
                        tuple(SyncResourceCount.KEY_ISSUE_COMMENTS, 13L, null),
                        tuple(SyncResourceCount.KEY_REVIEWS, 14L, null),
                        tuple(SyncResourceCount.KEY_REVIEW_COMMENTS, 15L, null),
                        tuple(SyncResourceCount.KEY_COMMITS, 16L, null));
        assertThat(result).allSatisfy(count -> assertThat(count.label()).isNotBlank());
    }

    @Test
    void toSyncResourceCounts_withoutWatermarks_leavesEveryLastSyncedAtNull() {
        ScmResourceCounts counts = new ScmResourceCounts(9, 3, 0, 0, 0, 0);

        List<SyncResourceCount> result = counts.toSyncResourceCounts(null, null);

        // The GitLab case: no per-class watermark is persisted at all, so no class may claim one.
        assertThat(result)
                .hasSize(6)
                .allSatisfy(count -> assertThat(count.lastSyncedAt()).isNull());
    }
}
