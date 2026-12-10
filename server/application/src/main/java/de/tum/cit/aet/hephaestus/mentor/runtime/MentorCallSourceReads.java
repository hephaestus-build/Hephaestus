package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorCallSources;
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
    private final PersonDataWriteFence fence;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holdForCall(UUID attemptId, long leaseEpoch) {
        copies.holdForCapture();
        var row = rows.source(attemptId, leaseEpoch).orElse(null);
        if (row == null) return false;
        return switch (OwnerKind.valueOf(row.getOwnerKind())) {
            case PERSONAL ->
                fence.holdForAccountWrite(
                        Objects.requireNonNull(row.getAccountId(), "A personal attempt names its account"));
            // No team attempt's call is admitted, and no work place's yet.
            case TEAM, WORK_PLACE -> false;
        };
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Source> source(UUID attemptId, long leaseEpoch) {
        return rows.source(attemptId, leaseEpoch).<Source>map(row -> switch (OwnerKind.valueOf(row.getOwnerKind())) {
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
