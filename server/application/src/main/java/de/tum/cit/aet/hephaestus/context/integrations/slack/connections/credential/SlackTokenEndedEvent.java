package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.credential;

import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;

/** Slack answered a call of the workspace that {@code token} has ended. */
public record SlackTokenEndedEvent(long workspaceId, BearerToken token) {}
