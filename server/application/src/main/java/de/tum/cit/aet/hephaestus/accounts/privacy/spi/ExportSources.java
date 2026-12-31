package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

/** An owner-bound change must invalidate published copies in the transaction that changes the source. */
public interface ExportSources {
    void changed(long accountId);

    /**
     * Withdraws the ready exports at once. Unlike {@link #changed} it waits for no export that is being built and for no
     * row that somebody else holds, so a transaction that holds other people's locks can call it. A caller that must
     * reach those too calls {@link #changed} later.
     */
    void withdrawReady(long accountId);
}
