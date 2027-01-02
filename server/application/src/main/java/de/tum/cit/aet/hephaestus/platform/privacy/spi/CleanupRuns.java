package de.tum.cit.aet.hephaestus.platform.privacy.spi;

/** Counts how the cleanups of personal data end, so that their alert covers each one. */
public interface CleanupRuns {
    /** Register a unique, fixed name at construction so the alert sees zero even if the cleanup never runs. */
    Cleanup cleanup(String name);

    interface Cleanup {
        /** @param complete false when due data may remain for the next run */
        void ended(long removed, boolean complete);

        /** @param removed what the run removed before it failed */
        void failed(long removed);
    }
}
