package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.events.ContentFree;
import de.tum.cit.aet.hephaestus.platform.provider.SourceControlContract;
import org.jspecify.annotations.Nullable;

/**
 * A provider sent a new comment that asks for a review, and Work stored it. The transaction still owns the comment, so
 * a listener that fails keeps the comment out, and the provider event runs again. Work has checked that a person wrote
 * the comment, that it still holds the command, and that the answer does not come too late.
 *
 * @param repositoryPath the path at the time of the comment
 * @param discussionId the discussion of the comment, as the provider sent it; null when the provider has none
 */
@SourceControlContract
public record ReviewCommandStored(
        @ContentFree IntegrationKind kind,
        long workspaceId,
        long connectionId,
        long providerId,
        long pullRequestId,
        long authorId,
        long commentId,
        @ContentFree String repositoryPath,
        int pullRequestNumber,
        @Nullable Long pullRequestNativeId,
        @ContentFree @Nullable String discussionId) {}
