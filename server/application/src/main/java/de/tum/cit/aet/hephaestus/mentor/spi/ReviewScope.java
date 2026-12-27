package de.tum.cit.aet.hephaestus.mentor.spi;

import java.util.UUID;

/** The account or team that owns a request. */
public sealed interface ReviewScope {
    record Personal(long accountId) implements ReviewScope {}

    record Team(long workspaceId, UUID teamId) implements ReviewScope {}
}
