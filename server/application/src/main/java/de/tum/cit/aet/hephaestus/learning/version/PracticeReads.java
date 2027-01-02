package de.tum.cit.aet.hephaestus.learning.version;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import de.tum.cit.aet.hephaestus.platform.web.ClosedPracticeInput;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "version", propagate = false)
public record PracticeReads(
        @JsonProperty(required = true) List<PracticeReadSource> sources,

        @JsonInclude(JsonInclude.Include.NON_NULL) @JsonSetter(contentNulls = Nulls.FAIL) @Nullable
        List<String> extensions)
        implements ClosedPracticeInput {
    public PracticeReads(List<PracticeReadSource> sources) {
        this(sources, null);
    }

    public PracticeReads {
        var seen = new HashSet<String>();
        if (sources.size() > 100
                || sources.stream().anyMatch(source -> !seen.add(source.source().value()))) {
            throw new InvalidInputException("List each read source once, with at most 100 sources.");
        }
        sources = sources.stream()
                .sorted(Comparator.comparing(source -> source.source().value()))
                .toList();
        if (extensions != null) {
            if (extensions.isEmpty()
                    || extensions.size() > 64
                    || extensions.size() != Set.copyOf(extensions).size()
                    || extensions.stream().anyMatch(ext -> ext.length() > 508 || !ext.matches("[.][a-zA-Z0-9]+"))) {
                throw new InvalidInputException("List 1 to 64 distinct file extensions, each starting with a dot.");
            }
            extensions = extensions.stream().sorted().toList();
        }
    }
}
