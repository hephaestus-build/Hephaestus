package de.tum.cit.aet.hephaestus.agentruns.practices.spi;

/** The inputs that this server holds for runs. Reviews, which prepares them, implements this port. */
public interface EndedRunInputs {
    /** Releases the inputs of every run that ended or that a later claim holds. */
    void releaseEnded();
}
