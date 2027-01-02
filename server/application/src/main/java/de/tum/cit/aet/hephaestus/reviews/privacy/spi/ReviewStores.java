package de.tum.cit.aet.hephaestus.reviews.privacy.spi;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;

/** Each module supplies the review records it stores. Their export and erasure keep the same owner. */
public interface ReviewStores extends PersonDataCatalog {}
