package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorCallSources;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class MentorCallSourceReads implements MentorCallSources {
    private final MentorCallSourceRepository rows;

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
        });
    }
}
