package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.UUID;

/** Keeps the latest answer to the delete of a Slack reply on each erasure that waits for it. */
@FunctionalInterface
public interface ErasureReplyRecord {
    /**
     * @param question the entry of the question that the reply answers
     * @param code a code from a closed set, never a provider's free text
     */
    void note(long workspaceId, UUID question, String code);
}
