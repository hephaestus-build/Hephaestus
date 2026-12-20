package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;

public record ScanListedItem(ItemRef item, ItemVersion version) {}
