package de.tum.cit.aet.hephaestus.work.evidence;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public record SourceContract(
        SourceKind kind,
        String displayName,
        String description,
        String selectionScope,
        Set<String> itemKinds,
        boolean defaultRequirement,
        SourceAuthority authority,
        @JsonProperty("identity") IdentityPolicy identityPolicy,
        boolean supportsComplete,
        boolean supportsEmpty,
        PrivacyClass privacyClass,
        Set<SourceAbsenceState> supportedAbsenceStates,
        RetentionPolicy retentionPolicy,
        ErasurePolicy erasurePolicy,
        List<SourceUsePurpose> permittedUses,
        CitationCapabilities citation) {
    public SourceContract {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(citation, "citation");
        displayName = requireText(displayName, "displayName", kind);
        description = requireText(description, "description", kind);
        selectionScope = requireText(selectionScope, "selectionScope", kind);
        itemKinds = Set.copyOf(Objects.requireNonNull(itemKinds, "itemKinds"));
        if (itemKinds.isEmpty() || itemKinds.stream().anyMatch(value -> value == null || value.isBlank())) {
            throw new IllegalArgumentException("itemKinds must contain non-blank values: " + kind);
        }
        Objects.requireNonNull(authority, "authority");
        Objects.requireNonNull(identityPolicy, "identityPolicy");
        // Only a source read straight from upstream, or derived from one without discarding anything,
        // can be anchored to an identity that cannot change under it. A mirror reflects upstream state
        // that moves independently, so calling its capture pinned would report a copy that has since
        // drifted as demonstrably current.
        if (identityPolicy.mode() == IdentityMode.PINNED_IDENTITY
                && authority != SourceAuthority.UPSTREAM_SNAPSHOT
                && authority != SourceAuthority.DETERMINISTIC_DERIVATION) {
            throw new IllegalArgumentException("Only an upstream or lossless source can pin an identity: " + kind);
        }
        // A lossy derivation is a bounded summary of its subject, not the subject. Reporting one as
        // COMPLETE would answer "is all of it here?" with a yes that is true of the summary and false
        // of what a practice author asked about.
        if (authority == SourceAuthority.LOSSY_DERIVATION && supportsComplete) {
            throw new IllegalArgumentException("A lossy derivation cannot report COMPLETE: " + kind);
        }
        Objects.requireNonNull(privacyClass, "privacyClass");
        supportedAbsenceStates = Set.copyOf(Objects.requireNonNull(supportedAbsenceStates, "supportedAbsenceStates"));
        if (supportedAbsenceStates.isEmpty()) {
            throw new IllegalArgumentException("supportedAbsenceStates must not be empty: " + kind);
        }
        Objects.requireNonNull(retentionPolicy, "retentionPolicy");
        Objects.requireNonNull(erasurePolicy, "erasurePolicy");
        permittedUses = List.copyOf(Objects.requireNonNull(permittedUses, "permittedUses"));
        if (permittedUses.isEmpty() || new HashSet<>(permittedUses).size() != permittedUses.size()) {
            throw new IllegalArgumentException("permittedUses must be nonempty and contain unique purposes: " + kind);
        }
    }

    public boolean appliesTo(String itemKind) {
        return itemKinds.contains(itemKind);
    }

    private static String requireText(String value, String field, SourceKind kind) {
        Objects.requireNonNull(value, field);
        if (value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank: " + kind);
        }
        return value;
    }
}
