package de.tum.cit.aet.hephaestus.learning.version;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.learning.spi.PracticeKind;
import de.tum.cit.aet.hephaestus.platform.web.ClosedPracticeInput;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record CatalogPracticeDocument(
        PracticeKind kind,
        @Nullable String groupSlug,
        PracticeDefinition definition,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable FolderWorkflow workflow) {
    public CatalogPracticeDocument(PracticeKind kind, @Nullable String groupSlug, PracticeDefinition definition) {
        this(kind, groupSlug, definition, null);
    }

    public CatalogPracticeDocument {
        Objects.requireNonNull(kind);
        Objects.requireNonNull(definition);
    }

    public Content content() {
        return new Content(groupSlug, definition, workflow);
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Content(
            @Nullable String groupSlug,
            PracticeDefinition definition,

            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable
            FolderWorkflow workflow)
            implements ClosedPracticeInput {}
}
