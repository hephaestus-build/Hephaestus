package de.tum.cit.aet.hephaestus.connections.provider;

import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "provider", propagate = false)
public record SelectedRepository(long nativeId, String nameWithOwner) {}
