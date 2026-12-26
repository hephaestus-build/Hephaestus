package de.tum.cit.aet.hephaestus.practices.version;

import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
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
