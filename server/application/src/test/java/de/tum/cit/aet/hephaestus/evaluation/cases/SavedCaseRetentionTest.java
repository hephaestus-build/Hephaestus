package de.tum.cit.aet.hephaestus.evaluation.cases;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.CleanupRuns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.runs.CaseRetention;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class SavedCaseRetentionTest extends BaseUnitTest {

    @Test
    void reportsAnEmptyPass() {
        var runs = new RecordedExpiryRuns();
        withoutCases(runs).purge();
        assertThat(runs.reports).containsExactly("ended: 0 deleted, complete");
    }

    @Test
    void reportsAFailedPass() {
        var runs = new RecordedExpiryRuns();
        runs.refusesTheEnd = true;
        assertThatThrownBy(() -> withoutCases(runs).purge()).isInstanceOf(IllegalStateException.class);
        assertThat(runs.reports).containsExactly("failed: 0 deleted");
    }

    private static final class RecordedExpiryRuns implements CleanupRuns.Cleanup {
        final List<String> reports = new ArrayList<>();
        boolean refusesTheEnd;

        @Override
        public void ended(long deleted, boolean complete) {
            if (refusesTheEnd) throw new IllegalStateException("cases");
            reports.add("ended: %d deleted, %s".formatted(deleted, complete ? "complete" : "incomplete"));
        }

        @Override
        public void failed(long deleted) {
            reports.add("failed: %d deleted".formatted(deleted));
        }
    }

    /** Finds no saved case, and reports the end of each pass to {@code runs}. */
    private static CaseRetention withoutCases(CleanupRuns.Cleanup runs) {
        return new SavedCaseRetention(
                mock(PersonDataCopyFence.class),
                mock(WorkspaceLocks.class),
                name -> runs,
                mock(OwnerScope.class),
                mock(CaseRows.class),
                mock(CaseAccess.class),
                mock(ReviewRequestTransactions.class));
    }
}
