package de.tum.cit.aet.hephaestus.practices.version;

import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "version", propagate = false)
public record PracticeReads(@JsonProperty(required = true) List<PracticeReadSource> sources)
        implements ClosedPracticeInput {
    public PracticeReads {
        var seen = new HashSet<String>();
        if (sources.size() > 100
                || sources.stream().anyMatch(source -> !seen.add(source.source().value()))) {
            throw new InvalidInputException("List each read source once, with at most 100 sources.");
        }
        sources = sources.stream()
                .sorted(Comparator.comparing(source -> source.source().value()))
                .toList();
    }
}
