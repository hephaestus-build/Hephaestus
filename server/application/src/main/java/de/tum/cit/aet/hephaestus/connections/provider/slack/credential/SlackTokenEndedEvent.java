package de.tum.cit.aet.hephaestus.connections.provider.slack.credential;

import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;

/** Slack answered a call of the workspace that {@code token} has ended. */
public record SlackTokenEndedEvent(long workspaceId, BearerToken token) {}
