package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;

/** The body that connects one kind. A provider adapter registers its own as a bean. */
public record ConnectionRequestType(IntegrationKind kind, Class<? extends CreateConnectionRequest> body) {}
