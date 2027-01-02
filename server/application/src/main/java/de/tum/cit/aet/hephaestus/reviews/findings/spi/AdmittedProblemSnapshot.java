package de.tum.cit.aet.hephaestus.reviews.findings.spi;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.review.spi.RawCheckAccess;
import java.util.UUID;

@RawCheckAccess
public record AdmittedProblemSnapshot(UUID id, ProblemCandidate candidate) {}
