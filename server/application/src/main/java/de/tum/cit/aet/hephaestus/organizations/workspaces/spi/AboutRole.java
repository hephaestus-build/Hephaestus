package de.tum.cit.aet.hephaestus.organizations.workspaces.spi;

import de.tum.cit.aet.hephaestus.platform.web.OpenWireCode;

@OpenWireCode
public enum AboutRole {
    AUTHOR("author"),
    REVIEWER("reviewer"),
    ASSIGNEE("assignee"),
    MERGER("merged_by");

    private final String person;

    AboutRole(String person) {
        this.person = person;
    }

    /** The role as an item names it on its people. */
    public String person() {
        return person;
    }
}
