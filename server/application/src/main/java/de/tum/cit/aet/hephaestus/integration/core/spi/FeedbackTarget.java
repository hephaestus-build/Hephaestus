package de.tum.cit.aet.hephaestus.integration.core.spi;

import org.jspecify.annotations.Nullable;

/** The command comment identifies a reply on this work. It never selects the work or its connection. */
public record FeedbackTarget(
        ItemRef item,
        IntegrationRef integration,
        ItemVersion version,
        @Nullable Long commandCommentId) {
    public FeedbackTarget(ItemRef item, IntegrationRef integration, ItemVersion version) {
        this(item, integration, version, null);
    }
}
