package de.tum.cit.aet.hephaestus.integration.core.spi;

/**
 * Whether the provider shows a repository to anyone, judged when asked (ADR 0125 decision 7). A repository counts as
 * public only while a sync of the workspace confirms it (ADR 0093 decision 13), so the answer tells a repository that is
 * not public from one whose public visibility no sync confirmed recently.
 */
public interface PublicOnProvider {
    /**
     * @param repositoryId the repository that a {@code scm.repository} item names as its source
     */
    Answer publicOnProvider(long workspaceId, long repositoryId);

    enum Answer {
        /** Public, and a sync confirmed that within the maximum age. */
        PUBLIC,
        /** Private or internal, or gone from Hephaestus. */
        NOT_PUBLIC,
        /** Stored as public, but no sync confirmed it within the maximum age. */
        UNCONFIRMED
    }
}
