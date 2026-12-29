package de.tum.cit.aet.hephaestus.reviews.review;

import java.util.UUID;

/** A wake for a recorded occasion. The ledger stores when to offer it again if the wake is lost. */
public record ItemEventOffered(long workspaceId, UUID eventId, long itemId) {}
