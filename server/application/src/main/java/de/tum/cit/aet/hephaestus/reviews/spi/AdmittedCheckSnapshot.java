package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.List;
import java.util.UUID;

@RawCheckAccess
public record AdmittedCheckSnapshot(UUID id, CheckCandidate candidate, List<AdmittedProblemSnapshot> problems) {
    public AdmittedCheckSnapshot {
        problems = List.copyOf(problems);
    }
}
