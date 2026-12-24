package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

public enum PersonSourceScope {
    CONVERSATIONS,
    DOCUMENTS,
    SCM_SOURCES,
    /** The items of project teams, by {@code team_item.id}. A person's scope selects none of these items. */
    TEAM_ITEMS,
    /**
     * The work that a member captured, by {@code captured_work.id}. A person's scope selects none of it: the store of
     * that work finds it by the account.
     */
    CAPTURED_WORK
}
