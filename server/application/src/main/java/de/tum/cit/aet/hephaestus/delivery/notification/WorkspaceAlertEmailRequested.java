package de.tum.cit.aet.hephaestus.delivery.notification;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemChangedEvent;

record WorkspaceAlertEmailRequested(ConnectionProblemChangedEvent change, long accountId) {}
