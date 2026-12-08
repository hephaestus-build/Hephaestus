package de.tum.cit.aet.hephaestus.mentor.runtime;

/**
 * Whose mentor work a row is: a person's, a project team's (ADR 0158), or a work place's (ADR 0160, amendment of
 * 2026-12-08). The requester stays the account that asked, so a person's erasure and export still find their own
 * words. A work place is the reviewed item of a workspace: only a sealed review's event, request and attempts are its
 * own, and none of them names a person.
 */
public enum OwnerKind {
    PERSONAL,
    TEAM,
    WORK_PLACE
}
