package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * Erases again, after a database restore, a Slack channel that an admin revoked or that Slack deleted after the recovery
 * point, as the erasure recovery manifest lists it.
 */
public interface RestoredSlackChannelErasures {

    /**
     * Erases the original consent period and redacts restored tool results through the recorded copy cutoff.
     *
     * @param collected whether the erasure also took the answers that used the channel's messages; absent in an entry
     *     from before the erasure recorded it
     */
    void eraseAgain(
            long workspaceId,
            String channelId,
            Instant erasedAt,
            Instant copiesErasedThrough,
            @Nullable Boolean collected);
}
