package de.tum.cit.aet.hephaestus.reviews.findings.spi;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckCandidate;
import de.tum.cit.aet.hephaestus.reviews.review.spi.RawCheckAccess;
import java.util.List;
import java.util.UUID;

@RawCheckAccess
public record AdmittedCheckSnapshot(UUID id, CheckCandidate candidate, List<AdmittedProblemSnapshot> problems) {
    public AdmittedCheckSnapshot {
        problems = List.copyOf(problems);
    }
}
