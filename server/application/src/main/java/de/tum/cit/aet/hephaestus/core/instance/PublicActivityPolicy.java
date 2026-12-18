package de.tum.cit.aet.hephaestus.core.instance;

import org.springframework.modulith.NamedInterface;

@NamedInterface("public-activity")
public interface PublicActivityPolicy {
    boolean allowed();
}
