package de.tum.cit.aet.hephaestus.delivery.integration.core.spi;

import de.tum.cit.aet.hephaestus.core.event.ContentFree;
import org.jspecify.annotations.Nullable;

/**
 * A provider thread on a work item was resolved or reopened.
 *
 * @param threadRef the provider id of the thread
 * @param actor the provider id of the account that changed it, or null when the provider's event does not say
 */
public record WorkFeedbackThreadChangedEvent(
        long workspaceId,
        long itemId,
        @ContentFree String threadRef,
        boolean resolved,
        @ContentFree @Nullable String actor) {}
