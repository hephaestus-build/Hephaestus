package de.tum.cit.aet.hephaestus.mentor.spi;

import java.util.UUID;

/** Whose mentor answers a sealed review: the reviewed person's, or a project team's (ADR 0162 decision 3). */
public sealed interface ReviewScope {
    record Personal(long accountId) implements ReviewScope {}

    record Team(long workspaceId, UUID teamId) implements ReviewScope {}
}
