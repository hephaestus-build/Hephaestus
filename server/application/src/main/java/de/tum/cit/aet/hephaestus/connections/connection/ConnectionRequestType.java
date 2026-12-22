package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;

/** The body that connects one kind. A provider adapter registers its own as a bean. */
public record ConnectionRequestType(IntegrationKind kind, Class<? extends CreateConnectionRequest> body) {}
