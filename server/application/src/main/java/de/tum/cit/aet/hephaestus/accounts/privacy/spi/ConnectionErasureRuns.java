package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

/** Takes the result of each pass that erases the data of removed connections, so that its alert covers the pass. */
public interface ConnectionErasureRuns {

    /**
     * @param erased the connections whose data the pass erased
     * @param complete false when a connection is past its erasure date and its data is still stored
     */
    void ended(long erased, boolean complete);
}
