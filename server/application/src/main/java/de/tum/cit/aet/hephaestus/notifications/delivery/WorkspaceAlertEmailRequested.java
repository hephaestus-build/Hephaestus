package de.tum.cit.aet.hephaestus.notifications.delivery;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemChangedEvent;

record WorkspaceAlertEmailRequested(ConnectionProblemChangedEvent change, long accountId) {}
