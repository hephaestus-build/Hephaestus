package de.tum.cit.aet.hephaestus.learning.spi;

import com.fasterxml.jackson.annotation.JsonValue;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/** A practice names the same work across integrations. Evidence retains the native item kind. */
public record PracticeKind(@JsonValue String value) {
    public PracticeKind {
        if (value.length() > ItemKind.MAX_LENGTH || !value.matches("[a-z][a-z0-9_]*([.][a-z][a-z0-9_]*)?"))
            throw new IllegalArgumentException("Choose a supported kind of work.");
    }

    public static PracticeKind of(ItemKind kind) {
        return new PracticeKind(kind.common());
    }

    public boolean matches(ItemKind kind) {
        return value.equals(kind.common());
    }

    public List<ItemDescriptor> descriptors(Collection<ItemDescriptor> items) {
        return items.stream()
                .filter(item -> item.reviewable() && matches(item.kind()))
                .sorted(Comparator.comparing(item -> item.kind().value()))
                .toList();
    }
}
