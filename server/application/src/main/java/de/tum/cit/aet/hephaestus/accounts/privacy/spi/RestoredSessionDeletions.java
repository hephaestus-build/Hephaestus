package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** Deletes again, after a restore, what a person deleted in a conversation with Hephaestus. */
public interface RestoredSessionDeletions {
    /**
     * @param conversation the conversation as its session names it
     * @param message the person's own message, or null for everything in the conversation up to {@code through}
     */
    void deleteAgain(long workspaceId, long accountId, String conversation, @Nullable String message, Instant through);
}
