package de.tum.cit.aet.hephaestus.integration.core.spi;

/**
 * Whether the provider shows a workspace's repository to anyone, judged when asked (ADR 0125 decision 7). A repository
 * counts as public only while a sync confirms it ({@code PublicRepositoryVisibility}, ADR 0093 decision 13).
 */
public interface PublicOnProvider {
    Answer publicOnProvider(long workspaceId, long itemId);

    enum Answer {
        /** Public, and a sync confirmed that within the maximum age. */
        PUBLIC,
        /** Private or internal, gone from the provider, or not a repository. */
        NOT_PUBLIC,
        /** Stored as public, but no sync confirmed it within the maximum age. */
        UNCONFIRMED
    }
}
