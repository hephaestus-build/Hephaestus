package de.tum.cit.aet.hephaestus.platform.privacy.spi;

import java.io.Serial;

/**
 * Hephaestus is still sending or removing a copy outside Hephaestus, or one ended during the step, so the step of the
 * store cannot end. The pass ends without a failure, and a later one starts the step again. The store makes sure that
 * each send and each removal ends.
 */
public final class PersonDataStillRemoving extends RuntimeException {
    @Serial
    private static final long serialVersionUID = 1L;

    public PersonDataStillRemoving() {
        super("Hephaestus is still sending or removing a comment");
    }
}
