package de.tum.cit.aet.hephaestus.organizations.workspaces.instance;

import org.springframework.modulith.NamedInterface;

/** The footer link on the web app's index page. */
@NamedInterface("webapp-config")
public interface PublicUsageLink {
    /**
     * Whether the page was on at the last background read, at most 30 seconds ago, for the footer link of each page
     * load. It never reads the database, so a page load never waits for it. Until the first read, and while the
     * database cannot answer, it keeps the last value it knew, starting from off.
     */
    boolean lastKnownAllowed();
}
