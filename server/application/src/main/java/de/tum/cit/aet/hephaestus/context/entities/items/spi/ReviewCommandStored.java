package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.egress.provider.SourceControlContract;
import de.tum.cit.aet.hephaestus.platform.persistence.events.ContentFree;
import org.jspecify.annotations.Nullable;

/**
 * A provider sent a new comment that asks for a review, and Work stored it. The transaction still owns the comment, so
 * a listener that fails keeps the comment out, and the provider event runs again. Work has checked that a person wrote
 * the comment, that it still holds the command, and that the answer does not come too late.
 *
 * @param replyAddress where an answer to the comment goes, in the form that the tool's reply sink reads; null when the
 *     tool named no such place
 */
@SourceControlContract
public record ReviewCommandStored(
        @ContentFree IntegrationKind kind,
        long workspaceId,
        long connectionId,
        long serverId,
        long pullRequestId,
        long authorId,
        long commentId,
        @ContentFree @Nullable String replyAddress) {}
