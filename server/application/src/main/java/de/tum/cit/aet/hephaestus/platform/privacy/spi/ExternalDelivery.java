package de.tum.cit.aet.hephaestus.platform.privacy.spi;

/** One copy outside Hephaestus that may hold the person's words, by its provider locator. Ids only. */
public record ExternalDelivery(long workspaceId, String locator) {}
