package de.tum.cit.aet.hephaestus.practices.version;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@NamedInterface(name = "version", propagate = false)
@Schema(additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
@JsonInclude(JsonInclude.Include.ALWAYS)
public record PracticeDefinition(
        @JsonProperty(value = "name", required = true) String name,
        @JsonProperty(value = "reviewOn", required = true) ReviewOn reviewOn,

        @JsonProperty(value = "appliesWhen", required = true) @Nullable
        AppliesWhen appliesWhen,

        @JsonProperty(value = "about", required = true) @Nullable
        AboutRole about,

        @JsonProperty(value = "reads", required = true) PracticeReads reads,
        @JsonProperty(value = "reviewedBy", required = true) ReviewedBy reviewedBy,
        @JsonProperty(value = "criteria", required = true) String criteria,

        @JsonProperty(value = "script", required = true) @Nullable
        String script,

        @JsonProperty(value = "scan", required = true) @Nullable
        ScanDefinition scan,

        @JsonProperty(value = "lineNotes", required = true) @JsonSetter(nulls = Nulls.FAIL)
        boolean lineNotes,

        @JsonProperty(value = "guidance", required = true) PracticeGuidance guidance,

        // Left out when absent: a definition without questions keeps the stored form it had before questions existed.
        // The response leaves it out too, so the schema must not call it required.
        @JsonProperty("questions")
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED, nullable = true)
        @Nullable
        List<PracticeQuestion> questions)
        implements ClosedPracticeInput {
    public PracticeDefinition {
        Objects.requireNonNull(name);
        Objects.requireNonNull(reviewOn);
        Objects.requireNonNull(reads);
        Objects.requireNonNull(reviewedBy);
        Objects.requireNonNull(criteria);
        Objects.requireNonNull(guidance);
        // One form for "no questions": an empty list reads as none.
        questions = questions == null || questions.isEmpty() ? null : List.copyOf(questions);
    }

    /**
     * The stored definition of a version, or null when this release cannot read it. A version keeps the form of the
     * release that saved it, so only the current version of a practice is sure to be readable.
     */
    public static @Nullable PracticeDefinition readable(JsonMapper json, JsonNode stored) {
        try {
            return json.treeToValue(stored, PracticeDefinition.class);
        } catch (JacksonException | IllegalArgumentException unreadable) {
            return null;
        }
    }

    /** The same definition with these instructions for the review. */
    public PracticeDefinition withCriteria(String instructions) {
        return with(instructions, script);
    }

    /** The definition for a workflow package, which checks the practice instead of a script. */
    public PracticeDefinition withoutScript() {
        return script == null ? this : with(criteria, null);
    }

    private PracticeDefinition with(String newCriteria, @Nullable String newScript) {
        return new PracticeDefinition(
                name,
                reviewOn,
                appliesWhen,
                about,
                reads,
                reviewedBy,
                newCriteria,
                newScript,
                scan,
                lineNotes,
                guidance,
                questions);
    }

    /** The context, evidence, judgement and limits of a review (ADR 0085). Switching the reviewer alone stays reversible. */
    public boolean changesCriteriaOf(PracticeDefinition current) {
        return !name.equals(current.name)
                || !Objects.equals(guidance.whyItMatters(), current.guidance.whyItMatters())
                || !criteria.equals(current.criteria)
                || !Objects.equals(appliesWhen, current.appliesWhen)
                || about != current.about
                || !reads.equals(current.reads)
                || !Objects.equals(script, current.script)
                || !Objects.equals(scan, current.scan)
                || !Objects.equals(questions, current.questions)
                || !reviewedBy.limits().equals(current.reviewedBy.limits());
    }

    /** What a pair of this practice reads at {@code level}: each listed file as the scan names it, or the item itself. */
    public PracticeReads reads(PracticeLevel level) {
        return level == PracticeLevel.MEMBER ? Objects.requireNonNull(scan).reads() : reads;
    }
}
