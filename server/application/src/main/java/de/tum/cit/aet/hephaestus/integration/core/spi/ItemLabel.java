package de.tum.cit.aet.hephaestus.integration.core.spi;

import org.jspecify.annotations.Nullable;

public record ItemLabel(
        long itemId,
        String label,
        String title,
        String noun,
        @Nullable Integer number,
        @Nullable String container,
        @Nullable String url,
        @Nullable IntegrationKind integration) {
    public ItemLabel {

        if (itemId <= 0 || label.isBlank() || title.isBlank() || noun.isBlank())
            throw new IllegalArgumentException("Invalid item label");
    }

    /** This label with its neutral name in place of its title. */
    public ItemLabel withoutTitle() {
        return new ItemLabel(itemId, label, label, noun, number, container, url, integration);
    }
}
