package de.tum.cit.aet.hephaestus.reviews.practices.spi;

public record WithheldItem(long practiceId, long itemId, String reason) {}
