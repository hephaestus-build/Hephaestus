package de.tum.cit.aet.hephaestus.core.privacy.spi;

public enum PersonSourceScope {
    CONVERSATIONS,
    DOCUMENTS,
    SCM_SOURCES,
    /** The items of project teams, by {@code team_item.id}. Their sources are never frozen: the work stays with the team. */
    TEAM_ITEMS
}
