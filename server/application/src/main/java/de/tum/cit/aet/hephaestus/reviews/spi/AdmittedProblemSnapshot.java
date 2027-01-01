package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.UUID;

@RawCheckAccess
public record AdmittedProblemSnapshot(UUID id, ProblemCandidate candidate) {}
