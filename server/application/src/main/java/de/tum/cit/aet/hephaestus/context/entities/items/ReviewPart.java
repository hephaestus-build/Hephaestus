package de.tum.cit.aet.hephaestus.context.entities.items;

import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CitationCapabilities;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CitationRequirement;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceSections;
import java.util.Optional;
import java.util.Set;

/** A practice can cite a part only under the policy declared by the integration that reads it. */
public record ReviewPart(
        SourceKind kind,
        String part,
        String displayName,
        boolean supportsEmpty,
        CitationCapabilities citation,
        Set<SourceUsePurpose> uses,
        Optional<String> followFrom) {
    private static final Set<SourceUsePurpose> ORDINARY = Set.of(
            SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW,
            SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY,
            SourceUsePurpose.CONVERSATIONAL_MENTORING,
            SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW);
    /** The name of a source that is the list of the versions of an item. It is no part type. */
    public static final String VERSIONS = "versions";

    public static final CitationCapabilities TEXT =
            new CitationCapabilities(CitationRequirement.FORBIDDEN, CitationRequirement.FORBIDDEN);

    /** @param root the part type that a follow starts at, or an empty text for the item */
    public static ReviewPart relation(SourceKind kind, String root, String relation, String displayName) {
        return new ReviewPart(kind, relation, displayName, true, TEXT, ORDINARY, Optional.of(root));
    }

    public ReviewPart {
        uses = Set.copyOf(uses);
        if (!SourceSections.validName(part) || displayName.isBlank() || uses.isEmpty())
            throw new IllegalArgumentException("Invalid review part");
    }

    public ReviewPart(SourceKind kind, String part, String displayName, boolean supportsEmpty) {
        this(kind, part, displayName, supportsEmpty, TEXT, ORDINARY, Optional.empty());
    }

    public ReviewPart(SourceKind kind, String part, String displayName, CitationRequirement side) {
        this(
                kind,
                part,
                displayName,
                true,
                new CitationCapabilities(side, CitationRequirement.OPTIONAL),
                ORDINARY,
                Optional.empty());
    }
}
