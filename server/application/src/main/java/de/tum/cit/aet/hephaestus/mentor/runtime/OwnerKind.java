package de.tum.cit.aet.hephaestus.mentor.runtime;

/**
 * Whose mentor work a row is: a person's, or a project team's (ADR 0158). The requester stays the account that asked,
 * so a person's erasure and export still find their own words.
 */
public enum OwnerKind {
    PERSONAL,
    TEAM
}
