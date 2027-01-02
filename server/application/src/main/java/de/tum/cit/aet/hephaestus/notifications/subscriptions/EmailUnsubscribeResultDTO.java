package de.tum.cit.aet.hephaestus.notifications.subscriptions;

/** Only an active link changes a choice. Expired, unknown and used links have the same result. */
public record EmailUnsubscribeResultDTO(boolean disabled) {}
