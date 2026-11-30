package de.tum.cit.aet.hephaestus.core.privacy.spi;

/**
 * Another transaction holds a row that an erasure store needs. The pass stops without a failure, and a later pass
 * continues from the store. A store must not wait for such a row without a bound: the pass holds the person-data copy
 * fence, the holder can wait for that fence, and PostgreSQL sees no cycle between them.
 */
public class ErasureStoreBusyException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public ErasureStoreBusyException(Throwable cause) {
        super("Another transaction holds a row that an erasure store needs", cause);
    }
}
