package de.tum.cit.aet.hephaestus.workspaces.instance;

import org.springframework.modulith.NamedInterface;

@NamedInterface("public-activity")
public interface PublicActivityPolicy {
    boolean allowed();
}
