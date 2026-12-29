package de.tum.cit.aet.hephaestus.work.spi;

/** Sources ignore other kinds and mark only the version that the review used. */
public interface ReviewedItems {
    void reviewed(ItemRef item, ItemVersion version);
}
