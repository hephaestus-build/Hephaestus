package de.tum.cit.aet.hephaestus.work.spi;

import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Resolves a provider address to an active item in the requesting workspace, restricted to the given source when present. */
public interface ItemUrlResolver {
    Optional<ItemRef> resolve(long workspaceId, String url, @Nullable String sourceKey);
}
