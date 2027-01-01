package de.tum.cit.aet.hephaestus.operations.installation.settings.spi;

/** Whether the public usage page is on. */
public interface PublicUsagePolicy {
    /** Reads the switch from the database, so a change applies to the next read of the page. */
    boolean allowed();
}
