package de.tum.cit.aet.hephaestus.context.evidence;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import java.util.Arrays;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Stable names for countable collections used by mechanical practice preconditions.
 * Storage paths remain internal to the evaluator.
 */
public enum EvidenceCollection {
    SCM_REVIEW_THREADS("scm.review-threads", "Review threads", new SourceKind("scm.review-threads")),

    SCM_REVIEW_DECISION_BODIES(
            "scm.review-decision-bodies", "Review decision bodies", new SourceKind("scm.review-threads")),

    SCM_INLINE_REVIEW_COMMENTS(
            "scm.inline-review-comments", "Inline review comments", new SourceKind("scm.pull-request.comments")),

    SCM_GENERAL_REVIEW_COMMENTS(
            "scm.general-review-comments", "General review comments", new SourceKind("scm.general-review-comments"));

    private final String id;
    private final String label;

    @SuppressWarnings("ImmutableEnumChecker") // SourceKind is a record of one final String
    private final SourceKind sourceKind;

    EvidenceCollection(String id, String label, SourceKind sourceKind) {
        this.id = id;
        this.label = label;
        this.sourceKind = sourceKind;
    }

    @JsonValue
    public String id() {
        return id;
    }

    public String label() {
        return label;
    }

    public SourceKind sourceKind() {
        return sourceKind;
    }

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static EvidenceCollection of(String id) {
        Objects.requireNonNull(id, "id");
        return Arrays.stream(values())
                .filter(collection -> collection.id.equals(id))
                .findFirst()
                .orElseThrow(
                        () -> new IllegalArgumentException("“Evidence present” (evidenceHasItems) counts one of these: "
                                + Arrays.stream(values())
                                        .map(EvidenceCollection::id)
                                        .collect(Collectors.joining(", "))
                                + ". " + id + " is not one of them."));
    }

    @Override
    public String toString() {
        return id;
    }
}
