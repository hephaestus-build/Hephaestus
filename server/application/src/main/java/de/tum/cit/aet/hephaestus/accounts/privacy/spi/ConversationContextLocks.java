package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.Collection;

/**
 * The context fence of a workspace's conversation turns, for an eraser outside the conversation module. An eraser that
 * removes what turns read or cite takes it after its integration rows and before its first practices row. The order is
 * in {@code docs/contributor/transactions.mdx} § Lock in one order.
 */
public interface ConversationContextLocks {

    /** Holds the fence of each workspace exclusively, in id order, until the caller's transaction ends. */
    void exclude(Collection<Long> workspaceIds);

    /**
     * Refuses to go on unless the caller's transaction holds the workspace's fence exclusively.
     *
     * @throws IllegalStateException when it does not: the caller took its locks in the wrong order
     */
    void requireExcluded(long workspaceId);
}
