package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

public enum PersonSourceScope {
    CONVERSATIONS,
    DOCUMENTS,
    SCM_SOURCES,
    /** The items of project teams, by {@code team_item.id}. A person's scope selects none of these items. */
    TEAM_ITEMS
}
