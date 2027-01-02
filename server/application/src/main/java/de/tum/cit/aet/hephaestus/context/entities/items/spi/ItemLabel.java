package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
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

    /** This label with its neutral name in place of its title, which is also the label of an item without a number. */
    public ItemLabel withoutTitle() {
        String name = number == null ? noun : label;
        return new ItemLabel(itemId, name, name, noun, number, container, url, integration);
    }
}
