package de.tum.cit.aet.hephaestus.practices.version;

import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** {@code workflow.json} of a workflow package. {@link WorkflowFiles} checks the values. */
record WorkflowManifest(
        @JsonProperty(required = true) String format,
        @JsonProperty(required = true) String name,
        @JsonProperty(required = true) boolean runsTogether,
        @JsonProperty(required = true) List<Step> steps,
        @JsonProperty(required = true) Map<String, Part> practices)
        implements ClosedPracticeInput {
    WorkflowManifest {
        Objects.requireNonNull(format);
        Objects.requireNonNull(name);
        steps = List.copyOf(steps);
        practices = Map.copyOf(practices);
    }

    /** @param file the program of a step that is a child workflow: {@code lib/<name>.ts} of the package */
    record Step(
            @JsonProperty(required = true) String name,
            @JsonProperty(required = true) String label,
            @JsonProperty(required = true) String kind,
            @Nullable String file)
            implements ClosedPracticeInput {
        Step {
            Objects.requireNonNull(name);
            Objects.requireNonNull(label);
            Objects.requireNonNull(kind);
        }
    }

    /** What the package says about one of its practices. The definition of the practice alone names its reads and its scan. */
    record Part(
            @JsonProperty(required = true) ItemKind itemKind,
            @JsonProperty(required = true) List<String> modelPurposes) implements ClosedPracticeInput {
        Part {
            Objects.requireNonNull(itemKind);
            modelPurposes = List.copyOf(modelPurposes);
        }
    }
}
