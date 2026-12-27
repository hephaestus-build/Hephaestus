package de.tum.cit.aet.hephaestus.practices.version;

import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.List;
import java.util.Map;

/** {@code workflow.json} of a workflow package. {@link WorkflowFiles} checks the values. */
record WorkflowManifest(
        @JsonProperty(required = true) String format,
        @JsonProperty(required = true) String name,
        @JsonProperty(required = true) boolean runsTogether,
        @JsonProperty(required = true) List<Step> steps,
        @JsonProperty(required = true) Map<String, Part> practices)
        implements ClosedPracticeInput {
    WorkflowManifest {
        steps = List.copyOf(steps);
        practices = Map.copyOf(practices);
    }

    record Step(
            @JsonProperty(required = true) String name,
            @JsonProperty(required = true) String label) implements ClosedPracticeInput {}

    /** What the package says about one of its practices. */
    record Part(
            @JsonProperty(required = true) ItemKind itemKind,
            @JsonProperty(required = true) List<String> modelPurposes,
            @JsonProperty(required = true) PracticeReads reads)
            implements ClosedPracticeInput {
        Part {
            modelPurposes = List.copyOf(modelPurposes);
        }
    }
}
