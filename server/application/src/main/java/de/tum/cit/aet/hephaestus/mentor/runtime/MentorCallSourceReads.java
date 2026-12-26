package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorCallSources;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class MentorCallSourceReads implements MentorCallSources {
    private final MentorCallSourceRepository rows;
    private final PersonDataCopyFence copies;
    private final WorkspaceLocks workspaces;
    private final Removals removals;
    private final Clock clock;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holdForCall(UUID attemptId, long leaseEpoch) {
        copies.holdForCapture();
        var row = rows.source(attemptId, leaseEpoch, clock.instant()).orElse(null);
        if (row == null) return false;
        // Before the budget: a purge locks the workspace first and deletes the budgets later.
        Long workspace = row.getWorkspaceId();
        if (workspace != null && !workspaces.holdActive(workspace)) return false;
        return switch (OwnerKind.valueOf(row.getOwnerKind())) {
            case PERSONAL ->
                removals.holdForAccount(
                        Objects.requireNonNull(row.getAccountId(), "A personal attempt names its account"),
                        Removals.AccountWrite.CONTENT);
            // A work place's attempt reads no person's row.
            case WORK_PLACE -> true;
            // A team's call names no account, so the copy fence alone holds an erasure back; one that admits later
            // selects the row through its review.
            case TEAM -> true;
        };
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Source> source(UUID attemptId, long leaseEpoch) {
        return rows.source(attemptId, leaseEpoch, clock.instant()).<Source>map(row -> switch (OwnerKind.valueOf(
                row.getOwnerKind())) {
            case PERSONAL ->
                new Source.Personal(
                        Objects.requireNonNull(row.getAccountId(), "A personal attempt names its account"),
                        row.getWorkspaceId(),
                        row.getReviewId());
            case TEAM ->
                new Source.Team(
                        Objects.requireNonNull(row.getWorkspaceId(), "A team attempt names its workspace"),
                        Objects.requireNonNull(row.getTeamId(), "A team attempt names its team"),
                        Objects.requireNonNull(row.getReviewId(), "A team attempt answers a review"));
            case WORK_PLACE ->
                new Source.WorkPlace(
                        Objects.requireNonNull(row.getWorkspaceId(), "A work place's attempt names its workspace"),
                        Objects.requireNonNull(row.getReviewId(), "A work place's attempt answers a review"));
        });
    }
}
