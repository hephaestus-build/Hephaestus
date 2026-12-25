package de.tum.cit.aet.hephaestus.delivery.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.provider.SourceControlContract;

/** Queues a fixed status message when a review command has no feedback to answer it. */
@SourceControlContract
public interface ReviewCommandReplies {
    void reply(IntegrationKind kind, String command, long workspaceId, long itemId, String address, String text);
}
