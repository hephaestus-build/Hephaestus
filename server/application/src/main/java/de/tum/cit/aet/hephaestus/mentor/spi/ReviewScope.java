package de.tum.cit.aet.hephaestus.mentor.spi;

import java.util.UUID;

/**
 * Whose mentor answers a sealed review: the reviewed person's, a project team's (ADR 0162 decision 3), or the work
 * place's, the reviewed item of a workspace (ADR 0160, amendment of 2026-12-08).
 */
public sealed interface ReviewScope {
    record Personal(long accountId) implements ReviewScope {}

    record Team(long workspaceId, UUID teamId) implements ReviewScope {}

    /** A work place names no person: its mentor reads only the review's scoped handoff. */
    record WorkPlace(long workspaceId, long workPlaceId) implements ReviewScope {}
}
