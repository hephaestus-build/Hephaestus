package de.tum.cit.aet.hephaestus.delivery.notification;

import de.tum.cit.aet.hephaestus.accounts.event.RoleChangedEvent;

/** One recipient's email about a role change: the affected account, or an owner or instance admin who oversees it. */
record RoleChangeEmailRequested(RoleChangedEvent change, long accountId) {}
