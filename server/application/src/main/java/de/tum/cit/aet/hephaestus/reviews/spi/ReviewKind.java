package de.tum.cit.aet.hephaestus.reviews.spi;

public enum ReviewKind {
    ITEM,
    SCAN,
    TRIAL;

    /** A trial pins and checks one item in the same way as an item review. */
    public boolean checksOneItem() {
        return this == ITEM || this == TRIAL;
    }
}
