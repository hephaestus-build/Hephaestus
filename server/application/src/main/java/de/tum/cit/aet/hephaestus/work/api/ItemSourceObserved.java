package de.tum.cit.aet.hephaestus.work.api;

/** A source write can establish current facts even when its review occasion already exists. */
public record ItemSourceObserved(long workspaceId, long itemId) {}
