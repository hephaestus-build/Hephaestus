package de.tum.cit.aet.hephaestus.calibration.cases;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.workspaces.spi.StandingWorkspaceAccess;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The expected results of the workspace's test cases. The caller has checked that the admin may open the case now.
 * Two admins who write one expectation at once do not overwrite each other: the second gets the first one's row.
 */
@Service
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class Expectations {
    private final CaseExpectationRepository store;
    private final OwnerScope owners;
    private final PersonDataCopyFence fence;
    private final WorkspaceLocks workspaces;
    private final StandingWorkspaceAccess access;
    private final Clock clock;

    /** What an expectation is about. No account and no role: the work. */
    public record Key(
            UUID caseId,
            long practiceId,
            @Nullable Long aboutAccountId,
            @Nullable String aboutRole) {
        public Key {
            if ((aboutAccountId == null) != (aboutRole == null))
                throw new IllegalArgumentException("A contribution has an account and a role");
        }

        public boolean aboutWork() {
            return aboutAccountId == null;
        }
    }

    public record Expectation(
            Key key,
            long decidedAtVersionId,
            @Nullable ResultOutcome expected,
            String why,
            String provenBy,
            long revision,
            @Nullable Long changedBy,
            Instant changedAt) {}

    /** @param current the stored row after the call: the caller's own on success, the other admin's on a conflict */
    public record Written(boolean saved, @Nullable Expectation current) {}

    /**
     * Writes the expectation if {@code revision} is the stored one. Revision 0 means that the admin saw none. An absent
     * outcome leaves the expectation open. An erasure waits for the commit. After an erasure of the case, the write fails.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Written write(
            long ws, long account, Key key, long version, @Nullable ResultOutcome expected, String why, long revision) {
        fence.holdForCapture();
        owners.ofWorkspaceJob(ws);
        if (!workspaces.holdActive(ws) || !access.mayAdminister(ws, account))
            throw new EntityNotFoundException("We could not find this test case.");
        var outcome = expected == null ? null : expected.name();
        var at = clock.instant();
        int changed = revision == 0
                ? store.insert(
                        UUID.randomUUID(),
                        ws,
                        key.caseId(),
                        key.practiceId(),
                        key.aboutAccountId(),
                        key.aboutRole(),
                        version,
                        outcome,
                        why,
                        "person",
                        account,
                        at)
                : store.update(
                        ws,
                        key.caseId(),
                        key.practiceId(),
                        key.aboutAccountId(),
                        key.aboutRole(),
                        revision,
                        version,
                        outcome,
                        why,
                        "person",
                        account,
                        at);
        var current = store.find(ws, key.caseId(), key.practiceId(), key.aboutAccountId(), key.aboutRole())
                .map(Expectations::value)
                .orElse(null);
        return new Written(changed == 1, current);
    }

    /** The expectations of these cases, by case, in the order practice, then about. */
    @Transactional(readOnly = true)
    public Map<UUID, List<Expectation>> ofCases(long ws, Collection<UUID> cases) {
        if (cases.isEmpty()) return Map.of();
        owners.ofWorkspaceJob(ws);
        return store.findOfCases(ws, cases).stream()
                .map(Expectations::value)
                .collect(Collectors.groupingBy(e -> e.key().caseId()));
    }

    private static Expectation value(CaseExpectation row) {
        return new Expectation(
                new Key(row.getCaseId(), row.getPracticeId(), row.getAboutAccountId(), row.getAboutRole()),
                row.getDecidedAtVersionId(),
                row.getExpected(),
                row.getWhy(),
                row.getProvenBy(),
                row.getRevision(),
                row.getChangedBy(),
                row.getChangedAt());
    }
}
