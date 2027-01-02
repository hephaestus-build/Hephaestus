package de.tum.cit.aet.hephaestus.learning.spi;

import com.fasterxml.jackson.annotation.JsonValue;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;

/** A practice names the same work across integrations. Evidence retains the native item kind. */
public record PracticeKind(@JsonValue String value) {
    public PracticeKind {
        if (value.length() > ItemKind.MAX_LENGTH || !value.matches("[a-z][a-z0-9_]*([.][a-z][a-z0-9_]*)?"))
            throw new IllegalArgumentException("Choose a supported kind of work.");
    }
}
