package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.events.ContentFree;
import de.tum.cit.aet.hephaestus.platform.provider.SourceControlContract;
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
        long providerId,
        long authorId,
        long commentId,
        long repositoryNativeId,
        @ContentFree @Nullable String replyAddress,
        @Nullable Instant createdAt) {}
