package de.tum.cit.aet.hephaestus.connections.integrations;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;

/**
 * The settings of one way to connect, under their name in the stored row. Each tool registers its own as a bean, on
 * every server: a stored connection stays readable where the tool is turned off. A tool without one can have no
 * connection.
 */
public record ConnectionSettingsType(
        IntegrationKind kind, String storedName, Class<? extends ConnectionConfig> settings) {}
