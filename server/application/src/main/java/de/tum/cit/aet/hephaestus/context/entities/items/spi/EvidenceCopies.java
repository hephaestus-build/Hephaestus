package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import java.io.IOException;
import java.nio.file.Path;

/**
 * Temporary copies of work on this server. A copy keeps the admission of its capture until its files are removed, so an
 * erasure of a person waits for it.
 */
public interface EvidenceCopies {
    /**
     * Admits a capture of the workspace's work on the calling thread. A capture inside another one of the same
     * workspace shares its admission. Close them in their nesting order.
     */
    PersonDataCopyFence.Lease capture(long workspaceId);

    /** A new empty directory under the thread's open capture of this workspace. */
    Copy directory(long workspaceId) throws IOException;

    /** Removes the copies without a live owner. Returns how many it could not remove. */
    int removeAbandoned();

    /** Closing it removes the files. A failed removal is tried again, and keeps the admission. */
    interface Copy extends AutoCloseable {
        Path path();

        @Override
        void close() throws IOException;
    }
}
