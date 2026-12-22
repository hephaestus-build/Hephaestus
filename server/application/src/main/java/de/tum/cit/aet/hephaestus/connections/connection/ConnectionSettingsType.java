package de.tum.cit.aet.hephaestus.connections.connection;

/**
 * The settings of one way to connect, under their name in the stored row. Each tool registers its own as a bean, on
 * every server: a stored connection stays readable where the tool is turned off.
 */
public record ConnectionSettingsType(String storedName, Class<? extends ConnectionConfig> settings) {}
