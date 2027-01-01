package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture;

/** The version of a diff that the provider names, with the three commits that it compares. */
public record ScmDiffVersion(long id, String base, String start, String head) {}
