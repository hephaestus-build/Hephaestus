package de.tum.cit.aet.hephaestus.work.integrations.gitlab.group;

/** How a person came to a group or project. A removed group member loses exactly what this and the group's id name. */
public enum MemberOrigin {
    DIRECT,
    INHERITED,
    INVITED,
    /** Stored before the origin was read. The next list of members replaces the row. */
    UNKNOWN,
}
