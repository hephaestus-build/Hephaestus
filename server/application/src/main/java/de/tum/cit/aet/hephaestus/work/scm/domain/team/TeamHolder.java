package de.tum.cit.aet.hephaestus.work.scm.domain.team;

/** A team and the organization that holds it. */
public record TeamHolder(long teamNativeId, long organizationId, long organizationNativeId) {}
