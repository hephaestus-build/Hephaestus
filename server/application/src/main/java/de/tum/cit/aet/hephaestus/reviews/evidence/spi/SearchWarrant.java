package de.tum.cit.aet.hephaestus.reviews.evidence.spi;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** @param hits what the matches of the search are, and why they do not show what the check calls absent */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SearchWarrant(
        List<SourceKind> consulted,
        String lookedFor,
        String boundary,
        @Nullable String hits) {
    public SearchWarrant {
        consulted = List.copyOf(consulted);
    }
}
