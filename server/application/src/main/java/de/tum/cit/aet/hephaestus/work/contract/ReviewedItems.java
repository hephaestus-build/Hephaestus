package de.tum.cit.aet.hephaestus.work.contract;

import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;

/** Sources ignore other kinds and mark only the version that the review used. */
public interface ReviewedItems {
    void reviewed(ItemRef item, ItemVersion version);
}
