package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.egress.provider.SourceControlContract;
import de.tum.cit.aet.hephaestus.platform.persistence.events.ContentFree;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * A command found when a sync first stores a comment. The transaction still owns the comment.
 *
 * @param replyAddress as in {@link ReviewCommandStored}
 */
@SourceControlContract
public record SyncedReviewCommand(
        @ContentFree IntegrationKind kind,
        long workspaceId,
        long connectionId,
        long pullRequestId,
        long serverId,
        long authorId,
        long commentId,
        long repositoryNativeId,
        @ContentFree @Nullable String replyAddress,
        @Nullable Instant createdAt) {}
