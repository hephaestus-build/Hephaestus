package de.tum.cit.aet.hephaestus.reviews.practices.spi;

import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemVersion;

public record ScanListedItem(ItemRef item, ItemVersion version) {}
