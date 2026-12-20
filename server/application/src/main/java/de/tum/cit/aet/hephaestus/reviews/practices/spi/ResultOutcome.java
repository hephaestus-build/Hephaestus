package de.tum.cit.aet.hephaestus.reviews.practices.spi;

public enum ResultOutcome {
    MET,
    NOT_MET,
    DOES_NOT_APPLY,
    COULD_NOT_DETERMINE;

    public boolean isMet() {
        return this == MET;
    }
}
