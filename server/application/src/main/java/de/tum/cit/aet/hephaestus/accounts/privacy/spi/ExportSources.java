package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

/** An owner-bound change must invalidate published copies in the transaction that changes the source. */
public interface ExportSources {
    void changed(long accountId);
}
