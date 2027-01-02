package de.tum.cit.aet.hephaestus.platform.privacy.spi;

/** The organization owns the deadline and the lock that admits each pass of erasure. */
public interface OrganizationErasureState {
    double oldestOverdueSeconds();

    void markRestored();

    boolean due();

    boolean finish();
}
