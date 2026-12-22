package de.tum.cit.aet.hephaestus.connections.slack;

import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;

/** Slack answered a call of the workspace that {@code token} has ended. */
record SlackTokenEndedEvent(long workspaceId, BearerToken token) {}
