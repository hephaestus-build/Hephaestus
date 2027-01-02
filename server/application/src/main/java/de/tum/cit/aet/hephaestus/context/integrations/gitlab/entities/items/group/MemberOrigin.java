package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group;

/** How a person came to a group or project. A removed group member loses exactly what this and the group's id name. */
public enum MemberOrigin {
    DIRECT,
    INHERITED,
    INVITED,
    /** Stored before the origin was read. The next list of members replaces the row. */
    UNKNOWN,
}
