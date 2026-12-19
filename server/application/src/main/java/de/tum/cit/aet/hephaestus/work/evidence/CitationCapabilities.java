package de.tum.cit.aet.hephaestus.work.evidence;

import java.util.Objects;

public record CitationCapabilities(CitationRequirement side, CitationRequirement commit) {
    public CitationCapabilities {
        Objects.requireNonNull(side, "side");
        Objects.requireNonNull(commit, "commit");
    }
}
