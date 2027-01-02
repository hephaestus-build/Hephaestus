package de.tum.cit.aet.hephaestus.context.integrations.slack.privacy.adapter;

import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackChannelErasure;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredSlackChannelErasures;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** The channel erasure that an admin's revoke and Slack's deletion run, again; it works while Slack is turned off. */
@Component
@ConditionalOnServerRole
class SlackChannelRecoveryAdapter implements RestoredSlackChannelErasures {
    private final SlackChannelErasure erasure;

    SlackChannelRecoveryAdapter(SlackChannelErasure erasure) {
        this.erasure = erasure;
    }

    @Override
    public void eraseAgain(
            long workspaceId,
            String channelId,
            Instant erasedAt,
            Instant copiesErasedThrough,
            @Nullable Boolean collected) {
        erasure.replay(workspaceId, channelId, erasedAt, copiesErasedThrough, collected);
    }
}
