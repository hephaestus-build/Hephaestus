package de.tum.cit.aet.hephaestus.connections.provider;

import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "provider", propagate = false)
public record BootstrapOwner(
        long nativeId,
        @Nullable String login,
        @Nullable String name,
        @Nullable String avatarUrl,
        @Nullable String htmlUrl,
        @Nullable Boolean bot) {}
