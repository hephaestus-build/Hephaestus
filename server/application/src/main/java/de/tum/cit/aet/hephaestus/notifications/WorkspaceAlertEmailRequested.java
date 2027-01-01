package de.tum.cit.aet.hephaestus.notifications;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemChangedEvent;

record WorkspaceAlertEmailRequested(ConnectionProblemChangedEvent change, long accountId) {}
