package de.tum.cit.aet.hephaestus.integration.core.spi;

/**
 * Whether the provider shows a workspace's item to anyone, judged when asked. The scan export covers only repositories
 * that are public on the provider (ADR 0125 decision 7). An internal repository is seen by some people only, so it is
 * not public; an item that is not a repository is not either.
 */
public interface PublicOnProvider {
    boolean publicOnProvider(long workspaceId, long itemId);
}
