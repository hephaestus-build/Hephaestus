package de.tum.cit.aet.hephaestus.learning.version;

import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.learning.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.platform.web.ClosedPracticeInput;
import java.util.Objects;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "version", propagate = false)
public record PracticeReadSource(
        @JsonProperty(required = true) SourceKind source,
        @JsonProperty(required = true) ReadNeed need) implements ClosedPracticeInput {
    public PracticeReadSource {
        Objects.requireNonNull(source);
        Objects.requireNonNull(need);
    }
}
