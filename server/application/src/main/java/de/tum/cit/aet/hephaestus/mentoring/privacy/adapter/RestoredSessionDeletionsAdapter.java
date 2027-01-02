package de.tum.cit.aet.hephaestus.mentoring.privacy.adapter;

import de.tum.cit.aet.hephaestus.mentoring.sessions.ToolDisconnects;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredSessionDeletions;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class RestoredSessionDeletionsAdapter implements RestoredSessionDeletions {
    private final ToolDisconnects sessions;

    @Override
    public void deleteAgain(
            long workspaceId, long accountId, String conversation, @Nullable String message, Instant through) {
        sessions.deleteAgain(workspaceId, accountId, conversation, message, through);
    }
}
