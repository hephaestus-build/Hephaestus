package de.tum.cit.aet.hephaestus.practices.adapter;

import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredFeedbackFlags;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackFlagRepository;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class RestoredFeedbackFlagsAdapter implements RestoredFeedbackFlags {
    private final FeedbackFlagRepository flags;

    @Override
    @Transactional
    public void withdrawAgain(long workspaceId, UUID flagId, Instant at) {
        flags.replayWithdrawal(workspaceId, flagId, at);
    }
}
