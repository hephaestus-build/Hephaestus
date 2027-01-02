package de.tum.cit.aet.hephaestus.organizations.workspaces.instance;

import org.springframework.modulith.NamedInterface;

/** The two fields from the release lock that the web app displays. */
@NamedInterface("webapp-config")
public interface WebAppRelease {
    String environment();

    String commit();
}
