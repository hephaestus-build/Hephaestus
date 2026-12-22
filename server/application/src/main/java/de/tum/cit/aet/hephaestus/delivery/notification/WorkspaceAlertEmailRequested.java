package de.tum.cit.aet.hephaestus.delivery.notification;

import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttentionChangedEvent;

record WorkspaceAlertEmailRequested(IntegrationAttentionChangedEvent change, long accountId) {}
