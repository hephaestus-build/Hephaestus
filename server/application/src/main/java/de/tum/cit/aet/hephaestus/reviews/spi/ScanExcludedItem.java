package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.work.spi.ItemExclusionReason;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;

/** Inventory evidence, outside the eligible practice/file membership. */
public record ScanExcludedItem(ItemRef item, ItemExclusionReason reason, long sizeBytes) {}
