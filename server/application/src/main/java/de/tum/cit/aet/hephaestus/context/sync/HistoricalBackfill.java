package de.tum.cit.aet.hephaestus.context.sync;

/** An integration fetches one batch of history from before its initial sync window. */
public interface HistoricalBackfill {
    void runScheduledBatch();
}
