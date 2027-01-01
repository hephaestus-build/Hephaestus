package de.tum.cit.aet.hephaestus.notifications.subscriptions;

/** Whether the instance has both a mail relay and a sender address. */
public record EmailAvailability(boolean configured) {}
