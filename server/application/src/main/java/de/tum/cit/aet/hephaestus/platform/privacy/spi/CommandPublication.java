package de.tum.cit.aet.hephaestus.platform.privacy.spi;

/** The stored command event that identifies its author by serverId and authorNativeId. */
public record CommandPublication(Class<?> eventType) {}
