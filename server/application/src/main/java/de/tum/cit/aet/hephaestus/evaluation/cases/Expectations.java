package de.tum.cit.aet.hephaestus.evaluation.cases;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.StandingWorkspaceAccess;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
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
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The expected checks of the workspace's test cases. The caller has checked that the admin may open the case now.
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
            @Nullable CheckOutcome expected,
            String why,
            String provenBy,
            long revision,
            @Nullable Long changedBy,
            Instant changedAt) {}

    /** @param current the stored row after the call: the caller's own on success, the other admin's on a conflict */
    public record Written(boolean saved, @Nullable Expectation current) {}

    /**
     * What an admin decides about one expectation. An absent outcome leaves the expectation open.
     *
     * @param version the practice version that the admin decided at
     * @param revision the revision that the admin read; 0 means that the admin saw none
     */
    public record Answer(long version, @Nullable CheckOutcome expected, String why, long revision) {}

    /**
     * Writes the expectation if the revision of {@code answer} is the stored one. An erasure waits for the commit.
     * After an erasure of the case, the write fails.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Written write(long ws, long account, Key key, Answer answer) {
        fence.holdForCapture();
        owners.ofWorkspaceJob(ws);
        if (!workspaces.holdActive(ws) || !access.mayAdminister(ws, account))
            throw new EntityNotFoundException("We could not find this test case.");
        var expected = answer.expected();
        var change = new CaseExpectationRepository.Change(
                ws,
                key.caseId(),
                key.practiceId(),
                key.aboutAccountId(),
                key.aboutRole(),
                answer.version(),
                expected == null ? null : expected.name(),
                answer.why(),
                "person",
                account,
                clock.instant());
        int changed = answer.revision() == 0
                ? store.insert(UUID.randomUUID(), change)
                : store.update(change, answer.revision());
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

    record AuthoredAnswer(long practiceVersionId, @Nullable CheckOutcome expected, String why) {}

    /** The export holds the account binding. Read the answers under their workspace binding in a separate transaction. */
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public Map<UUID, List<AuthoredAnswer>> authored(long ws, long account, Collection<UUID> ownedCases) {
        owners.ofWorkspaceJob(ws);
        return store.findOfCases(ws, ownedCases).stream()
                .filter(row -> Long.valueOf(account).equals(row.getChangedBy()))
                .collect(Collectors.groupingBy(
                        CaseExpectation::getCaseId,
                        Collectors.mapping(
                                row -> new AuthoredAnswer(row.getDecidedAtVersionId(), row.getExpected(), row.getWhy()),
                                Collectors.toList())));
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
