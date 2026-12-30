package de.tum.cit.aet.hephaestus.connections.integrations.slack.credential;

import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle.BearerToken;

/** Slack answered a call of the workspace that {@code token} has ended. */
public record SlackTokenEndedEvent(long workspaceId, BearerToken token) {}
