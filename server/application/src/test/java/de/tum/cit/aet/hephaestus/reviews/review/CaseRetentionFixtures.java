package de.tum.cit.aet.hephaestus.reviews.review;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SavedCaseExpiryRuns;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.time.Clock;
import java.time.Duration;

/** The sweep over the saved cases, for tests of its callers in other packages. */
public final class CaseRetentionFixtures {

    private CaseRetentionFixtures() {}

    /** Finds no saved case, and reports the end of each pass to {@code runs}. */
    public static CaseRetention withoutCases(SavedCaseExpiryRuns runs) {
        return new CaseRetention(
                mock(PersonDataCopyFence.class),
                mock(WorkspaceLocks.class),
                runs,
                mock(OwnerScope.class),
                mock(CaseRows.class),
                mock(CaseAccess.class),
                Clock.systemUTC(),
                new PracticeTrialProperties(Duration.ofDays(30), 1),
                mock(ReviewRequestTransactions.class));
    }
}
