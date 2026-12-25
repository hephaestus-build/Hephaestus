package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.List;
import java.util.UUID;

/**
 * Producers record the stable references on the exact rows they copy, before formatting their
 * content.
 */
public interface PersonDataCopyRecorder {

    /** Records a person whose words are copied, or whom the copy names. It says nothing about their changes. */
    void recordIdentity(PersonCopyIdentity identity);

    /**
     * Records a person who made the change that the copy is allowed to read: the author, a committer or a co-author of a
     * commit in it, or of a commit that is stored for the same work. Call it only after the person's consent allows the
     * copy, and never for a person of copied history.
     */
    void recordChangeMaker(PersonCopyIdentity identity);

    /**
     * The capture asked this person's AI choice, because the copied row holds their words or changes. A committer counts
     * too, also one whom the copy only names. It records their identity too.
     */
    void recordWriter(PersonCopyIdentity identity);

    void recordRepository(long repositoryId);

    /**
     * A copied row was written by another review job, whose own copy receipt indexes the people its
     * words may quote. The owner of the receipts resolves the dependency; the recorder only keeps
     * the job key.
     */
    void recordCopiedJob(UUID jobId);

    Capture begin();

    interface Capture extends AutoCloseable {
        /** Each person once. Those of {@link #recordChangeMaker} have the mark, and the others have none. */
        List<PersonCopyIdentity> identities();

        /** The people of {@link #identities} whose AI choice the capture asked, without what the copy says about them. */
        List<PersonCopyIdentity> writers();

        List<Long> repositoryIds();

        List<UUID> copiedJobIds();

        /**
         * Installs a durable receipt writer; producers call it before copying each referenced row.
         */
        void onChange(Runnable writer);

        @Override
        void close();
    }
}
