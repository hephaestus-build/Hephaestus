package de.tum.cit.aet.hephaestus.practices.contract;

import java.time.Instant;

/** A version and a time at which it counted: the time of a result that names it. */
public record VersionAt(long versionId, Instant at) {}
