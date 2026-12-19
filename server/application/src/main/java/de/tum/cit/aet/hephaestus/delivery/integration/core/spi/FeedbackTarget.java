package de.tum.cit.aet.hephaestus.delivery.integration.core.spi;

import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemVersion;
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
