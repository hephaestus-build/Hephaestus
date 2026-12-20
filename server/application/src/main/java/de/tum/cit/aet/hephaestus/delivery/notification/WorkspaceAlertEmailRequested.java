package de.tum.cit.aet.hephaestus.delivery.notification;

import de.tum.cit.aet.hephaestus.connections.events.IntegrationAttentionChangedEvent;

record WorkspaceAlertEmailRequested(IntegrationAttentionChangedEvent change, long accountId) {}
