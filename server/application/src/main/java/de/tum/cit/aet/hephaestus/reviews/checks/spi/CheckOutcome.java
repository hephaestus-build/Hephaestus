package de.tum.cit.aet.hephaestus.reviews.checks.spi;

public enum CheckOutcome {
    MET,
    NOT_MET,
    DOES_NOT_APPLY,
    COULD_NOT_DETERMINE;

    public boolean isMet() {
        return this == MET;
    }
}
