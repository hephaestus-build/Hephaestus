package de.tum.cit.aet.hephaestus.work.integrations.github.team;

/** A team and the organization that holds it. */
public record TeamHolder(long teamNativeId, long organizationId, long organizationNativeId) {}
